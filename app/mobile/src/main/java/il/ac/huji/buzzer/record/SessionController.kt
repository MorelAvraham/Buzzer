package il.ac.huji.buzzer.record

import android.content.Context
import android.os.Build
import il.ac.huji.buzzer.ble.Link
import il.ac.huji.buzzer.ble.SensorPacket
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.ble.SleeveListener
import il.ac.huji.buzzer.camera.VideoRecorder
import il.ac.huji.buzzer.camera.VideoResult
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** What the person fills in before a session. */
data class SessionForm(
    val player: String,
    val shotType: String = "free throw",
    val plannedShots: Int? = null,
    val cameraSide: String = "right",
    val cameraDistanceM: Double? = null,
    val notes: String = "",
    val frameRate: Int = 30,
    val sensorRateHz: Int = 240,
)

/** What one session produced. */
data class SessionSummary(
    val folder: File,
    val files: List<File>,
    val video: VideoResult?,
    val sensorSamples: Int,
    val clockPings: Int,
    val warnings: List<String>,
)

/**
 * Runs one recording session: video and sleeve together, then writes the files named as in
 * data/README.md into one folder:
 * `<base>_video.mp4`, `<base>_frametimes.csv`, `<base>_hand.csv`, `<base>_meta.json`, and with the full
 * sleeve of stage 2 also `<base>_forearm.csv` and `<base>_upper.csv`.
 *
 * If the sleeve is not connected, only the video is recorded, and the summary says so.
 */
class SessionController(
    context: Context,
    private val sleeve: SleeveConnection,
    private val video: VideoRecorder,
) {
    private val app = context.applicationContext
    private var active: Active? = null

    private class Active(
        val name: SessionName,
        val folder: File,
        val form: SessionForm,
        val startedAt: Instant,
        val sensor: SensorRecording?,
        /** The forearm and the upper arm. They stay empty with the sleeve of stage 1. */
        val others: List<SensorRecording>,
        /** Drops of the link counted by the connection when the session started. */
        val dropsAtStart: Int,
    )

    val isRunning: Boolean get() = active != null

    /** Sensor samples recorded so far in this session. */
    val sensorSamples: Int get() = active?.sensor?.sampleCount ?: 0

    /** True if the running session records the sleeve and not only the video. */
    val recordsSensor: Boolean get() = active?.sensor != null

    /** Starts a session. A second call while one is running does nothing and returns false. */
    fun start(form: SessionForm, onFinished: (SessionSummary) -> Unit): Boolean {
        if (active != null) return false
        val base = sessionsDir(app)
        val name = SessionName.next(LocalDate.now(), form.player, base.list()?.toList() ?: emptyList())
        val folder = File(base, name.base).also { it.mkdirs() }

        val connected = sleeve.state.value.link == Link.CONNECTED
        val sensor = if (connected) SensorRecording(SensorPoint.HAND) else null
        val others = if (connected) listOf(SensorRecording(SensorPoint.FOREARM), SensorRecording(SensorPoint.UPPER_ARM)) else emptyList()
        if (sensor != null) {
            sleeve.listener = object : SleeveListener {
                private val all = others + sensor
                override fun onPacket(packet: SensorPacket, phoneMs: Double) = all.forEach { it.addPacket(packet) }
                override fun onPing(phoneSendMs: Double, phoneReceiveMs: Double, boardUsRaw: Long) =
                    all.forEach { it.addPing(phoneSendMs, phoneReceiveMs, boardUsRaw) }
            }
            sleeve.startStreaming(form.sensorRateHz)
        }
        val run = Active(
            name, folder, form, Instant.now().truncatedTo(ChronoUnit.SECONDS), sensor, others,
            sleeve.state.value.drops,
        )
        active = run

        video.start(File(folder, name.file("video", "mp4")), File(folder, name.file("frametimes", "csv"))) { result ->
            // The files are written even if something below goes wrong, so a session is never lost without a word.
            val summary = try {
                finish(run, result)
            } catch (e: Exception) {
                active = null
                SessionSummary(
                    run.folder, run.folder.listFiles()?.sortedBy { it.name } ?: emptyList(), result, 0, 0,
                    listOf("The session files could not be written: ${e.message ?: e.javaClass.simpleName}"),
                )
            }
            onFinished(summary)
        }
        return true
    }

    /** Stops the video. The files are written when the video file is closed. */
    fun stop() = video.stop()

    private fun finish(run: Active, result: VideoResult): SessionSummary {
        val warnings = mutableListOf<String>()
        result.error?.let { warnings.add(it) }

        val sensor = run.sensor
        val drops = if (sensor != null) sleeve.state.value.drops - run.dropsAtStart else null
        // Stop after the video, so the sensor data covers the whole video.
        if (sensor != null) {
            val connectedAtEnd = sleeve.state.value.link == Link.CONNECTED
            sleeve.stopStreaming()
            sleeve.listener = null
            if (!connectedAtEnd) {
                warnings.add("The sleeve disconnected during the recording and did not come back. The hand data stops early.")
            } else if (drops != null && drops > 0) {
                warnings.add(
                    "The sleeve disconnected ${if (drops == 1) "once" else "$drops times"} during the recording " +
                        "and came back. Part of the hand data is missing.",
                )
            }
        } else {
            warnings.add("The sleeve was not connected. Only the video was recorded.")
        }

        result.timeWarning?.let { warnings.add(it) }

        var mapping: il.ac.huji.buzzer.sync.ClockMapping? = null
        if (sensor != null) {
            if (sensor.sampleCount == 0) {
                warnings.add("No sensor samples arrived. hand.csv was not written.")
            } else {
                val file = File(run.folder, run.name.file("hand", "csv"))
                mapping = file.bufferedWriter().use { sensor.writeCsv(it) }
                if (mapping == null) {
                    file.delete()
                    warnings.add("No time ping reply arrived, so the sensor times cannot be put on the phone clock. hand.csv was not written.")
                }
            }
        }

        val points = mutableListOf<String>()
        if (mapping != null) points.add("hand")
        for (other in run.others.filter { it.sampleCount > 0 }) {
            val kind = if (other.point == SensorPoint.FOREARM) "forearm" else "upper"
            val file = File(run.folder, run.name.file(kind, "csv"))
            if (file.bufferedWriter().use { other.writeCsv(it) } != null) points.add(kind) else file.delete()
        }

        val stats = sleeve.state.value
        val meta = SessionMeta(
            session = run.name.base,
            player = run.form.player,
            startedAtUtc = run.startedAt.toString(),
            phoneModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = Build.VERSION.RELEASE,
            shotType = run.form.shotType,
            plannedShots = run.form.plannedShots,
            cameraSide = run.form.cameraSide,
            cameraDistanceM = run.form.cameraDistanceM,
            notes = run.form.notes,
            appVersion = appVersion(),
            frameRate = run.form.frameRate,
            timestampSource = result.timestampSource,
            videoFrames = result.videoFrames,
            matchedFrames = result.matchedFrames,
            measuredFps = result.measuredFps,
            frameGaps = result.longGaps,
            firstFrameSure = result.startSure,
            sleeveAddress = if (sensor != null) stats.address else null,
            sensorRateHz = if (sensor != null) run.form.sensorRateHz else null,
            sensorSamples = sensor?.sampleCount ?: 0,
            sensorPoints = points,
            packetsReceived = if (sensor != null) stats.received else 0,
            packetsLost = if (sensor != null) stats.lost else 0,
            sleeveDisconnects = drops,
            clockPings = sensor?.pingCount ?: 0,
            clockOffsetMs = mapping?.offsetMs,
            clockRate = mapping?.rate,
            clockWorstRoundTripMs = mapping?.worstRoundTripMs,
        )
        File(run.folder, run.name.file("meta", "json")).writeText(meta.toJson())

        active = null
        return SessionSummary(
            folder = run.folder,
            files = run.folder.listFiles()?.sortedBy { it.name } ?: emptyList(),
            video = result,
            sensorSamples = sensor?.sampleCount ?: 0,
            clockPings = sensor?.pingCount ?: 0,
            warnings = warnings,
        )
    }

    private fun appVersion(): String =
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "unknown"

    companion object {
        /** Sessions are kept in the app's own folder on the phone, see app/README.md. */
        fun sessionsDir(context: Context): File =
            (context.getExternalFilesDir("sessions") ?: File(context.filesDir, "sessions")).also { it.mkdirs() }
    }
}
