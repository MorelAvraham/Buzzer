package il.ac.huji.buzzer.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import il.ac.huji.buzzer.ble.FoundDevice
import il.ac.huji.buzzer.ble.Link
import il.ac.huji.buzzer.ble.LiveSignal
import il.ac.huji.buzzer.ble.LiveTrace
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.ble.SleeveState
import il.ac.huji.buzzer.ble.SleeveStatus
import il.ac.huji.buzzer.ble.phoneNowMs
import il.ac.huji.buzzer.ui.theme.Court
import kotlinx.coroutines.delay

/** The sample rate is not decided yet (firmware/README.md). These are the options to try. */
val SAMPLE_RATES = listOf(120, 240, 480)

/** Issue #18 and #19: find the sleeve, connect, and show what arrives. */
@Composable
fun SleeveScreen(connection: SleeveConnection) {
    val context = LocalContext.current
    val state by connection.state.collectAsStateWithLifecycle()
    val permission = rememberPermission(SleeveConnection.requiredPermissions())
    var locationOff by remember { mutableStateOf(SleeveConnection.locationIsOff(context)) }
    LifecycleResumeEffect(Unit) {
        // The person may come back from the phone settings.
        connection.refresh()
        locationOff = SleeveConnection.locationIsOff(context)
        onPauseOrDispose {}
    }
    // Live data that nobody looks at only empties the battery of the sleeve. A recording has a listener and goes on.
    DisposableEffect(Unit) {
        onDispose { if (connection.listener == null) connection.stopStreaming() }
    }
    var rateHz by rememberSaveable { mutableIntStateOf(240) }
    val connected = state.link == Link.CONNECTED
    val searching = state.link == Link.SCANNING || state.link == Link.CONNECTING
    val step = sleeveStep(permission.granted, permission.blocked, state, locationOff)

    ScreenFrame(
        title = "Sleeve",
        actions = {
            StatusLabel(
                (if (permission.granted) linkText(state) else "needs permission").replaceFirstChar(Char::uppercase),
                if (permission.granted) linkTone(state) else Tone.WARN,
                Modifier.padding(end = 12.dp),
            )
        },
        bottom = {
            when (step) {
                SleeveStep.ALLOW -> MainButton("Allow Bluetooth", permission.ask, icon = Icons.Bluetooth)
                SleeveStep.ALLOW_IN_SETTINGS -> MainButton("Open the app settings", permission.openSettings, icon = Icons.Tools)
                SleeveStep.BLUETOOTH_OFF -> MainButton(
                    "Turn on Bluetooth", { open(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }, icon = Icons.Bluetooth,
                )
                SleeveStep.LOCATION_OFF -> MainButton(
                    "Turn on location", { open(context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }, icon = Icons.Tools,
                )
                SleeveStep.LOOKING -> QuietButton("Stop looking", { connection.stopScan() }, Modifier.fillMaxWidth())
                SleeveStep.CONNECTING -> QuietButton("Cancel", { connection.disconnect() }, Modifier.fillMaxWidth())
                SleeveStep.LIVE -> MainButton(
                    "Stop live data", { connection.stopStreaming() }, color = Court.colors.chalk, onColor = Court.colors.floor,
                )
                SleeveStep.CONNECTED -> MainButton("Show live data", { connection.startStreaming(rateHz) }, icon = Icons.Pulse)
                SleeveStep.FIND -> MainButton(
                    if (state.scanEmpty || state.devices.isNotEmpty()) "Look again" else "Find the sleeve",
                    { connection.startScan() }, icon = Icons.Radio,
                )
            }
        },
    ) {
        if (!(connected && (state.streaming || state.received > 0))) {
            ArmDiagram(connected = connected, live = state.streaming, scanning = searching)
        }
        state.message?.let { Notice(it, if (state.link == Link.CONNECTING) Tone.WARN else Tone.BAD) }

        when (step) {
            SleeveStep.ALLOW -> Explain("Allow Bluetooth", "The app needs it to find the sleeve. It is not used for your location.")
            SleeveStep.ALLOW_IN_SETTINGS -> Explain(
                "Bluetooth is not allowed",
                "Android no longer asks. Open the app settings, choose Permissions, and allow Nearby devices. Then come back here.",
            )
            SleeveStep.BLUETOOTH_OFF -> Explain("Bluetooth is off", "Turn it on in the phone settings, then come back here.")
            SleeveStep.LOCATION_OFF -> Explain(
                "Location is off",
                "On this Android version a search finds nothing while location is off. The app does not read where you are.",
            )
            SleeveStep.LOOKING -> FoundList(state.devices, searching = true) { connection.connect(it) }
            SleeveStep.CONNECTING ->
                if (state.attempt > 0) {
                    Explain(
                        "Connecting again",
                        "Try ${state.attempt + 1} of ${SleeveConnection.MAX_RETRIES + 1}. Keep the sleeve switched on and near the phone.",
                    )
                } else {
                    Explain("Connecting", "Keep the sleeve near the phone.")
                }
            SleeveStep.CONNECTED, SleeveStep.LIVE -> ConnectedPanel(connection, state, rateHz) { rateHz = it }
            SleeveStep.FIND -> when {
                state.devices.isNotEmpty() -> FoundList(state.devices, searching = false) { connection.connect(it) }
                state.scanEmpty -> Explain(
                    "No sleeve found",
                    "Check that it is switched on, charged and within a few metres. Then look again.",
                )
                state.link == Link.DISCONNECTED && state.message == null -> Explain(
                    "The sleeve is not connected",
                    "Check that it is switched on and near the phone, then find it again.",
                )
                state.link == Link.DISCONNECTED -> Unit
                else -> Explain(
                    "Put on the sleeve and switch it on",
                    "Then find it here. The app shows only devices with the Buzzer service.",
                )
            }
        }
    }
}

/** The one thing the Sleeve screen is about right now. Earlier lines win: without permission nothing else matters. */
enum class SleeveStep { ALLOW, ALLOW_IN_SETTINGS, BLUETOOTH_OFF, LOCATION_OFF, LOOKING, CONNECTING, LIVE, CONNECTED, FIND }

fun sleeveStep(granted: Boolean, blocked: Boolean, state: SleeveState, locationOff: Boolean): SleeveStep = when {
    !granted && blocked -> SleeveStep.ALLOW_IN_SETTINGS
    !granted -> SleeveStep.ALLOW
    !state.bluetoothOn -> SleeveStep.BLUETOOTH_OFF
    state.link == Link.CONNECTED -> if (state.streaming) SleeveStep.LIVE else SleeveStep.CONNECTED
    state.link == Link.CONNECTING -> SleeveStep.CONNECTING
    // Only a search needs location, so a link that is up is not interrupted by it.
    locationOff -> SleeveStep.LOCATION_OFF
    state.link == Link.SCANNING -> SleeveStep.LOOKING
    else -> SleeveStep.FIND
}

@Composable
private fun FoundList(devices: List<FoundDevice>, searching: Boolean, onConnect: (String) -> Unit) {
    if (devices.isEmpty()) {
        Explain("Looking for the sleeve", "This takes up to ${SleeveConnection.SCAN_MS / 1000} seconds.")
        return
    }
    Text(
        if (searching) "Found so far" else if (devices.size == 1) "Found one sleeve" else "Found ${devices.size} sleeves",
        style = MaterialTheme.typography.labelMedium,
        color = Court.colors.muted,
    )
    for (d in devices) {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SignalBars(d.rssi)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.name ?: "Sleeve without a name", style = MaterialTheme.typography.titleMedium, color = Court.colors.chalk)
                    Body(d.address)
                }
                QuietButton("Connect", { onConnect(d.address) })
            }
        }
    }
}

/** Signal strength as four bars. The limits are common rules of thumb for BLE. */
fun signalBars(rssi: Int): Int = when {
    rssi >= -60 -> 4
    rssi >= -70 -> 3
    rssi >= -80 -> 2
    else -> 1
}

@Composable
private fun SignalBars(rssi: Int) {
    val c = Court.colors
    val n = signalBars(rssi)
    Canvas(Modifier.size(26.dp, 22.dp).semantics { contentDescription = "Signal $n of 4" }) {
        val w = size.width / 5.5f
        for (i in 0..3) {
            val h = size.height * (0.34f + 0.22f * i)
            drawRoundRect(
                if (i < n) c.chalk else c.line,
                Offset(i * w * 1.5f, size.height - h),
                Size(w, h),
                CornerRadius(w / 3),
            )
        }
    }
}

@Composable
private fun ConnectedPanel(connection: SleeveConnection, state: SleeveState, rateHz: Int, onRate: (Int) -> Unit) {
    val live by connection.live.collectAsStateWithLifecycle()
    if (state.streaming || state.received > 0) {
        LivePanel(live, state.streaming)
        LinkQuality(state)
    } else {
        Explain("The sleeve is ready", "Look at the live data to check it, or go to Record and start.")
    }
    boardProblem(state.board)?.let { Notice(it, Tone.BAD) }
    if (!state.streaming) {
        Choice("Samples per second (not decided yet)", SAMPLE_RATES, rateHz, onRate, { "$it" })
    }
    Panel {
        PanelTitle("Connection details")
        DetailRow("Device", state.address ?: "-")
        DetailRow("Packet size (MTU)", state.mtu?.let { "$it bytes" } ?: "-")
        DetailRow("Rate set by the sleeve", state.nominalRateHz?.let { "${number(it, 0)} per second" } ?: "-")
        DetailRow("Out of order", count(state.outOfOrder))
        DetailRow("Not readable", count(state.badPackets))
        state.board?.let { board ->
            DetailRow("Firmware", board.firmware)
            DetailRow("Sensors that answer", "${board.sensors.size} of ${board.points}")
            DetailRow("Not sent by the sleeve", count(board.droppedTotal.toLong()))
            DetailRow("Read too late by the sleeve", count(board.overrunTotal.toLong()))
        }
    }
    QuietButton("Disconnect", { connection.disconnect() }, Modifier.fillMaxWidth(), color = Court.colors.bad)
}

/** The hand, right now. Used here and while recording. */
@Composable
fun LivePanel(live: LiveSignal, streaming: Boolean, modifier: Modifier = Modifier, chartHeight: Dp = 170.dp) {
    Panel(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Stat(
                "Turning speed of the hand", count(live.now.toInt()), Modifier.weight(1f), unit = "°/s", big = chartHeight > 100.dp,
                color = if (streaming) Court.colors.ball else Court.colors.chalk,
            )
            Stat("Fastest", count(live.peak.toInt()), unit = "°/s")
        }
        SpeedChart(
            bins = live.bins,
            fromSecond = 0.0,
            seconds = LiveTrace.SECONDS.toDouble(),
            top = niceTop(live.peak),
            live = true,
            height = chartHeight,
            description = "Live graph of the turning speed of the hand",
        )
    }
}

/** Is the link good enough? In words first, numbers after. */
@Composable
fun LinkQuality(state: SleeveState) {
    val silent = dataIsSilent(state, rememberPhoneNowMs(state.streaming))
    Panel {
        val lost = lostPercent(state)
        val (text, tone) = linkQuality(state, silent)
        StatusLabel(text, tone)
        StatRow {
            Stat("Samples per second", if (state.streaming && !silent) number(state.measuredRateHz, 0) else "0", Modifier.weight(1f))
            Stat("Lost packets", number(lost), Modifier.weight(1f), unit = "%")
            Stat("There and back", state.lastRoundTripMs?.let { number(it, 0) } ?: "-", Modifier.weight(1f), unit = "ms")
        }
    }
}

/** What a person has to repair on the sleeve itself, or null. The board reports it, the packets do not show it. */
fun boardProblem(board: SleeveStatus?): String? {
    val missing = board?.missing.orEmpty()
    if (missing.isEmpty()) return null
    val names = missing.map { pointName(it) }
    if (names.size == 1) return "The sensor on the ${names[0]} does not answer. Check its cable."
    return "The sensors on the ${names.dropLast(1).joinToString(", ")} and ${names.last()} do not answer. Check their cables."
}

fun pointName(point: SensorPoint): String = when (point) {
    SensorPoint.HAND -> "hand"
    SensorPoint.FOREARM -> "forearm"
    SensorPoint.UPPER_ARM -> "upper arm"
}

/** The link in words, and how worried to be. [silent] is from [dataIsSilent]. */
fun linkQuality(state: SleeveState, silent: Boolean): Pair<String, Tone> {
    val lost = lostPercent(state)
    return when {
        silent -> "No data is arriving. Check the sleeve." to Tone.BAD
        state.received == 0L -> "Waiting for the first packet" to Tone.QUIET
        state.lost == 0L -> "No packets lost" to Tone.GOOD
        lost < 1 -> "A few packets lost" to Tone.WARN
        else -> "Many packets lost. Move the phone closer." to Tone.BAD
    }
}

/**
 * True if the sleeve should be sending but nothing came for [SleeveConnection.SILENT_AFTER_MS].
 * The link can stay up while the sleeve has stopped, and then the last numbers would look fine for ever.
 */
fun dataIsSilent(state: SleeveState, nowMs: Double): Boolean =
    il.ac.huji.buzzer.ble.StreamWatch.isSilent(
        connected = state.link == Link.CONNECTED,
        streaming = state.streaming,
        lastPacketMs = state.lastPacketMs,
        streamingSinceMs = state.streamingSinceMs,
        nowMs = nowMs,
    )

/** The phone clock, read a few times a second while [ticking], so a screen can notice that time passes. */
@Composable
fun rememberPhoneNowMs(ticking: Boolean): Double {
    var now by remember { mutableDoubleStateOf(phoneNowMs()) }
    LaunchedEffect(ticking) {
        while (ticking) {
            now = phoneNowMs()
            delay(500)
        }
    }
    return now
}

fun linkText(s: SleeveState): String = when (s.link) {
    Link.IDLE, Link.DISCONNECTED -> "not connected"
    Link.SCANNING -> "looking"
    Link.CONNECTING -> if (s.attempt > 0) "connecting again" else "connecting"
    Link.CONNECTED -> if (s.streaming) "live" else "connected"
}

fun linkTone(s: SleeveState): Tone = when (s.link) {
    Link.CONNECTED -> Tone.GOOD
    Link.SCANNING, Link.CONNECTING -> Tone.WARN
    else -> Tone.QUIET
}

fun lostPercent(s: SleeveState): Double =
    if (s.received + s.lost == 0L) 0.0 else 100.0 * s.lost / (s.received + s.lost)
