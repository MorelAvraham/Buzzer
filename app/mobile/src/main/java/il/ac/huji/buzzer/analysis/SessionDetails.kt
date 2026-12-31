package il.ac.huji.buzzer.analysis

import android.content.Context
import il.ac.huji.buzzer.record.SessionFolder
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File

/** What meta.json says about a session, only the parts the screens show. */
data class SessionInfo(
    val shotType: String?,
    val cameraSide: String?,
    val askedFps: Int?,
    val measuredFps: Double?,
    val videoFrames: Int,
    val sensorSamples: Int,
    val packetsReceived: Long,
    val packetsLost: Long,
    val clockPings: Int,
    val notes: String?,
) {
    companion object {
        fun parse(json: String): SessionInfo {
            val o = JSONObject(json)
            fun text(key: String) = if (o.isNull(key)) null else o.optString(key).ifBlank { null }
            fun number(key: String) = if (o.isNull(key)) null else o.optDouble(key).takeIf { it.isFinite() }
            return SessionInfo(
                shotType = text("shot_type"),
                cameraSide = text("camera_side"),
                askedFps = number("frame_rate")?.toInt(),
                measuredFps = number("measured_fps"),
                videoFrames = number("video_frames")?.toInt() ?: 0,
                sensorSamples = number("sensor_samples")?.toInt() ?: 0,
                packetsReceived = number("packets_received")?.toLong() ?: 0,
                packetsLost = number("packets_lost")?.toLong() ?: 0,
                clockPings = number("clock_pings")?.toInt() ?: 0,
                notes = text("notes"),
            )
        }
    }
}

/** Everything the session and shot screens draw. A missing or broken file leaves its part empty. */
data class SessionDetails(
    val name: String,
    val isSample: Boolean,
    val info: SessionInfo?,
    val hand: HandSignal?,
    val snaps: List<Snap>,
    val shots: List<ShotResult>,
    val frames: List<BallFrame>,
    val problems: List<String>,
    /** When the video starts and ends on the phone clock. Null without frametimes.csv, as in the sample. */
    val video: VideoSpan? = null,
) {
    fun path(shot: ShotResult): BallPath? = BallPath.of(frames, shot.releaseMs)

    /** Where [shot] is in the video file, or null if the video does not show it. */
    fun clip(shot: ShotResult): ShotClip? = video?.let { ShotClip.of(shot.releaseMs, it) }

    companion object {
        const val SAMPLE = "sample"

        /** Reads a recording from its folder. Slow for long sessions, so call it off the main thread. */
        fun load(session: SessionFolder): SessionDetails {
            fun file(ending: String): File? = session.files.firstOrNull { it.name.endsWith(ending) }
            return build(session.name, false) { kind -> file(kind)?.bufferedReader() }
        }

        /**
         * The made-up sample from analysis/sample, with the output of the laptop script. It shows what the
         * analysis looks like before there are real recordings.
         */
        fun sample(context: Context): SessionDetails = build(SAMPLE, true) { kind ->
            runCatching { context.assets.open("sample/" + kind.removePrefix("_")).bufferedReader() }.getOrNull()
        }

        private fun build(name: String, isSample: Boolean, open: (String) -> BufferedReader?): SessionDetails {
            val problems = ArrayList<String>()
            fun <T> read(kind: String, parse: (BufferedReader) -> T): T? {
                val reader = open(kind) ?: return null
                return try {
                    reader.use(parse)
                } catch (e: Exception) {
                    problems.add("Could not read ${kind.removePrefix("_")}: ${e.message}")
                    null
                }
            }
            val hand = read("_hand.csv", HandCsv::read)?.takeIf { it.size > 1 }
            return SessionDetails(
                name = name,
                isSample = isSample,
                info = read("_meta.json") { SessionInfo.parse(it.readText()) },
                hand = hand,
                snaps = hand?.let(SnapDetector::find) ?: emptyList(),
                shots = read("_shots.csv", ShotsCsv::read) ?: emptyList(),
                frames = read("_frames.csv", FramesCsv::read) ?: emptyList(),
                video = read("_frametimes.csv", FrameTimesCsv::span),
                problems = problems,
            )
        }
    }
}

/** Puts result files from the laptop next to a recording, with the right name. */
object ResultImport {
    /** Returns the kind of file that was saved. Throws with a message for the person if it is not a result file. */
    fun save(folder: File, text: String): String {
        val table = CsvTable(text.lineSequence().firstOrNull() ?: "")
        val kind = when {
            table.has(ShotsCsv.MARKER_COLUMN) -> "shots"
            table.has(FramesCsv.MARKER_COLUMN) -> "frames"
            else -> error("This is not a shots.csv or frames.csv file from the laptop analysis.")
        }
        // Read it before saving, so a broken file is never kept.
        val rows = text.reader().buffered().use { if (kind == "shots") ShotsCsv.read(it).size else FramesCsv.read(it).size }
        check(rows > 0) { "The file has no rows." }
        File(folder, "${folder.name}_$kind.csv").writeText(text)
        return kind
    }
}
