package il.ac.huji.buzzer.ui

import android.Manifest
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import il.ac.huji.buzzer.camera.VideoRecorder
import il.ac.huji.buzzer.camera.VideoResult
import il.ac.huji.buzzer.record.SessionFolders
import il.ac.huji.buzzer.ui.theme.Court
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Frame rates to try. 120 fps uses the high speed mode, which not every phone has. The plan is 120 fps:
 * at 30 fps a frame is 33 ms, and the target for the release time is 20 ms.
 */
val FRAME_RATES = listOf(30, 60, 120)

/** Issue #20: record a video and write the phone clock time of every frame. */
@Composable
fun VideoTestScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val permission = rememberPermission(arrayOf(Manifest.permission.CAMERA))
    var fps by rememberSaveable { mutableIntStateOf(30) }
    var recording by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf(CameraState.OFF) }
    var cameraTry by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<VideoResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val recorder = remember { VideoRecorder(context) }
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    KeepScreenOn(recording)
    // Leaving the screen ends a test and gives the camera back. The result of such a test is not shown anywhere.
    BackHandler(enabled = recording) { recorder.stop() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { recorder.stop() }
    if (permission.granted) {
        DisposableEffect(Unit) {
            onDispose {
                recorder.stop()
                recorder.unbind()
            }
        }
        LaunchedEffect(fps, cameraTry) {
            error = null
            camera = CameraState.STARTING
            recorder.bind(
                owner, previewView, fps,
                onReady = { camera = CameraState.READY },
                onError = {
                    camera = CameraState.FAILED
                    error = it
                },
            )
        }
    }

    ScreenFrame(
        title = "Video test",
        onBack = { if (recording) recorder.stop() else onBack() },
        bottom = {
            when {
                !permission.granted && permission.blocked ->
                    MainButton("Open the app settings", permission.openSettings, icon = Icons.Tools)
                !permission.granted -> MainButton("Allow camera", permission.ask, icon = Icons.Camera)
                recording -> MainButton("Stop", { recorder.stop() }, color = Court.colors.chalk, onColor = Court.colors.floor)
                else -> MainButton("Record a test", {
                    val dir = newTestFolder(context)
                    recording = true
                    result = null
                    recorder.start(File(dir, "video.mp4"), File(dir, "frametimes.csv")) {
                        recording = false
                        result = it
                        // A test without a video leaves no empty folder behind.
                        if (dir.listFiles().isNullOrEmpty()) dir.delete()
                    }
                }, icon = Icons.Record, enabled = camera == CameraState.READY)
            }
        },
    ) {
        if (!permission.granted) {
            if (permission.blocked) {
                Explain(
                    "The camera is not allowed",
                    "Android no longer asks. Open the app settings, choose Permissions, and allow the camera. Then come back here.",
                )
            } else {
                Explain("Measure the frame rate", "The app needs the camera to film a short test.")
            }
            return@ScreenFrame
        }
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(24.dp)).background(Color.Black)) {
            AndroidView(factory = { previewView }, modifier = Modifier.matchParentSize())
            if (camera != CameraState.READY && !recording) {
                Text(
                    if (camera == CameraState.FAILED) "No picture" else "Starting the camera",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        Choice("Frames per second to try", FRAME_RATES, fps, { fps = it }, { "$it" }, enabled = !recording)
        error?.let { Notice(it, Tone.BAD) { QuietButton("Try again", { cameraTry++ }, Modifier.fillMaxWidth()) } }
        if (!recording) {
            val free = freeBytes(context, context.getExternalFilesDir("sessions") ?: context.filesDir)
            SessionFolders.storageWarning(free, fps)?.let { Notice(it, Tone.WARN) }
        }
        val r = result
        if (r == null) {
            Body(
                if (recording) "Recording. Stop after about 10 seconds."
                else "Record about 10 seconds. The app then measures the real frame rate from the time of every frame.",
            )
        } else {
            r.error?.let { Notice(it, if (r.videoFrames > 0) Tone.WARN else Tone.BAD) }
            r.timeWarning?.let { Notice(it, Tone.WARN) }
            if (r.videoFrames > 0) {
                Panel {
                    PanelTitle("Result")
                    StatRow {
                        Stat("Real frame rate", r.measuredFps?.let { number(it) } ?: "-", Modifier.weight(1f), unit = "fps", big = true)
                        Stat("Dropped or late", count(r.longGaps), Modifier.weight(1f), big = true)
                    }
                    DetailRow("Video frames", count(r.videoFrames))
                    DetailRow("With a time from the camera", count(r.matchedFrames))
                    DetailRow("Reported by the camera", count(r.reportedFrames))
                    DetailRow("Clock of the frame times", r.timestampSource)
                    r.video.parentFile?.let { DetailRow("Folder", it.name) }
                }
            }
        }
    }
}

/** A new folder for a test recording, inside the app's own storage. */
private fun newTestFolder(context: Context): File {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
    val base = context.getExternalFilesDir("sessions") ?: context.filesDir
    return File(base, "videotest_$stamp").also { it.mkdirs() }
}
