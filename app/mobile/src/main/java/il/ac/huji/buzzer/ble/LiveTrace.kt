package il.ac.huji.buzzer.ble

import il.ac.huji.buzzer.analysis.SnapDetector
import kotlin.math.sqrt

/** What the live graph shows. [bins] is the turning speed of the hand, oldest first, in degrees per second. */
data class LiveSignal(
    val bins: List<Float> = emptyList(),
    val now: Float = 0f,
    val peak: Float = 0f,
    val snaps: Int = 0,
)

/**
 * The last few seconds of the hand sensor, for the live graph. Every bin holds the highest speed of
 * [BIN_US] of data, so a short wrist snap is always visible. The time comes from the board clock, so lost
 * packets leave a gap and do not squeeze the graph. This is only for the screen: recordings keep every sample.
 */
class LiveTrace {
    private val bins = FloatArray(BINS)
    private var newestBin = -1L
    private var elapsedUs = 0L
    private var lastT0: Long? = null
    private var peak = 0f
    private var snaps = 0
    private var lastSnapUs = Long.MIN_VALUE / 2
    private var now = 0f

    fun reset() {
        bins.fill(0f)
        newestBin = -1
        elapsedUs = 0
        lastT0 = null
        peak = 0f
        snaps = 0
        lastSnapUs = Long.MIN_VALUE / 2
        now = 0f
    }

    fun add(packet: SensorPacket) {
        if (packet.point != SensorPoint.HAND || packet.samples.isEmpty()) return
        // The board clock is 32 bits, so the difference is taken modulo 2^32.
        val step = lastT0?.let { (packet.t0Us - it) and 0xFFFF_FFFFL } ?: 0L
        if (step > 1L shl 31) return // An old packet that came late.
        lastT0 = packet.t0Us
        elapsedUs += step
        var loudest = 0f
        for (i in packet.samples.indices) {
            val s = packet.scaled(i)
            val v = sqrt(s.gx * s.gx + s.gy * s.gy + s.gz * s.gz).toFloat()
            val t = elapsedUs + i.toLong() * packet.dtUs
            put(t / BIN_US, v)
            if (v > loudest) loudest = v
            if (v >= SnapDetector.THRESHOLD_DPS) {
                if (t - lastSnapUs >= SnapDetector.MIN_GAP_MS * 1000) {
                    snaps++
                    lastSnapUs = t
                }
            }
        }
        now = loudest
        if (loudest > peak) peak = loudest
    }

    private fun put(bin: Long, v: Float) {
        if (bin > newestBin) {
            // Clear the bins that were skipped, at most all of them.
            for (b in maxOf(newestBin + 1, bin - BINS + 1)..bin) bins[(b % BINS).toInt()] = 0f
            newestBin = bin
        }
        val i = (bin % BINS).toInt()
        if (v > bins[i]) bins[i] = v
    }

    fun signal(): LiveSignal {
        if (newestBin < 0) return LiveSignal()
        val ordered = List(BINS) { k ->
            val b = newestBin - BINS + 1 + k
            if (b < 0) 0f else bins[(b % BINS).toInt()]
        }
        return LiveSignal(ordered, now, peak, snaps)
    }

    companion object {
        const val BIN_US = 25_000L
        const val BINS = 240
        const val SECONDS = 6
    }
}
