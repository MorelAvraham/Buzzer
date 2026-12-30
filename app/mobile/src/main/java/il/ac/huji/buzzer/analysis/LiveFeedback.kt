package il.ac.huji.buzzer.analysis

import il.ac.huji.buzzer.ble.SensorPacket
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.sync.BoardClockUnwrapper
import il.ac.huji.buzzer.sync.ClockMapping
import java.io.Writer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/** The point of the arm that moved differently, and whether it was faster or slower than usual. */
data class Difference(val point: SensorPoint, val faster: Boolean)

/** One fast turn of the hand that was found while recording. */
data class LiveShot(
    val number: Int,
    /** Time of the highest speed of the hand on the board clock, unwrapped. */
    val peakUs: Long,
    /** Phone time at which the app knew the answer. */
    val decidedMs: Double,
    /** Highest turning speed of each sensor point around the shot, in degrees per second. */
    val speeds: Map<SensorPoint, Float>,
    /** How many made shots it was compared with. */
    val comparedWith: Int,
    val difference: Difference?,
    val made: Boolean? = null,
)

/**
 * Compares every shot with the player's own made shots while the session runs (stage 2, U5 and U6).
 *
 * 1. A shot is a turn of the hand above [SnapDetector.THRESHOLD_DPS]. The app waits [SETTLE_US] after the highest
 *    value, to be sure that nothing higher follows.
 * 2. The measure is the highest turning speed of each sensor point in the [BEFORE_US] before that moment.
 * 3. A person marks the shots as made or missed. From [MIN_MADE] made shots on, each new shot is compared
 *    with them. The point that is furthest from its usual speed is the answer, if it is further than [LIMIT].
 *
 * All the numbers are guesses until there are real sessions. A pass can look like a shot. A shot that differs is
 * not a bad shot, and this rule has never been tried on a player. It does not use the elbow and wrist angles,
 * which need a calibration and are computed on the laptop.
 */
class LiveFeedback {
    private class Reading(val tUs: Long, val dps: Float)

    private val clock = BoardClockUnwrapper()
    private val recent = SensorPoint.entries.associateWith { ArrayDeque<Reading>() }
    private val found = ArrayList<LiveShot>()
    private var candidate: Reading? = null

    val shots: List<LiveShot> @Synchronized get() = found.toList()
    val madeShots: Int @Synchronized get() = found.count { it.made == true }

    /** Returns the shot when a packet completes one, else null. Called from the BLE thread. */
    @Synchronized
    fun onPacket(packet: SensorPacket, phoneMs: Double): LiveShot? {
        val t0 = clock.unwrap(packet.t0Us)
        val readings = recent.getValue(packet.point)
        var shot: LiveShot? = null
        for (i in packet.samples.indices) {
            val s = packet.scaled(i)
            val now = Reading(t0 + i.toLong() * packet.dtUs, sqrt(s.gx * s.gx + s.gy * s.gy + s.gz * s.gz).toFloat())
            readings.addLast(now)
            if (packet.point == SensorPoint.HAND) shot = hand(now, phoneMs) ?: shot
        }
        val newest = readings.lastOrNull()?.tUs ?: return shot
        while (readings.isNotEmpty() && readings.first().tUs < newest - KEEP_US) readings.removeFirst()
        return shot
    }

    private fun hand(now: Reading, phoneMs: Double): LiveShot? {
        val last = found.lastOrNull()
        val top = candidate
        if (top == null) {
            val rested = last == null || now.tUs - last.peakUs >= SnapDetector.MIN_GAP_MS * 1000
            if (rested && now.dps >= SnapDetector.THRESHOLD_DPS) candidate = now
            return null
        }
        if (now.dps > top.dps) {
            candidate = now
            return null
        }
        if (now.tUs - top.tUs < SETTLE_US) return null
        candidate = null
        return decide(top, phoneMs).also { found.add(it) }
    }

    private fun decide(top: Reading, phoneMs: Double): LiveShot {
        val speeds = recent.mapNotNull { (point, readings) ->
            readings.filter { it.tUs in top.tUs - BEFORE_US..top.tUs + SETTLE_US }.maxOfOrNull { it.dps }?.let { point to it }
        }.toMap()
        val usual = found.filter { it.made == true }
        return LiveShot(found.size + 1, top.tUs, phoneMs, speeds, usual.size, compare(speeds, usual))
    }

    /**
     * A person says what happened to the last shot. Returns false if the mark belongs to no shot: there is none yet,
     * the last one has a mark, or it was more than [MARK_MS] ago.
     */
    @Synchronized
    fun mark(made: Boolean, phoneMs: Double): Boolean {
        val last = found.lastOrNull() ?: return false
        if (last.made != null || phoneMs - last.decidedMs > MARK_MS) return false
        found[found.lastIndex] = last.copy(made = made)
        return true
    }

    /** Takes back the last mark that [mark] accepted. */
    @Synchronized
    fun undoMark() {
        val i = found.indexOfLast { it.made != null }
        if (i >= 0) found[i] = found[i].copy(made = null)
    }

    /** [vibrated] holds the numbers of the shots for which a vibration was sent. */
    @Synchronized
    fun writeCsv(out: Writer, mapping: ClockMapping, vibrated: Set<Int>) {
        out.write("$HEADER\n")
        for (s in found) {
            fun speed(p: SensorPoint) = s.speeds[p]?.let { String.format(Locale.ROOT, "%.1f", it) } ?: ""
            val difference = s.difference?.let { "${it.point.name.lowercase(Locale.ROOT)},${if (it.faster) "faster" else "slower"}" } ?: ","
            out.write(
                String.format(
                    Locale.ROOT, "%d,%.1f,%.1f,%s,%s,%s,%s,%d,%s,%d\n",
                    s.number, mapping.toPhoneMs(s.peakUs), s.decidedMs,
                    speed(SensorPoint.HAND), speed(SensorPoint.FOREARM), speed(SensorPoint.UPPER_ARM),
                    s.made?.let { if (it) "1" else "0" } ?: "", s.comparedWith, difference, if (s.number in vibrated) 1 else 0,
                ),
            )
        }
        out.flush()
    }

    companion object {
        const val HEADER = "shot,peak_t_ms,decided_t_ms,hand_dps,forearm_dps,upper_dps,made,compared_with,point,direction,vibrated"
        const val SETTLE_US = 120_000L
        const val BEFORE_US = 400_000L
        const val MARK_MS = 8_000.0

        /**
         * Made shots that are needed before the first comparison, and how far from usual a point has to be, in standard
         * deviations of the made shots.
         *
         * They belong together. The spread of a few shots is not known well, and with three points there are three
         * chances to be far from usual. In a simulation of ordinary shots, 5 made shots and a limit of 2 named a point in
         * a third of them. 10 and 3 name one in about 1 of 20. The price is that small differences are not named.
         * Real sessions have to show if this is right.
         */
        const val MIN_MADE = 10
        const val LIMIT = 3.0

        /** The spread of a few shots can be small by chance, so it is never taken as less than 5 % of the speed. */
        const val LEAST_SPREAD = 0.05
        private const val KEEP_US = 1_000_000L

        fun compare(speeds: Map<SensorPoint, Float>, usual: List<LiveShot>): Difference? {
            if (usual.size < MIN_MADE) return null
            return speeds.mapNotNull { (point, speed) ->
                val made = usual.mapNotNull { it.speeds[point]?.toDouble() }
                if (made.size < MIN_MADE) return@mapNotNull null
                val mean = made.average()
                val spread = sqrt(made.sumOf { (it - mean) * (it - mean) } / (made.size - 1)).coerceAtLeast(LEAST_SPREAD * mean)
                if (spread <= 0) null else Difference(point, speed > mean) to abs(speed - mean) / spread
            }.maxByOrNull { it.second }?.takeIf { it.second > LIMIT }?.first
        }
    }
}
