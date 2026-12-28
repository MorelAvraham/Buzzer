package il.ac.huji.buzzer.sync

import il.ac.huji.buzzer.ble.ScaledSample
import kotlin.math.sqrt

/**
 * Counts taps of the hand sensor from the accelerometer.
 *
 * A tap is a short spike of the acceleration length. The threshold is an estimate until the
 * tap test has run on a real board. Two taps closer than [MIN_GAP_MS] count as one.
 */
class TapDetector(
    private val thresholdMs2: Double = THRESHOLD_MS2,
) {
    var taps: Int = 0
        private set
    private var lastTapMs: Double? = null

    val enough: Boolean get() = taps >= REQUIRED_TAPS

    fun reset() {
        taps = 0
        lastTapMs = null
    }

    /** Returns true if this sample starts a new tap. */
    fun add(sample: ScaledSample, phoneMs: Double): Boolean {
        val mag = sqrt(sample.ax * sample.ax + sample.ay * sample.ay + sample.az * sample.az)
        if (mag < thresholdMs2) return false
        val last = lastTapMs
        if (last != null && phoneMs - last < MIN_GAP_MS) return false
        lastTapMs = phoneMs
        taps++
        return true
    }

    companion object {
        /** About 2 g. A still hand is about 1 g. Estimate. */
        const val THRESHOLD_MS2 = 18.0
        const val MIN_GAP_MS = 250.0
        const val REQUIRED_TAPS = 3
    }
}
