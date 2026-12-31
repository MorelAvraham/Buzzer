package il.ac.huji.buzzer.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import il.ac.huji.buzzer.sync.BoardClockUnwrapper
import il.ac.huji.buzzer.sync.Ping
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class FoundDevice(val address: String, val name: String?, val rssi: Int)

enum class Link { IDLE, SCANNING, CONNECTING, CONNECTED, DISCONNECTED }

data class SleeveState(
    val link: Link = Link.IDLE,
    val devices: List<FoundDevice> = emptyList(),
    val address: String? = null,
    val mtu: Int? = null,
    val streaming: Boolean = false,
    val received: Long = 0,
    val lost: Long = 0,
    val outOfOrder: Long = 0,
    val badPackets: Long = 0,
    val nominalRateHz: Double? = null,
    val measuredRateHz: Double = 0.0,
    val lastRoundTripMs: Double? = null,
    val message: String? = null,
    /** False while Bluetooth is turned off on the phone. */
    val bluetoothOn: Boolean = true,
    /** Which try this is after the link dropped. 0 for a first connection. */
    val attempt: Int = 0,
    /** How often the link dropped by itself since the app started. A recording compares before and after. */
    val drops: Int = 0,
    /** True after a search that found nothing, until the next search. */
    val scanEmpty: Boolean = false,
    /** Phone time of the newest packet, to notice when the data stops. */
    val lastPacketMs: Double? = null,
    /** Phone time when streaming was last asked for, so a stream that never starts is noticed. */
    val streamingSinceMs: Double? = null,
    /** The newest report of the board about itself. Null until one arrives, and for firmware older than 0.3. */
    val board: SleeveStatus? = null,
)

/** Gets every decoded packet and every ping, for example to record them. */
interface SleeveListener {
    fun onPacket(packet: SensorPacket, phoneMs: Double)
    fun onPing(phoneSendMs: Double, phoneReceiveMs: Double, boardUsRaw: Long)
}

/** Phone clock in milliseconds. The same clock is used for the video frames. */
fun phoneNowMs(): Double = SystemClock.elapsedRealtimeNanos() / 1_000_000.0

/**
 * The BLE link to the sleeve: scan, connect, turn on notifications, read packets, send commands
 * and time pings. Every call checks the Bluetooth permissions first, so the MissingPermission
 * lint warning is turned off for this class.
 *
 * A link that drops by itself is opened again a few times, and the data stream is started again,
 * because a recording should not end when the player walks a few steps away from the phone.
 * Only [disconnect] and a failed search for the Buzzer service end it for good.
 */
@SuppressLint("MissingPermission")
class SleeveConnection(context: Context) {
    private val app = context.applicationContext
    private val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val queue = GattOpQueue()
    private val stats = PacketStats()
    private val rate = RateMeter()
    private val trace = LiveTrace()
    private val pendingPings = HashMap<Long, Double>()
    private val pingClock = BoardClockUnwrapper()
    private val collectedPings = ArrayList<Ping>()
    private val retryPolicy = ReconnectPolicy(maxRetries = MAX_RETRIES)
    private var badPackets = 0L

    @Volatile
    private var gatt: BluetoothGatt? = null

    /** A GATT client that was disconnected and is waiting to be closed. Closing too early causes GATT 133. */
    @Volatile
    private var closing: BluetoothGatt? = null

    // The three below are only used on the main thread.
    /** The sleeve the person asked for. Null after [disconnect], so a link that drops then stays closed. */
    private var wanted: String? = null
    private var retries = 0
    /** The rate to start again after a reconnect. Null when no data was asked for. */
    private var streamingHz: Int? = null
    /**
     * True while a recording is running. The link is then opened again without the usual limit,
     * and the session on the phone is kept.
     */
    @Volatile
    var sessionHold: Boolean = false

    private val _state = MutableStateFlow(SleeveState())
    val state: StateFlow<SleeveState> = _state.asStateFlow()

    /** The last seconds of the hand sensor, for the live graph. */
    private val _live = MutableStateFlow(LiveSignal())
    val live: StateFlow<LiveSignal> = _live.asStateFlow()

    @Volatile
    var listener: SleeveListener? = null

    val bluetoothOn: Boolean get() = adapter?.isEnabled == true

    private val adapterReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> bluetoothWentOff()
                BluetoothAdapter.STATE_ON -> bluetoothCameOn()
            }
        }
    }

    init {
        _state.update { it.copy(bluetoothOn = bluetoothOn) }
        ContextCompat.registerReceiver(
            app, adapterReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** Ends the link and stops listening to the phone. Call once, when the app closes. */
    fun close() {
        disconnect()
        runCatching { app.unregisterReceiver(adapterReceiver) }
    }

    /** Reads the Bluetooth switch again, for example when the person comes back from the settings. */
    fun refresh() {
        val on = bluetoothOn
        if (on != _state.value.bluetoothOn) if (on) bluetoothCameOn() else bluetoothWentOff()
    }

    private fun bluetoothWentOff() {
        cancelTimers()
        synchronized(lock) { queue.clear() }
        // The system has closed the link already. Only our side is left to tidy up.
        runCatching { gatt?.close() }
        gatt = null
        runCatching { closing?.close() }
        closing = null
        _state.update {
            val was = it.link
            it.copy(
                bluetoothOn = false,
                link = if (was == Link.CONNECTED || was == Link.CONNECTING) Link.DISCONNECTED else Link.IDLE,
                streaming = false,
                attempt = 0,
                drops = if (was == Link.CONNECTED) it.drops + 1 else it.drops,
                message = if (was == Link.IDLE) null else "Bluetooth was turned off.",
            )
        }
    }

    private fun bluetoothCameOn() {
        _state.update { it.copy(bluetoothOn = true, message = null) }
        // Pick up where it stopped, if the person had a sleeve connected.
        val address = wanted ?: return
        retries = 0
        open(address, again = true)
    }

    // ---- Scan ----

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val record = result.scanRecord
            val name = record?.deviceName ?: result.device.name
            val uuids = record?.serviceUuids?.map { it.uuid }
            if (!ScanMatch.matches(name, uuids)) return
            val found = FoundDevice(result.device.address, name, result.rssi)
            _state.update { s ->
                s.copy(devices = (s.devices.filter { it.address != found.address } + found).sortedByDescending { it.rssi })
            }
        }

        override fun onScanFailed(errorCode: Int) {
            main.removeCallbacksAndMessages(SCAN_TOKEN)
            _state.update { it.copy(link = Link.IDLE, message = scanErrorText(errorCode)) }
        }
    }

    fun startScan(durationMs: Long = SCAN_MS) {
        if (!ready()) return
        // A second search on top of a running one, or during a connection, only confuses the phone.
        val link = _state.value.link
        if (link == Link.SCANNING || link == Link.CONNECTING || link == Link.CONNECTED) return
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            _state.update { it.copy(message = "Bluetooth is not ready yet. Try again in a moment.") }
            return
        }
        _state.update { it.copy(link = Link.SCANNING, devices = emptyList(), scanEmpty = false, message = null) }
        // No hardware filter: some phones drop the service UUID from the first advertisement,
        // and the name arrives only in the scan response. [ScanMatch] keeps the Buzzer boards.
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(emptyList(), settings, scanCallback)
        } catch (e: Exception) {
            _state.update { it.copy(link = Link.IDLE, message = "The search could not start: ${e.message ?: e.javaClass.simpleName}") }
            return
        }
        main.postDelayed({ stopScan(timedOut = true) }, SCAN_TOKEN, durationMs)
    }

    fun stopScan() = stopScan(timedOut = false)

    private fun stopScan(timedOut: Boolean) {
        main.removeCallbacksAndMessages(SCAN_TOKEN)
        if (hasPermissions(app) && bluetoothOn) runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        _state.update {
            if (it.link != Link.SCANNING) it
            else it.copy(link = Link.IDLE, scanEmpty = timedOut && it.devices.isEmpty())
        }
    }

    // ---- Connect ----

    fun connect(address: String) {
        if (!ready()) return
        stopScan()
        wanted = address
        retries = 0
        open(address, again = false)
    }

    /** Opens the link to [address]. [again] is true after a drop: the counters of the session are then kept. */
    private fun open(address: String, again: Boolean) {
        cancelTimers()
        closeGatt()
        if (!ready()) {
            wanted = null
            _state.update { it.copy(link = Link.DISCONNECTED, streaming = false, attempt = 0) }
            return
        }
        val device: BluetoothDevice = try {
            adapter?.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            null
        } ?: return giveUp("This is not a Bluetooth address: $address")
        synchronized(lock) {
            if (again) {
                // The packet counter of the sleeve may start again, so the next packet is not compared with the last one.
                stats.gap()
                pingClock.reset()
                collectedPings.clear()
            } else {
                stats.reset()
                trace.reset()
                badPackets = 0
                pingClock.reset()
                collectedPings.clear()
            }
            rate.reset()
            pendingPings.clear()
        }
        _state.update {
            val fresh = if (again) it else it.copy(received = 0, lost = 0, outOfOrder = 0, badPackets = 0, lastPacketMs = null)
            fresh.copy(
                link = Link.CONNECTING, address = address, mtu = null, streaming = false, attempt = retries,
                scanEmpty = false, message = if (again) it.message else null,
            )
        }
        gatt = try {
            // autoConnect false: a court test wants a fast first try, then our own backoff.
            device.connectGatt(app, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            null
        }
        if (gatt == null) return linkLost(null, GATT_ERROR)
        main.postDelayed({ linkLost(null, CONNECT_TIMED_OUT) }, CONNECT_TOKEN, CONNECT_TIMEOUT_MS)
    }

    /** Ends the link on purpose. It is not opened again until the person connects. */
    fun disconnect() {
        wanted = null
        retries = 0
        streamingHz = null
        cancelTimers()
        closeGatt()
        _state.update {
            if (it.link == Link.IDLE || it.link == Link.SCANNING) it
            else it.copy(link = Link.DISCONNECTED, streaming = false, attempt = 0, message = null, board = null)
        }
    }

    private fun cancelTimers() {
        main.removeCallbacks(pingTask)
        main.removeCallbacksAndMessages(CONNECT_TOKEN)
        main.removeCallbacksAndMessages(RETRY_TOKEN)
        // Not CLOSE_TOKEN: an old link still has to be closed, also when a new one is opened right away.
    }

    private fun closeGatt() {
        synchronized(lock) { queue.clear() }
        val g = gatt ?: return
        gatt = null
        closing = g
        if (hasPermissions(app)) {
            runCatching { g.disconnect() }
            // Close after the disconnect callback, or after a short wait if it never comes.
            main.postDelayed({ finishClose(g) }, CLOSE_TOKEN, CLOSE_WAIT_MS)
        } else {
            finishClose(g)
        }
    }

    private fun finishClose(g: BluetoothGatt) {
        if (closing !== g && gatt !== g) {
            runCatching { g.close() }
            return
        }
        if (closing === g) closing = null
        runCatching { g.close() }
    }

    /**
     * The link is down: it dropped, never came up, or took too long. Opens it again a few times, then gives up.
     * [from] is the link that reported it, or null for our own timeout. Internal so tests can call it.
     */
    internal fun linkLost(from: BluetoothGatt?, status: Int) {
        // An old link that reports late must not end the new one.
        if (from != null && from != gatt) {
            runCatching { from.close() }
            return
        }
        val address = wanted
        val wasConnected = _state.value.link == Link.CONNECTED
        cancelTimers()
        closeGatt()
        // A report of the old link says nothing about the next one.
        _state.update { it.copy(board = null) }
        if (address == null) {
            // Asked for by disconnect(), which has set the state already.
            return
        }
        val drops = _state.value.drops + if (wasConnected) 1 else 0
        if (!bluetoothOn || !hasPermissions(app)) {
            _state.update { it.copy(link = Link.DISCONNECTED, streaming = false, attempt = 0, drops = drops) }
            return
        }
        if (!retryPolicy.shouldRetry(retries, sessionHold)) {
            wanted = null
            _state.update {
                it.copy(
                    link = Link.DISCONNECTED, streaming = false, attempt = 0, drops = drops,
                    message = "${disconnectText(status)} The app tried ${MAX_RETRIES + 1} times. Check that the sleeve is on and close, then connect again.",
                )
            }
            return
        }
        retries++
        _state.update {
            it.copy(
                link = Link.CONNECTING, streaming = false, attempt = retries, drops = drops,
                message = if (wasConnected || sessionHold) "${disconnectText(status)} Connecting again." else it.message,
            )
        }
        main.postDelayed({ open(address, again = true) }, RETRY_TOKEN, retryPolicy.delayMs(retries, status))
    }

    /** The link is fully set up. Internal so tests can call it. */
    internal fun linkReady() {
        main.removeCallbacksAndMessages(CONNECT_TOKEN)
        retries = 0
        _state.update { it.copy(link = Link.CONNECTED, attempt = 0, message = null) }
        main.removeCallbacks(pingTask)
        main.post(pingTask)
        // After a drop, go on sending what the person or the recording had asked for.
        streamingHz?.let { hz ->
            write("start streaming", BuzzerGatt.startStreaming(hz))
            _state.update { it.copy(streaming = true, streamingSinceMs = phoneNowMs(), lastPacketMs = null) }
        }
    }

    /** Ends the link for a reason that trying again will not fix. */
    private fun giveUp(message: String) {
        wanted = null
        retries = 0
        cancelTimers()
        closeGatt()
        _state.update { it.copy(link = Link.DISCONNECTED, streaming = false, attempt = 0, message = message, board = null) }
    }

    // ---- Commands ----

    /** Asks the sleeve for data. Without a link nothing is sent and the state does not claim otherwise. */
    fun startStreaming(rateHz: Int) {
        if (_state.value.link != Link.CONNECTED) return
        streamingHz = rateHz
        synchronized(lock) { trace.reset() }
        _live.value = LiveSignal()
        write("start streaming", BuzzerGatt.startStreaming(rateHz))
        _state.update { it.copy(streaming = true, lastPacketMs = null, streamingSinceMs = phoneNowMs()) }
    }

    fun stopStreaming() {
        streamingHz = null
        if (_state.value.link == Link.CONNECTED) write("stop streaming", BuzzerGatt.stopStreaming())
        _state.update { it.copy(streaming = false, streamingSinceMs = null) }
    }

    /** Pings collected since this sleeve was connected. Used by the clock check before a recording. */
    fun snapshotPings(): List<Ping> = synchronized(lock) { collectedPings.toList() }

    fun clearPings() = synchronized(lock) {
        collectedPings.clear()
        pingClock.reset()
    }

    fun vibrate(point: SensorPoint, durationMs: Int, strength: Int) =
        write("vibrate", BuzzerGatt.vibrate(point, durationMs, strength))

    private fun sendPing() {
        enqueue("time ping") {
            writeNow(TimePing.encodeRequest(rememberPing(phoneNowMs())))
        }
    }

    /** Stores the send time of a ping and returns the phone time to put in the request. */
    internal fun rememberPing(now: Double): Long {
        val ms = now.toLong()
        synchronized(lock) {
            // Forget pings that got no reply, so the map does not grow if the board never answers.
            pendingPings.values.removeAll { it < now - 10_000 }
            pendingPings[ms and 0xFFFF_FFFFL] = now
        }
        return ms
    }

    private val pingTask = object : Runnable {
        override fun run() {
            if (_state.value.link != Link.CONNECTED) return
            sendPing()
            main.postDelayed(this, PING_EVERY_MS)
        }
    }

    private fun write(name: String, bytes: ByteArray) = enqueue(name) { writeNow(bytes) }

    private fun writeNow(bytes: ByteArray): Boolean {
        val g = gatt ?: return false
        val c = g.getService(BuzzerGatt.SERVICE)?.getCharacteristic(BuzzerGatt.CONTROL) ?: return false
        val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(c, bytes, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            c.value = bytes
            c.writeType = type
            @Suppress("DEPRECATION")
            g.writeCharacteristic(c)
        }
    }

    private fun enableNotifications(uuid: java.util.UUID): Boolean {
        val g = gatt ?: return false
        val c = g.getService(BuzzerGatt.SERVICE)?.getCharacteristic(uuid) ?: return false
        if (!g.setCharacteristicNotification(c, true)) return false
        val d = c.getDescriptor(BuzzerGatt.CLIENT_CONFIG) ?: return false
        val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(d, on) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            d.value = on
            @Suppress("DEPRECATION")
            g.writeDescriptor(d)
        }
    }

    private fun enqueue(name: String, start: () -> Boolean) {
        if (!hasPermissions(app)) return
        synchronized(lock) { queue.enqueue(name, start) }
    }

    private fun opDone() = synchronized(lock) { queue.done() }

    // ---- GATT callbacks, on a Binder thread ----

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g == closing || (gatt != null && g != gatt && g != closing)) {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) main.post { finishClose(g) }
                else runCatching { g.close() }
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                enqueue("request MTU") { g.requestMtu(BuzzerGatt.MTU) }
                enqueue("discover services") { g.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                main.post { linkLost(g, status) }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) _state.update { it.copy(mtu = mtu) }
            opDone()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val service = g.getService(BuzzerGatt.SERVICE)
            if (status != BluetoothGatt.GATT_SUCCESS || service == null) {
                // Another try would find the same device without the service, so this ends here.
                main.post { if (g == gatt) giveUp("This device does not offer the Buzzer service. Is it the sleeve?") }
                return
            }
            enqueue("notify sensor data") { enableNotifications(BuzzerGatt.SENSOR_DATA) }
            enqueue("notify status") { enableNotifications(BuzzerGatt.STATUS) }
            enqueue("connection priority") {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                // No callback for this one, so it ends here.
                main.post { opDone() }
                true
            }
            enqueue("connected") {
                main.post {
                    if (g == gatt) linkReady()
                    opDone()
                }
                true
            }
            opDone()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                main.post { if (g == gatt) giveUp("The sleeve did not let the app turn on its data (Bluetooth code $status).") }
                return
            }
            opDone()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = opDone()

        // Android 13 and newer.
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            handleNotification(c.uuid, value)

        // Android 12 and older.
        @Deprecated("Replaced in Android 13 by the version with the value")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) handleNotification(c.uuid, c.value ?: return)
        }
    }

    private fun handleNotification(uuid: java.util.UUID, value: ByteArray) =
        onNotification(uuid, value, phoneNowMs())

    /** Handles one notification that arrived at phone time [now]. Internal so tests can call it. */
    internal fun onNotification(uuid: java.util.UUID, value: ByteArray, now: Double) {
        when (uuid) {
            BuzzerGatt.SENSOR_DATA -> handlePacket(value, now)
            BuzzerGatt.STATUS -> handleStatus(value, now)
        }
    }

    private fun handlePacket(value: ByteArray, now: Double) {
        val packet = try {
            SensorPacketDecoder.decode(value)
        } catch (e: PacketFormatException) {
            synchronized(lock) { badPackets++ }
            _state.update { it.copy(badPackets = it.badPackets + 1, message = "Bad packet: ${e.message}") }
            return
        }
        listener?.onPacket(packet, now)
        val snapshot = synchronized(lock) {
            stats.add(packet)
            rate.add(now, packet.samples.size)
            trace.add(packet)
            _live.value = trace.signal()
            arrayOf(stats.received, stats.lost, stats.outOfOrder)
        }
        _state.update {
            it.copy(
                received = snapshot[0],
                lost = snapshot[1],
                outOfOrder = snapshot[2],
                nominalRateHz = packet.nominalRateHz,
                measuredRateHz = synchronized(lock) { rate.rateHz(now) },
                lastPacketMs = now,
            )
        }
    }

    private fun handleStatus(value: ByteArray, now: Double) {
        SleeveStatus.decode(value)?.let { report ->
            _state.update { it.copy(board = report) }
            return
        }
        val reply = TimePing.decodeReply(value) ?: return
        val sent = synchronized(lock) { pendingPings.remove(reply.phoneMsEcho) } ?: return
        listener?.onPing(sent, now, reply.boardUs)
        synchronized(lock) {
            collectedPings.add(Ping(sent, now, pingClock.unwrap(reply.boardUs)))
            if (collectedPings.size > MAX_STORED_PINGS) collectedPings.removeAt(0)
        }
        _state.update { it.copy(lastRoundTripMs = now - sent) }
    }

    private fun ready(): Boolean {
        if (!hasPermissions(app)) {
            _state.update { it.copy(message = "The app is not allowed to use Bluetooth.") }
            return false
        }
        if (!bluetoothOn) {
            _state.update { it.copy(bluetoothOn = false) }
            return false
        }
        return true
    }

    companion object {
        const val PING_EVERY_MS = 1_000L
        const val SCAN_MS = 10_000L

        /** Longer than this without an answer and the try counts as failed. */
        const val CONNECT_TIMEOUT_MS = 12_000L

        /** Tries after the first one, when the link drops or does not come up. */
        const val MAX_RETRIES = 3

        /** Data that stops for longer than this is shown as a problem, even if the link is still up. */
        const val SILENT_AFTER_MS = StreamWatch.SILENT_AFTER_MS

        /** Our own code for a try that took too long. Android uses positive numbers. */
        const val CONNECT_TIMED_OUT = -1

        /** Android's catch-all error, common on a first try. */
        const val GATT_ERROR = 133

        private val SCAN_TOKEN = Any()
        private val CONNECT_TOKEN = Any()
        private val RETRY_TOKEN = Any()
        private val CLOSE_TOKEN = Any()

        /** How long to wait for the disconnect callback before closing the GATT client. */
        const val CLOSE_WAIT_MS = 800L

        /** Pings kept for the clock check. One per second, so this is several minutes. */
        const val MAX_STORED_PINGS = 600

        /** Wait before try [retry] (1, 2, 3): 1, 2 and 4 seconds. A phone needs a moment after a failed try. */
        fun retryDelayMs(retry: Int): Long = ReconnectPolicy().delayMs(retry)

        /** Why the link ended, in words. The numbers are Android's Bluetooth status codes. */
        fun disconnectText(status: Int): String = when (status) {
            0 -> "The sleeve disconnected."
            8 -> "The sleeve is out of range or switched off."
            19 -> "The sleeve closed the connection."
            22 -> "The phone closed the connection."
            62, GATT_ERROR -> "The phone could not connect to the sleeve."
            CONNECT_TIMED_OUT -> "The sleeve did not answer."
            else -> "The sleeve disconnected (Bluetooth code $status)."
        }

        /** Why a search failed, in words, with what to do. The numbers are Android's scan error codes. */
        fun scanErrorText(code: Int): String = when (code) {
            1 -> "A search is already running."
            2 -> "Bluetooth could not start the search. Turn Bluetooth off and on, then try again."
            4 -> "This phone cannot search for the sleeve (Bluetooth LE search is not supported)."
            5, 6 -> "Too many searches in a short time. Wait half a minute, then try again."
            else -> "The search failed (Bluetooth code $code). Turn Bluetooth off and on, then try again."
        }

        /**
         * True on Android 11 and older when location is turned off. There a search finds nothing
         * without it, and Android does not say why.
         */
        fun locationIsOff(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return false
            val manager = context.getSystemService(LocationManager::class.java) ?: return false
            return !manager.isLocationEnabled
        }

        /** Runtime permissions the app needs for BLE on this Android version. */
        fun requiredPermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        fun hasPermissions(context: Context): Boolean = requiredPermissions().all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }
}
