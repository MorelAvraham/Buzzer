package il.ac.huji.buzzer.analysis

/** One fast turn of the hand: when it peaked, on the phone clock, and how fast. */
data class Snap(val tMs: Double, val peakDps: Float)

/**
 * A first, simple rule for finding wrist snaps: the hand turns faster than [THRESHOLD_DPS], and two snaps
 * are at least [MIN_GAP_MS] apart.
 *
 * It has only been tried on made-up data. The numbers are guesses until there are real shots. It does not
 * know if a snap was a shot: a pass or a dribble can look the same. Finding shots is open question U2.
 */
object SnapDetector {
    const val THRESHOLD_DPS = 300f
    const val MIN_GAP_MS = 1_000.0

    fun find(signal: HandSignal): List<Snap> {
        val snaps = ArrayList<Snap>()
        for (i in 0 until signal.size) {
            val v = signal.speed[i]
            if (v < THRESHOLD_DPS) continue
            val t = signal.tMs[i]
            val last = snaps.lastOrNull()
            if (last == null || t - last.tMs >= MIN_GAP_MS) {
                snaps.add(Snap(t, v))
            } else if (v > last.peakDps) {
                snaps[snaps.lastIndex] = Snap(t, v)
            }
        }
        return snaps
    }
}
