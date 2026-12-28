package il.ac.huji.buzzer.sync

import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/** Pass or fail of the board-to-phone clock fit, with the numbers the screen shows. */
data class ClockFitReport(
    val passed: Boolean,
    val pingsUsed: Int,
    val rmsResidualMs: Double?,
    val maxResidualMs: Double?,
    val rate: Double?,
    val worstRoundTripMs: Double?,
    val reasons: List<String>,
)

/**
 * Checks that a clock fit is good enough to record.
 *
 * The limits are estimates for a first court test, not measured results. They can be tightened
 * after the tap test on a real board.
 */
object ClockFitCheck {
    const val MIN_PINGS = 5
    /** Largest RMS of (phone midpoint − fitted phone time) among the pings, in ms. Estimate. */
    const val MAX_RMS_MS = 15.0
    /** Clock rate this far from 1 is refused. 0.005 is 5000 ppm, well above a crystal. Estimate. */
    const val MAX_RATE_ERROR = 0.005
    /** A ping slower than this leaves the board time too poorly known. Estimate. */
    const val MAX_RTT_MS = 80.0

    fun evaluate(pings: List<Ping>): ClockFitReport {
        val valid = pings.filter { it.roundTripMs >= 0 }
        val mapping = ClockSync.fit(valid)
        if (mapping == null) {
            return ClockFitReport(false, 0, null, null, null, null, listOf("No time ping reply arrived."))
        }
        val reasons = mutableListOf<String>()
        if (valid.size < MIN_PINGS) {
            reasons.add("Need at least $MIN_PINGS clock pings, got ${valid.size}.")
        }
        if (mapping.worstRoundTripMs > MAX_RTT_MS) {
            reasons.add("The ping round trip is too long (${fmt(mapping.worstRoundTripMs, 0)} ms).")
        }
        val residuals = valid.map { it.phoneMidMs - mapping.toPhoneMs(it.boardUs) }
        val rms = sqrt(residuals.map { it * it }.average())
        val maxAbs = residuals.maxOf { abs(it) }
        if (rms > MAX_RMS_MS) {
            reasons.add("The clock fit residual is too large (${fmt(rms, 1)} ms).")
        }
        if (abs(mapping.rate - 1.0) > MAX_RATE_ERROR) {
            reasons.add("The clock drift is too large (rate ${fmt(mapping.rate, 5)}).")
        }
        return ClockFitReport(
            passed = reasons.isEmpty(),
            pingsUsed = valid.size,
            rmsResidualMs = rms,
            maxResidualMs = maxAbs,
            rate = mapping.rate,
            worstRoundTripMs = mapping.worstRoundTripMs,
            reasons = reasons,
        )
    }

    private fun fmt(v: Double, digits: Int) = String.format(Locale.ROOT, "%.${digits}f", v)
}
