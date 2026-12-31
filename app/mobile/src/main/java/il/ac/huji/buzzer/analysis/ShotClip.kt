package il.ac.huji.buzzer.analysis

import java.io.BufferedReader
import kotlin.math.roundToLong

/**
 * The part of the video file that shows one shot. All three are positions in the file, in ms.
 *
 * The position of a frame is its time on the phone clock minus the time of the first frame. That takes
 * the video file to run at the speed of the phone clock, which is close enough to show a shot.
 */
data class ShotClip(val fromMs: Long, val toMs: Long, val releaseMs: Long) {
    companion object {
        /** The lift of the ball before the release, and the flight to the rim after it. Both are guesses. */
        const val BEFORE_MS = 1_500L
        const val AFTER_MS = 2_500L

        /**
         * [releaseMs] is on the phone clock and [video] holds the times of the first and the last frame.
         * Null if the release is not in the video, for example with results from another session.
         */
        fun of(releaseMs: Double, video: VideoSpan): ShotClip? {
            if (releaseMs < video.firstFrameMs || releaseMs > video.lastFrameMs) return null
            val release = (releaseMs - video.firstFrameMs).roundToLong()
            val end = (video.lastFrameMs - video.firstFrameMs).roundToLong()
            return ShotClip((release - BEFORE_MS).coerceAtLeast(0), (release + AFTER_MS).coerceAtMost(end), release)
        }
    }
}

/** The times of the first and the last video frame on the phone clock, from frametimes.csv. */
data class VideoSpan(val firstFrameMs: Double, val lastFrameMs: Double)

object FrameTimesCsv {
    /** Null if the file has fewer than two frames with a time. */
    fun span(reader: BufferedReader): VideoSpan? {
        val table = CsvTable(reader.readLine() ?: "")
        val time = table.column("t_ms")
        var first: Double? = null
        var last: Double? = null
        reader.forEachLine { line ->
            val t = line.split(',').number(time) ?: return@forEachLine
            if (first == null) first = t
            last = t
        }
        val a = first ?: return null
        val b = last ?: return null
        return if (b > a) VideoSpan(a, b) else null
    }
}
