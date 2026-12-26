package il.ac.huji.buzzer.analysis

import java.io.BufferedReader

/** The ball at one moment, in metres: [x] along the floor, [y] above the floor. */
data class BallPoint(val tMs: Double, val x: Double, val y: Double)

/** One video frame of frames.csv, in pixels. */
data class BallFrame(
    val tMs: Double,
    val ballX: Double?,
    val ballY: Double?,
    val rimX: Double,
    val rimY: Double,
    val floorY: Double,
)

/** The path of one shot, from the release until the ball is lost or falls below [LOWEST_M]. */
data class BallPath(val points: List<BallPoint>, val rimX: Double) {
    companion object {
        const val RIM_HEIGHT_M = 3.05
        private const val LOWEST_M = 1.5
        private const val LONGEST_MS = 2_500.0
        /** The video analysis can miss the ball for a few frames. After a longer hole it is not the same path. */
        private const val LONGEST_HOLE_MS = 300.0

        /**
         * The rim is 3.05 m above the floor, so the distance in pixels between them gives metres per pixel.
         * The same scale as in analysis/court.py without marked points. x is 0 at the release and grows towards
         * the rim, whichever side the player shoots from.
         */
        fun of(frames: List<BallFrame>, releaseMs: Double): BallPath? {
            val seen = frames.filter {
                it.tMs >= releaseMs - 1 && it.tMs <= releaseMs + LONGEST_MS && it.ballX != null && it.ballY != null
            }
            val first = seen.firstOrNull() ?: return null
            if (first.tMs > releaseMs + LONGEST_HOLE_MS) return null
            val hole = seen.zipWithNext().indexOfFirst { (a, b) -> b.tMs - a.tMs > LONGEST_HOLE_MS }
            val shot = if (hole >= 0) seen.take(hole + 1) else seen
            val pixels = shot.map { it.floorY - it.rimY }.average()
            if (pixels <= 0) return null
            val scale = RIM_HEIGHT_M / pixels
            val x0 = first.ballX ?: return null
            val rim = shot.map { it.rimX }.average() - x0
            val side = if (rim < 0) -1 else 1
            val points = shot.map { BallPoint(it.tMs, (it.ballX!! - x0) * side * scale, (it.floorY - it.ballY!!) * scale) }
            val fallen = points.indexOfFirst { it.x > 1 && it.y < LOWEST_M }
            return BallPath(
                points = if (fallen > 0) points.take(fallen) else points,
                rimX = rim * side * scale,
            )
        }
    }
}

object FramesCsv {
    const val MARKER_COLUMN = "ball_x_px"

    fun read(reader: BufferedReader): List<BallFrame> {
        val table = CsvTable(reader.readLine() ?: "")
        val t = table.column("t_ms")
        val x = table.column(MARKER_COLUMN)
        val y = table.column("ball_y_px")
        val rimX = table.column("rim_x_px")
        val rimY = table.column("rim_y_px")
        val floor = table.column("floor_y_px")
        return reader.readLines().mapNotNull { line ->
            val row = line.split(',')
            BallFrame(
                tMs = row.number(t) ?: return@mapNotNull null,
                ballX = row.number(x),
                ballY = row.number(y),
                rimX = row.number(rimX) ?: return@mapNotNull null,
                rimY = row.number(rimY) ?: return@mapNotNull null,
                floorY = row.number(floor) ?: return@mapNotNull null,
            )
        }
    }
}
