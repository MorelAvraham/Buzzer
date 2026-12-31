package il.ac.huji.buzzer.record

import android.content.Context
import android.os.Build
import il.ac.huji.buzzer.analysis.LiveFeedback
import il.ac.huji.buzzer.analysis.LiveShot
import il.ac.huji.buzzer.ble.Link
import il.ac.huji.buzzer.ble.SensorPacket
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.ble.SleeveListener
import il.ac.huji.buzzer.ble.phoneNowMs
import il.ac.huji.buzzer.camera.VideoRecorder
import il.ac.huji.buzzer.camera.VideoResult
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Collections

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
    /** Vibrate when a shot differs from the player's own made shots (stage 2, an experiment). */
    val vibrate: Boolean = false,
    /** "passed" or "skipped" for the clock check before the recording, null without a sleeve. */
    val clockCheck: String? = null,
)

/** What the screen shows about the shots while the session runs. */
data class LiveCounts(
    val made: Int = 0,
    val missed: Int = 0,
    /** Made shots that the sleeve found, the ones a new shot is compared with. */
    val reference: Int = 0,
    val lastShot: LiveShot? = null,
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
 * sleeve of stage 2 also `<base>_forearm.csv` and `<base>_upper.csv`. If shots were marked there is also
 * `<base>_marks.csv`, and if the sleeve found shots `<base>_feedback.csv`.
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
        val feedback: LiveFeedback?,
        /** Drops of the link counted by the connection when the session started. */
        val dropsAtStart: Int,
    ) {
        val marks = ShotMarks()

        /** From the report of the board. Kept, because the link can be down when the session ends. */
        var firmware: String? = null

        /** For every mark, whether it was given to a shot that the sleeve found. */
        val given = ArrayList<Boolean>()

        /** Numbers of the shots for which a vibration was sent. */
        val vibrated: MutableSet<Int> = Collections.synchronizedSet(HashSet())
    }

    val isRunning: Boolean get() = active != null

    /** Sensor samples recorded so far in this session. */
    val sensorSamples: Int get() = active?.sensor?.sampleCount ?: 0

    /** True if the running session records the sleeve and not only the video. */
    val recordsSensor: Boolean get() = active?.sensor != null

    val counts: LiveCounts
        get() = active?.let {
            LiveCounts(it.marks.made, it.marks.missed, it.feedback?.madeShots ?: 0, it.feedback?.shots?.lastOrNull())
        } ?: LiveCounts()

    /** A person says what happened to the last shot. */
    fun mark(made: Boolean, phoneMs: Double = phoneNowMs()) {
        val run = active ?: return
        run.marks.add(phoneMs, made)
        run.given.add(run.feedback?.mark(made, phoneMs) == true)
        runCatching { run.marks.writeTo(File(run.folder, run.name.file("marks", "csv"))) }
    }

    fun undoMark() {
        val run = active ?: return
        if (run.marks.undo() && run.given.removeLastOrNull() == true) run.feedback?.undoMark()
        runCatching { run.marks.writeTo(File(run.folder, run.name.file("marks", "csv"))) }
    }

    /** Starts a session. A second call while one is running does nothing and returns false. */
    fun start(form: SessionForm, onFinished: (SessionSummary) -> Unit): Boolean {
        if (active != null) return false
        val base = sessionsDir(app)
        val name = SessionName.next(LocalDate.now(), form.player, base.list()?.toList() ?: emptyList())
        val folder = File(base, name.base).also { it.mkdirs() }

        val connected = sleeve.state.value.link == Link.CONNECTED
        val sensor = if (connected) SensorRecording(SensorPoint.HAND) else null
        val others = if (connected) listOf(SensorRecording(SensorPoint.FOREARM), SensorRecording(SensorPoint.UPPER_ARM)) else emptyList()
        val run = Active(
            name, folder, form, Instant.now().truncatedTo(ChronoUnit.SECONDS), sensor, others,
            if (sensor != null) LiveFeedback() else null, sleeve.state.value.drops,
        )
        if (sensor != null) {
            sensor.startStreaming(File(folder, name.file("hand", "csv")))
            for (other in others) {
                val kind = if (other.point == SensorPoint.FOREARM) "forearm" else "upper"
                other.prepareStreaming(File(folder, name.file(kind, "csv")))
            }
            sleeve.listener = object : SleeveListener {
                private val all = others + sensor
                override fun onPacket(packet: SensorPacket, phoneMs: Double) {
                    // First the answer, because a player waits for it. Then the file.
                    val shot = run.feedback?.onPacket(packet, phoneMs)
                    val different = shot?.difference
                    if (form.vibrate && different != null) {
                        sleeve.vibrate(different.point, VIBRATION_MS, VIBRATION_STRENGTH)
                        run.vibrated.add(shot.number)
                    }
                    all.forEach { it.addPacket(packet) }
                }
                override fun onPing(phoneSendMs: Double, phoneReceiveMs: Double, boardUsRaw: Long) =
                    all.forEach { it.addPing(phoneSendMs, phoneReceiveMs, boardUsRaw) }
            }
            sleeve.startStreaming(form.sensorRateHz)
        }
        writeMeta(run, result = null, mapping = null, points = emptyList(), drops = null)
        active = run

        video.start(File(folder, name.file("video", "mp4")), File(folder, name.file("frametimes", "csv"))) { result ->
            // The files are written even if something below goes wrong, so a session is never lost without a word.
            val summary = try {
                finish(run, result)
            } catch (e: Exception) {
                runCatching { run.sensor?.finishStreaming() }
                run.others.forEach { runCatching { it.finishStreaming() } }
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
                sensor.finishStreaming()
                File(run.folder, run.name.file("hand", "csv")).delete()
                warnings.add("No sensor samples arrived. hand.csv was not written.")
            } else {
                mapping = sensor.finishStreaming()
                sensor.diskError?.let { warnings.add("The hand sensor file may not be complete: $it") }
                if (mapping == null) {
                    File(run.folder, run.name.file("hand", "csv")).delete()
                    warnings.add("No time ping reply arrived, so the sensor times cannot be put on the phone clock. hand.csv was not written.")
                }
            }
        }

        val points = mutableListOf<String>()
        if (mapping != null) points.add("hand")
        for (other in run.others) {
            val kind = if (other.point == SensorPoint.FOREARM) "forearm" else "upper"
            val file = File(run.folder, run.name.file(kind, "csv"))
            val written = other.sampleCount > 0 && other.finishStreaming() != null
            other.diskError?.let { warnings.add("The $kind sensor file may not be complete: $it") }
            if (written) points.add(kind) else file.delete()
        }

        if (run.marks.made + run.marks.missed > 0) {
            run.marks.writeTo(File(run.folder, run.name.file("marks", "csv")))
        } else {
            File(run.folder, run.name.file("marks", "csv")).delete()
        }
        val clock = mapping
        if (clock != null && run.feedback?.shots?.isNotEmpty() == true) {
            File(run.folder, run.name.file("feedback", "csv")).bufferedWriter().use { run.feedback.writeCsv(it, clock, run.vibrated) }
        }

        writeMeta(run, result, mapping, points, drops)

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

    /** Writes meta.json. [result] is null at the start of the session, when the video is not finished yet. */
    private fun writeMeta(
        run: Active,
        result: VideoResult?,
        mapping: il.ac.huji.buzzer.sync.ClockMapping?,
        points: List<String>,
        drops: Int?,
    ) {
        val sensor = run.sensor
        val stats = sleeve.state.value
        if (run.firmware == null) run.firmware = stats.board?.firmware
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
            timestampSource = result?.timestampSource ?: "unknown",
            videoFrames = result?.videoFrames ?: 0,
            matchedFrames = result?.matchedFrames ?: 0,
            measuredFps = result?.measuredFps,
            frameGaps = result?.longGaps ?: 0,
            firstFrameSure = result?.startSure ?: true,
            sleeveAddress = if (sensor != null) stats.address else null,
            firmwareVersion = if (sensor != null) run.firmware else null,
            sensorRateHz = if (sensor != null) run.form.sensorRateHz else null,
            sensorSamples = sensor?.sampleCount ?: 0,
            sensorPoints = points,
            packetsReceived = if (sensor != null) stats.received else 0,
            packetsLost = if (sensor != null) stats.lost else 0,
            sleeveDisconnects = drops,
            markedMade = run.marks.made,
            markedMissed = run.marks.missed,
            clockCheck = run.form.clockCheck,
            vibration = run.form.vibrate,
            clockPings = sensor?.pingCount ?: 0,
            clockOffsetMs = mapping?.offsetMs,
            clockRate = mapping?.rate,
            clockWorstRoundTripMs = mapping?.worstRoundTripMs,
        )
        File(run.folder, run.name.file("meta", "json")).writeText(meta.toJson())
    }

    private fun appVersion(): String =
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "unknown"

    companion object {
        /** Long enough to feel and short enough not to disturb the next shot. A guess, U6 has to show it. */
        const val VIBRATION_MS = 200
        const val VIBRATION_STRENGTH = 200

        /** Sessions are kept in the app's own folder on the phone, see app/README.md. */
        fun sessionsDir(context: Context): File =
            (context.getExternalFilesDir("sessions") ?: File(context.filesDir, "sessions")).also { it.mkdirs() }
    }
}
