package il.ac.huji.buzzer.fake

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import android.os.SystemClock
import il.ac.huji.buzzer.ble.BuzzerGatt
import il.ac.huji.buzzer.ble.SensorPacketEncoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class FakeSleeveState(
    val advertising: Boolean = false,
    val connected: String? = null,
    val mtu: Int = 23,
    val notifying: Boolean = false,
    val streamingHz: Int? = null,
    val packetsSent: Long = 0,
    val packetsDropped: Long = 0,
    val pingsAnswered: Long = 0,
    val lastCommand: String? = null,
    val message: String? = null,
)

/**
 * Makes this phone act as the sleeve, over real Bluetooth: it advertises the Buzzer service,
 * answers the control commands and time pings, and streams made-up hand sensor packets in the
 * draft format. Run it on a second phone, then connect to it from the Sleeve screen.
 *
 * If the link cannot keep up, packets are dropped and `seq` jumps, as with the real board,
 * so the app's lost packet count is tested too.
 */
@SuppressLint("MissingPermission") // Every call checks the permissions first.
class FakeSleeveServer(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(BluetoothManager::class.java)
    private val clock = FakeBoardClock()
    private val thread = HandlerThread("fake-sleeve").also { it.start() }
    private val handler = Handler(thread.looper)

    private var server: BluetoothGattServer? = null
    private var device: BluetoothDevice? = null
    private var dataChar: BluetoothGattCharacteristic? = null
    private var statusChar: BluetoothGattCharacteristic? = null
    private var stream: FakeStream? = null
    private val outbox = ArrayDeque<ByteArray>()
    private val pingOut = ArrayDeque<ByteArray>()
    private var waitingForSent = false
    private var statusOn = false

    private val _state = MutableStateFlow(FakeSleeveState())
    val state: StateFlow<FakeSleeveState> = _state.asStateFlow()

    private fun phoneUs() = SystemClock.elapsedRealtimeNanos() / 1000
    private fun boardUnwrappedNow() = clock.unwrappedUs(phoneUs())

    // ---- Start and stop ----

    fun start() = handler.post {
        if (!hasPermissions(app)) return@post setMessage("Bluetooth permission is missing")
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) return@post setMessage("Bluetooth is off")
        val advertiser = adapter.bluetoothLeAdvertiser
            ?: return@post setMessage("This phone cannot advertise over BLE, so it cannot be the fake sleeve")
        if (server == null) server = manager.openGattServer(app, serverCallback)?.also { it.addService(buildService()) }
        if (server == null) return@post setMessage("Could not open a GATT server")
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .build()
        val data = AdvertiseData.Builder().addServiceUuid(ParcelUuid(BuzzerGatt.SERVICE)).build()
        val scanResponse = AdvertiseData.Builder().setIncludeDeviceName(true).build()
        advertiser.startAdvertising(settings, data, scanResponse, advertiseCallback)
    }

    fun stop() = handler.post {
        stopStreaming()
        if (hasPermissions(app)) {
            manager?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
            device?.let { server?.cancelConnection(it) }
            server?.close()
        }
        server = null
        device = null
        _state.value = FakeSleeveState()
    }

    fun close() {
        stop()
        thread.quitSafely()
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            _state.update { it.copy(advertising = true, message = null) }
        }

        override fun onStartFailure(errorCode: Int) {
            _state.update { it.copy(advertising = false, message = "Advertising failed, error $errorCode") }
        }
    }

    private fun buildService(): BluetoothGattService {
        val service = BluetoothGattService(BuzzerGatt.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        fun cccd() = BluetoothGattDescriptor(
            BuzzerGatt.CLIENT_CONFIG,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
        )
        dataChar = BluetoothGattCharacteristic(
            BuzzerGatt.SENSOR_DATA,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            0,
        ).also { it.addDescriptor(cccd()) }
        val control = BluetoothGattCharacteristic(
            BuzzerGatt.CONTROL,
            BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        statusChar = BluetoothGattCharacteristic(
            BuzzerGatt.STATUS,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ,
        ).also { it.addDescriptor(cccd()) }
        service.addCharacteristic(dataChar)
        service.addCharacteristic(control)
        service.addCharacteristic(statusChar)
        return service
    }

    // ---- Streaming, on the handler thread ----

    private fun startStreaming(rateHz: Int) {
        stream = FakeStream(rateHz, boardUnwrappedNow())
        outbox.clear()
        _state.update { it.copy(streamingHz = rateHz) }
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun stopStreaming() {
        handler.removeCallbacks(tick)
        stream = null
        outbox.clear()
        pingOut.clear()
        _state.update { it.copy(streamingHz = null) }
    }

    private val tick = object : Runnable {
        override fun run() {
            val s = stream ?: return
            val maxSamples = SensorPacketEncoder.maxSamplesForMtu(_state.value.mtu)
            if (maxSamples < 1) {
                setMessage("MTU ${_state.value.mtu} is too small for one sample. Waiting for the phone to raise it.")
            } else {
                for (p in s.due(boardUnwrappedNow(), maxSamples)) {
                    if (outbox.size >= MAX_OUTBOX) {
                        _state.update { it.copy(packetsDropped = it.packetsDropped + 1) }
                    } else {
                        outbox.addLast(p)
                    }
                }
                sendNext()
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    /** Once a second, what the real board says about itself. Sent like a ping reply, on Status. */
    private val report = object : Runnable {
        override fun run() {
            if (!statusOn || device == null) return
            // One report waiting is enough when the link is slow.
            if (pingOut.none { it.size == il.ac.huji.buzzer.ble.SleeveStatus.SIZE }) {
                pingOut.addLast(fakeStatus(_state.value.streamingHz, _state.value.packetsDropped).encode())
                sendNext()
            }
            handler.postDelayed(this, REPORT_MS)
        }
    }

    /** One notification at a time. Ping replies go first, on Status, so their delay stays short. */
    private fun sendNext() {
        if (waitingForSent) return
        val d = device ?: return
        val ping = pingOut.firstOrNull()
        if (ping != null) {
            val c = statusChar ?: return
            pingOut.removeFirst()
            waitingForSent = notify(d, c, ping)
            return
        }
        val c = dataChar ?: return
        if (!_state.value.notifying) return
        val next = outbox.removeFirstOrNull() ?: return
        waitingForSent = notify(d, c, next)
        if (waitingForSent) {
            _state.update { it.copy(packetsSent = it.packetsSent + 1) }
        } else {
            _state.update { it.copy(packetsDropped = it.packetsDropped + 1) }
        }
    }

    private fun notify(d: BluetoothDevice, c: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        val s = server ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            s.notifyCharacteristicChanged(d, c, false, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            c.value = value
            @Suppress("DEPRECATION")
            s.notifyCharacteristicChanged(d, c, false)
        }
    }

    private fun handleCommand(bytes: ByteArray) {
        when (val cmd = FakeCommand.parse(bytes)) {
            is FakeCommand.Start -> startStreaming(cmd.rateHz)
            FakeCommand.Stop -> stopStreaming()
            is FakeCommand.Vibrate -> Unit // No motor on a phone. Shown on the screen only.
            is FakeCommand.Ping -> {
                pingOut.addLast(FakeCommand.pingReply(cmd.phoneMsEcho, clock.boardUs(phoneUs())))
                _state.update { it.copy(pingsAnswered = it.pingsAnswered + 1) }
                sendNext()
            }
            is FakeCommand.Unknown -> Unit
        }
        _state.update { it.copy(lastCommand = describe(bytes)) }
    }

    private fun describe(bytes: ByteArray) = when (val c = FakeCommand.parse(bytes)) {
        is FakeCommand.Start -> "start ${c.rateHz} Hz"
        FakeCommand.Stop -> "stop"
        is FakeCommand.Vibrate -> "vibrate point ${c.point}, ${c.durationMs} ms"
        is FakeCommand.Ping -> "time ping"
        is FakeCommand.Unknown -> "unknown (${bytes.size} bytes)"
    }

    // ---- GATT server callbacks, moved to the handler thread ----

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(d: BluetoothDevice, status: Int, newState: Int) {
            handler.post {
                if (newState == android.bluetooth.BluetoothProfile.STATE_CONNECTED) {
                    device = d
                    _state.update { it.copy(connected = d.address, mtu = 23, notifying = false) }
                } else if (d == device) {
                    device = null
                    waitingForSent = false
                    statusOn = false
                    handler.removeCallbacks(report)
                    stopStreaming()
                    _state.update { it.copy(connected = null, notifying = false) }
                }
            }
        }

        override fun onMtuChanged(d: BluetoothDevice, mtu: Int) {
            handler.post { _state.update { it.copy(mtu = mtu) } }
        }

        override fun onDescriptorWriteRequest(
            d: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            if (responseNeeded) server?.sendResponse(d, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            val on = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            when (descriptor.characteristic.uuid) {
                BuzzerGatt.SENSOR_DATA -> handler.post { _state.update { it.copy(notifying = on) } }
                BuzzerGatt.STATUS -> handler.post {
                    statusOn = on
                    handler.removeCallbacks(report)
                    if (on) handler.post(report)
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            d: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            if (responseNeeded) server?.sendResponse(d, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            if (characteristic.uuid == BuzzerGatt.CONTROL) handler.post { handleCommand(value) }
        }

        override fun onCharacteristicReadRequest(
            d: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
        ) {
            server?.sendResponse(d, requestId, BluetoothGatt.GATT_SUCCESS, 0, ByteArray(0))
        }

        override fun onNotificationSent(d: BluetoothDevice, status: Int) {
            handler.post {
                waitingForSent = false
                sendNext()
            }
        }
    }

    private fun setMessage(m: String) = _state.update { it.copy(message = m) }

    companion object {
        const val TICK_MS = 10L
        const val REPORT_MS = 1_000L

        /** About 1 s of packets. More than this and the link is not keeping up. */
        const val MAX_OUTBOX = 20

        fun requiredPermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                emptyArray() // BLUETOOTH and BLUETOOTH_ADMIN are granted at install on Android 10 and 11.
            }

        fun hasPermissions(context: Context): Boolean = requiredPermissions().all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }
}
