package il.ac.huji.buzzer.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Range
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.HighSpeedVideoSessionConfig
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/** What one recording produced. */
data class VideoResult(
    val video: File,
    val frameTimes: File?,
    val videoFrames: Int,
    val matchedFrames: Int,
    val reportedFrames: Int,
    val timestampSource: String,
    val error: String?,
    /** The frame rate the file really has, from the frame times. Null if it could not be measured. */
    val measuredFps: Double? = null,
    /** Gaps longer than 1.5 frames: dropped or late frames. */
    val longGaps: Int = 0,
    /** False if all frame times could be off by a frame, see [FrameTimes.align]. */
    val startSure: Boolean = true,
) {
    /** What is wrong with the frame times, in words, or null. The video itself can still be fine. */
    val timeWarning: String?
        get() = when {
            videoFrames == 0 || frameTimes == null -> null
            matchedFrames < videoFrames * 0.99 ->
                "Only $matchedFrames of $videoFrames frames have a time from the camera. Do not use this video for the release time."
            !startSure -> "The time of the whole video could be off by one frame. Check it with a tap on the ball."
            else -> null
        }
}

/**
 * Records video with CameraX and gives every frame of the file a time on the phone clock.
 *
 * A Camera2 capture callback, added through Camera2Interop, reports the sensor time stamp of every
 * frame the camera takes. After the recording, the frame times in the MP4 file are matched to those
 * reports (see [FrameTimes]) and written to frametimes.csv. No audio is recorded.
 */
@OptIn(ExperimentalCamera2Interop::class)
class VideoRecorder(context: Context) {
    private val app = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(app)
    private val frames = Collections.synchronizedList(ArrayList<CapturedFrame>())

    /** How long each frame was exposed, by its time stamp. */
    private val exposures = ConcurrentHashMap<Long, Long>()

    /** When [stop] was called, on the clock of the camera time stamps. Null if the recording ended by itself. */
    private var stopNs: Long? = null

    @Volatile
    private var collecting = false
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var timestampSource = "unknown"

    /** Counts the calls to [bind] and [unbind], so an answer that comes late from an older call is dropped. */
    private var bindCall = 0

    /** Which way up the next video is saved, as a Surface.ROTATION value. Null until the screen says so. */
    private var targetRotation: Int? = null

    val isRecording: Boolean get() = recording != null

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            timestamp: Long,
            frameNumber: Long,
        ) {
            if (collecting) frames.add(CapturedFrame(timestamp, SystemClock.elapsedRealtimeNanos()))
        }

        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            if (!collecting) return
            val timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
            exposures[timestamp] = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return
        }
    }

    /**
     * Connects the back camera to [previewView] and gets ready to record at [fps] frames per second.
     * Up to 60 fps uses the normal video mode. Above that it uses the high speed mode, which not every
     * phone has. Then [onReady] is called, or [onError] with what went wrong.
     *
     * A call during a recording is ignored: a new camera setup would end the video.
     */
    fun bind(owner: LifecycleOwner, previewView: PreviewView, fps: Int, onReady: () -> Unit, onError: (String) -> Unit) {
        if (recording != null) return
        val call = ++bindCall
        val future = ProcessCameraProvider.getInstance(app)
        future.addListener({
            if (call != bindCall || recording != null) return@addListener
            try {
                val p = future.get()
                provider = p
                p.unbindAll()
                videoCapture = null
                camera = if (fps > MAX_NORMAL_FPS) {
                    bindHighSpeed(p, owner, previewView, fps, onError)
                } else {
                    bindNormal(p, owner, previewView, fps)
                }
                if (camera != null) {
                    timestampSource = readTimestampSource()
                    targetRotation?.let { videoCapture?.targetRotation = it }
                    onReady()
                }
            } catch (e: Exception) {
                camera = null
                videoCapture = null
                onError("The camera could not start at $fps fps: ${e.message ?: e.javaClass.simpleName}")
            }
        }, mainExecutor)
    }

    /**
     * Lets go of the camera, so it is not kept on while another screen is open.
     * During a recording nothing happens: stop first, the camera is released by the caller afterwards.
     */
    fun unbind() {
        if (recording != null) return
        bindCall++
        runCatching { provider?.unbindAll() }
        camera = null
        videoCapture = null
    }

    /**
     * Saves the next video the right way up for a phone held at [rotation] (a Surface.ROTATION value).
     * The screen can be locked upright while the phone lies on its side, so this follows the phone
     * itself and not the screen. A video that is being recorded keeps the direction it started with.
     */
    fun setTargetRotation(rotation: Int) {
        targetRotation = rotation
        if (recording == null) videoCapture?.targetRotation = rotation
    }

    private fun preview(previewView: PreviewView, range: Range<Int>?): Preview {
        val builder = Preview.Builder()
        if (range != null) {
            builder.setTargetFrameRate(range)
            // The same shape as the Full HD video, so the picture on the screen is what the file gets.
            builder.setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .build(),
            )
        }
        // One callback per capture session. It sees every frame, for preview and video alike.
        Camera2Interop.Extender(builder).setSessionCaptureCallback(captureCallback)
        return builder.build().also { it.surfaceProvider = previewView.surfaceProvider }
    }

    private fun bindNormal(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        previewView: PreviewView,
        fps: Int,
    ): Camera {
        val range = Range(fps, fps)
        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)),
            )
            .build()
        val capture = VideoCapture.Builder(recorder).setTargetFrameRate(range).build()
        val cam = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview(previewView, range), capture)
        videoCapture = capture
        return cam
    }

    private fun bindHighSpeed(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        previewView: PreviewView,
        fps: Int,
        onError: (String) -> Unit,
    ): Camera? {
        val info = provider.getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA)
        val qualities = Recorder.getHighSpeedVideoCapabilities(info)
            ?.getSupportedQualities(DynamicRange.SDR)
            .orEmpty()
        if (qualities.isEmpty()) {
            onError("This phone has no high speed video mode on the back camera. Use 60 or 30 fps.")
            return null
        }
        // Prefer Full HD, then HD, then whatever the phone offers.
        val quality = listOf(Quality.FHD, Quality.HD).firstOrNull { it in qualities } ?: qualities.first()
        val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(quality)).build()
        val capture = VideoCapture.withOutput(recorder)
        val range = Range(fps, fps)
        val config = HighSpeedVideoSessionConfig.Builder(capture)
            .setPreview(preview(previewView, null))
            .setFrameRateRange(range)
            // Slow motion would stretch the time stamps in the file and break frametimes.csv.
            .setSlowMotionEnabled(false)
            .build()
        val ranges = info.getSupportedFrameRateRanges(config)
        if (range !in ranges) {
            onError("$fps fps is not offered in high speed mode. Offered: ${ranges.joinToString()}")
            return null
        }
        val cam = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, config)
        videoCapture = capture
        return cam
    }

    /** Starts recording to [videoFile]. frametimes.csv is written next to it, as [frameTimesFile]. */
    @SuppressLint("MissingPermission") // No audio, so only the camera permission is needed.
    fun start(videoFile: File, frameTimesFile: File, onDone: (VideoResult) -> Unit) {
        if (recording != null) return onDone(failed(videoFile, "A recording is already running."))
        val capture = videoCapture ?: return onDone(failed(videoFile, CAMERA_NOT_READY))
        frames.clear()
        exposures.clear()
        stopNs = null
        collecting = true
        val options = FileOutputOptions.Builder(videoFile).build()
        recording = try {
            capture.output.prepareRecording(app, options).start(mainExecutor) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    collecting = false
                    recording = null
                    onDone(finish(videoFile, frameTimesFile, endMessage(event.error, event.cause?.message)))
                }
            }
        } catch (e: Exception) {
            // For example when the camera was closed between the check above and this call.
            collecting = false
            return onDone(failed(videoFile, "The recording could not start: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    fun stop() {
        val running = recording ?: return
        // CameraX reads the time inside this call and keeps the frames up to it. A camera that is not
        // REALTIME uses the clock of System.nanoTime().
        if (stopNs == null) {
            stopNs = if (timestampSource == "REALTIME") SystemClock.elapsedRealtimeNanos() else System.nanoTime()
        }
        running.stop()
    }

    /**
     * Writes the frame times if the file has video in it, also after an early end. CameraX keeps what was
     * recorded when the camera stops or the phone runs out of space, so the file decides, not the error.
     */
    private fun finish(videoFile: File, frameTimesFile: File, early: String?): VideoResult {
        if (!videoFile.exists() || videoFile.length() == 0L) {
            videoFile.delete()
            return failed(videoFile, early ?: "No video was saved.")
        }
        val source = timestampSource
        val reported = synchronized(frames) { frames.toList() }
        return try {
            val pts = readVideoPtsUs(videoFile)
            // After an early end the stop moment says nothing about the last frame.
            val alignment = FrameTimes.align(
                reported.map { it.sensorTsNs }, pts, stopNs.takeIf { early == null }, exposures.toMap(),
            )
            val aligned = alignment.frames
            val offset = FrameTimes.clockOffsetNs(reported, realtimeSource = source == "REALTIME")
            frameTimesFile.bufferedWriter().use { FrameTimes.writeCsv(it, aligned, offset) }
            VideoResult(
                videoFile, frameTimesFile, aligned.size, aligned.count { it.matched }, reported.size, source, early,
                measuredFps = FrameTimes.measuredFps(aligned),
                longGaps = FrameTimes.longGaps(aligned),
                startSure = alignment.startSure,
            )
        } catch (e: Exception) {
            failed(videoFile, listOfNotNull(early, "The frame times could not be written: ${e.message}").joinToString(" "))
        }
    }

    private fun readTimestampSource(): String {
        val info = camera?.cameraInfo ?: return "unknown"
        val value = Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
        return if (value == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) "REALTIME" else "UNKNOWN"
    }

    private fun failed(video: File, message: String) =
        VideoResult(video, null, 0, 0, frames.size, timestampSource, message)

    companion object {
        /** Above this the high speed mode is used. */
        const val MAX_NORMAL_FPS = 60

        const val CAMERA_NOT_READY = "The camera was not ready. No video was recorded."
        const val CAMERA_STOPPED =
            "The camera stopped before the end, for example because the app left the screen. The video is saved up to that moment."

        /** Why a recording ended by itself, in words, or null if it ended because we stopped it. */
        fun endMessage(error: Int, cause: String?): String? = when (error) {
            VideoRecordEvent.Finalize.ERROR_NONE -> null
            VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> CAMERA_STOPPED
            VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE ->
                "The phone ran out of space. The video is saved up to that moment."
            VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED ->
                "The video file reached the largest size the phone allows. The video is saved up to that moment."
            VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED ->
                "The video reached the longest length the phone allows. The video is saved up to that moment."
            VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA ->
                "The recording was too short. No video was saved."
            else -> "The camera reported a problem (code $error${cause?.let { ", $it" } ?: ""}). Check the video before you use it."
        }

        /** Presentation times of the video frames in the file, in microseconds, sorted. */
        fun readVideoPtsUs(file: File): List<Long> {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val track = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                } ?: error("no video track in ${file.name}")
                extractor.selectTrack(track)
                val pts = ArrayList<Long>()
                while (extractor.sampleTime >= 0) {
                    pts.add(extractor.sampleTime)
                    extractor.advance()
                }
                return pts.sorted()
            } finally {
                extractor.release()
            }
        }
    }
}
