package il.ac.huji.buzzer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import il.ac.huji.buzzer.ble.SensorPacket
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.ble.SleeveListener
import il.ac.huji.buzzer.sync.ClockFitCheck
import il.ac.huji.buzzer.sync.ClockFitReport
import il.ac.huji.buzzer.sync.TapDetector
import kotlinx.coroutines.delay

/** What the Record screen knows about the clock check and the tap test. */
data class ClockTapState(
    val report: ClockFitReport? = null,
    val taps: Int = 0,
    val passed: Boolean = false,
    val timedOut: Boolean = false,
)

/**
 * Collects pings and taps while the Record screen is setting up, and reports pass or fail.
 * Does nothing when the sleeve is not connected: a video-only session does not need this check.
 */
@Composable
fun rememberClockTap(
    sleeve: SleeveConnection,
    connected: Boolean,
    active: Boolean,
    rateHz: Int,
    retryKey: Int,
): ClockTapState {
    var report by remember { mutableStateOf<ClockFitReport?>(null) }
    var taps by remember { mutableIntStateOf(0) }
    var passed by remember { mutableStateOf(false) }
    var timedOut by remember { mutableStateOf(false) }

    LaunchedEffect(connected, active, rateHz, retryKey) {
        report = null
        taps = 0
        passed = false
        timedOut = false
        if (!connected || !active) return@LaunchedEffect
        sleeve.clearPings()
        val detector = TapDetector()
        sleeve.startStreaming(rateHz)
        val listener = object : SleeveListener {
            override fun onPacket(packet: SensorPacket, phoneMs: Double) {
                if (packet.point != SensorPoint.HAND) return
                for (i in packet.samples.indices) {
                    val t = phoneMs + i * packet.dtUs / 1000.0
                    detector.add(packet.scaled(i), t)
                }
                taps = detector.taps
            }
            override fun onPing(phoneSendMs: Double, phoneReceiveMs: Double, boardUsRaw: Long) {}
        }
        sleeve.listener = listener
        val start = System.currentTimeMillis()
        try {
            while (true) {
                val next = ClockFitCheck.evaluate(sleeve.snapshotPings())
                report = next
                passed = next.passed && detector.enough
                timedOut = !passed && System.currentTimeMillis() - start > CHECK_TIMEOUT_MS
                delay(400)
            }
        } finally {
            if (sleeve.listener === listener) sleeve.listener = null
        }
    }
    return ClockTapState(report, taps, passed, timedOut)
}

@Composable
fun ClockTapPanel(state: ClockTapState, onRetry: () -> Unit) {
    val report = state.report
    Panel {
        PanelTitle("Clock check and tap test")
        when {
            state.passed -> {
                StatusLabel("Clock and tap test passed", Tone.GOOD)
                Body("The clocks match and the taps were seen. You can start recording.")
            }
            report != null && report.pingsUsed >= ClockFitCheck.MIN_PINGS && !report.passed -> {
                Notice("Clock check failed. Do not start yet.", Tone.BAD)
                for (r in report.reasons) Body(r)
                QuietButton("Check the clocks again", onRetry, Modifier.fillMaxWidth())
            }
            state.timedOut && (report == null || !report.passed) -> {
                Notice("Clock check failed. Do not start yet.", Tone.BAD)
                for (r in report?.reasons ?: listOf("No time ping reply arrived.")) Body(r)
                QuietButton("Check the clocks again", onRetry, Modifier.fillMaxWidth())
            }
            report != null && report.passed && state.taps < TapDetector.REQUIRED_TAPS -> {
                StatusLabel("Clock check passed", Tone.GOOD)
                Body("Tap the hand sensor on the ball ${TapDetector.REQUIRED_TAPS} times, in front of the camera. Taps so far: ${state.taps}.")
            }
            else -> {
                Body("Keep the sleeve still and near the phone. The app is checking the clocks (${report?.pingsUsed ?: 0} of ${ClockFitCheck.MIN_PINGS} pings).")
            }
        }
        report?.rmsResidualMs?.let { rms ->
            if (report.pingsUsed >= ClockFitCheck.MIN_PINGS) {
                Body("Fit residual ${number(rms, 1)} ms, ${report.pingsUsed} pings.")
            }
        }
    }
}

/** How long the clock check may wait for enough pings. Estimate: one ping a second, plus slack. */
const val CHECK_TIMEOUT_MS = 12_000L
