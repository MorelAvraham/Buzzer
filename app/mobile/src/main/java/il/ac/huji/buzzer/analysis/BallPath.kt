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

        /**
         * The rim is 3.05 m above the floor, so the distance in pixels between them gives metres per pixel.
         * The same scale as in analysis/shots_from_session.py. x is 0 at the release.
         */
        fun of(frames: List<BallFrame>, releaseMs: Double): BallPath? {
            val shot = frames.filter { it.tMs >= releaseMs - 1 && it.tMs <= releaseMs + LONGEST_MS }
                .takeWhile { it.ballX != null && it.ballY != null }
            val first = shot.firstOrNull() ?: return null
            val pixels = shot.map { it.floorY - it.rimY }.average()
            if (pixels <= 0) return null
            val scale = RIM_HEIGHT_M / pixels
            val x0 = first.ballX ?: return null
            val points = shot.map { BallPoint(it.tMs, (it.ballX!! - x0) * scale, (it.floorY - it.ballY!!) * scale) }
            val fallen = points.indexOfFirst { it.x > 1 && it.y < LOWEST_M }
            return BallPath(
                points = if (fallen > 0) points.take(fallen) else points,
                rimX = (shot.map { it.rimX }.average() - x0) * scale,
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
