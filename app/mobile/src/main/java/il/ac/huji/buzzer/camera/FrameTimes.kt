package il.ac.huji.buzzer.camera

import java.io.Writer
import java.util.Locale
import kotlin.math.abs

/** One frame as the camera reported it: sensor time stamp, and when the report reached the app. */
data class CapturedFrame(val sensorTsNs: Long, val arrivalRealtimeNs: Long)

/** The frame times of a video, and how sure we are which camera frame is the first one in the file. */
data class Alignment(
    val frames: List<VideoFrameTime>,
    /** False if the whole video could be moved by a frame or more. The tap test can settle it. */
    val startSure: Boolean,
)

/** The time of one frame in the video file. */
data class VideoFrameTime(
    val frame: Int,
    /** Sensor time stamp of this frame, in ns. */
    val sensorTsNs: Long,
    /** True if a camera report matched this frame. False if the time comes from the video file alone. */
    val matched: Boolean,
)

/**
 * Gives every frame of a recorded video its time on the phone clock.
 *
 * Two problems are solved here:
 * 1. The frames the camera reported are not always the frames in the file. The encoder can drop
 *    frames, and the first reports can come before the recording starts. So the video frame times
 *    are read from the file and matched to the camera reports.
 * 2. Camera time stamps are on the phone clock (`SystemClock.elapsedRealtimeNanos()`) only when the
 *    camera says its timestamp source is REALTIME. Otherwise an offset is estimated.
 */
object FrameTimes {

    /**
     * Nanoseconds to add to a sensor time stamp to get phone clock time.
     *
     * REALTIME: 0. UNKNOWN: the smallest gap between a frame's time stamp and the moment its report
     * reached the app. A report can only arrive after the frame, so this is the tightest bound we have.
     * It makes frame times late by the shortest report delay, likely a few ms. This is an estimate.
     */
    fun clockOffsetNs(frames: List<CapturedFrame>, realtimeSource: Boolean): Long =
        if (realtimeSource || frames.isEmpty()) 0 else frames.minOf { it.arrivalRealtimeNs - it.sensorTsNs }

    /**
     * Matches the frames of the video file to the camera reports.
     *
     * [captureTsNs]: sensor time stamps of the reported frames.
     * [videoPtsUs]: presentation times of the frames in the file, in microseconds.
     * [stopNs]: when the app asked the recording to stop, on the clock of the time stamps. Null if it ended by itself.
     * [exposureNs]: how long each reported frame was exposed, by its time stamp.
     *
     * The file times start at 0, so only the gaps between them are known. A phone camera is so regular
     * that the gaps alone cannot say which report is the first frame of the file: moved by one frame,
     * everything still fits. The stop moment settles it. CameraX keeps every frame up to that moment and
     * drops the later ones, so the last frame in the file is the last one before it.
     *
     * Newer phones may stamp the video at the end of the exposure and not at its start. If the stop
     * falls between the two for one frame, the start is not sure, and [Alignment.startSure] says so.
     */
    fun align(
        captureTsNs: List<Long>,
        videoPtsUs: List<Long>,
        stopNs: Long? = null,
        exposureNs: Map<Long, Long> = emptyMap(),
    ): Alignment {
        if (videoPtsUs.isEmpty()) return Alignment(emptyList(), false)
        val pts = videoPtsUs.sorted().let { p -> p.map { (it - p[0]) * 1000 } }
        val caps = captureTsNs.distinct().sorted()
        if (caps.isEmpty()) {
            return Alignment(pts.mapIndexed { k, p -> VideoFrameTime(k, p, false) }, false)
        }
        val period = medianGap(caps) ?: medianGap(pts) ?: 33_333_333L

        // The last frame before the stop, if the video is stamped at the start or at the end of the exposure.
        val lastByStart = if (stopNs == null) -1 else caps.indexOfLast { it <= stopNs }
        val lastByEnd = if (stopNs == null) -1 else caps.indexOfLast { it + (exposureNs[it] ?: 0L) <= stopNs }

        val tries = if (lastByStart >= 0) {
            val guess = nearestIndex(caps, caps[lastByStart] - pts.last())
            (guess - NEAR_STOP..guess + NEAR_STOP).filter { it in caps.indices }
        } else {
            // Starts that leave no room for the whole video only lose frames, so a few of them are enough.
            val room = caps.indexOfLast { it + pts.last() <= caps.last() + period }
            (0..(room + NEAR_STOP).coerceIn(0, caps.lastIndex)).toList()
        }.map { fit(caps, pts, it, period) }

        val most = tries.maxOf { it.matched }
        val good = tries.filter { it.matched >= most - 2 }
        val atStop = good.filter { it.last == lastByStart || it.last == lastByEnd }
        val best = atStop.ifEmpty { good }.minWith(compareBy({ it.meanError }, { it.first }))
        val sure = good.size == 1 ||
            (atStop.size == 1 && lastByStart == lastByEnd && caps[lastByStart] in exposureNs)
        return Alignment(best.frames, sure)
    }

    private class Fit(val first: Int, val frames: List<VideoFrameTime>, val matched: Int, val last: Int, val meanError: Long)

    /**
     * Goes through the video with report [first] as its first frame. The two clocks may drift apart a
     * little, and the exposure can change, so the expected time follows the matched frames.
     */
    private fun fit(caps: List<Long>, pts: List<Long>, first: Int, period: Long): Fit {
        val out = ArrayList<VideoFrameTime>(pts.size)
        var base = caps[first]
        var next = first
        var last = -1
        var matched = 0
        var error = 0L
        for ((k, p) in pts.withIndex()) {
            val target = base + p
            while (next < caps.lastIndex && abs(caps[next + 1] - target) <= abs(caps[next] - target)) next++
            val d = if (next <= caps.lastIndex) caps[next] - target else Long.MAX_VALUE
            if (next != last && abs(d) <= period / 2) {
                out.add(VideoFrameTime(k, caps[next], true))
                base += d / 8
                error += abs(d)
                matched++
                last = next
            } else {
                out.add(VideoFrameTime(k, target, false))
            }
        }
        return Fit(first, out, matched, last, if (matched == 0) Long.MAX_VALUE else error / matched)
    }

    /**
     * The frame rate the video really has, from the frame times: one second divided by the median
     * gap between frames. The phone can record at a lower rate than asked, for example in low light.
     */
    fun measuredFps(frames: List<VideoFrameTime>): Double? {
        val gap = medianGap(frames.map { it.sensorTsNs }.sorted()) ?: return null
        return 1e9 / gap
    }

    /** Gaps longer than 1.5 normal frames: dropped or late frames. */
    fun longGaps(frames: List<VideoFrameTime>): Int {
        val ts = frames.map { it.sensorTsNs }.sorted()
        val gap = medianGap(ts) ?: return 0
        return ts.zipWithNext { a, b -> b - a }.count { it > gap * 3 / 2 }
    }

    /** Writes frametimes.csv as described in data/README.md. */
    fun writeCsv(out: Writer, frames: List<VideoFrameTime>, offsetNs: Long) {
        out.write(HEADER)
        out.write("\n")
        for (f in frames) {
            val tMs = (f.sensorTsNs + offsetNs) / 1_000_000.0
            out.write(
                String.format(Locale.ROOT, "%d,%.3f,%d,%d\n", f.frame, tMs, f.sensorTsNs, if (f.matched) 1 else 0),
            )
        }
        out.flush()
    }

    const val HEADER = "frame,t_ms,sensor_ts_ns,matched"

    private fun medianGap(sorted: List<Long>): Long? {
        if (sorted.size < 2) return null
        val gaps = sorted.zipWithNext { a, b -> b - a }.filter { it > 0 }.sorted()
        return gaps.getOrNull(gaps.size / 2)
    }

    /** The place in [sorted] of the value closest to [x]. [sorted] must not be empty. */
    private fun nearestIndex(sorted: List<Long>, x: Long): Int {
        val found = sorted.binarySearch(x)
        if (found >= 0) return found
        val i = -found - 1
        return when {
            i == 0 -> 0
            i == sorted.size -> sorted.lastIndex
            x - sorted[i - 1] <= sorted[i] - x -> i - 1
            else -> i
        }
    }

    /** How many frames around the expected start are tried. */
    private const val NEAR_STOP = 5
}
