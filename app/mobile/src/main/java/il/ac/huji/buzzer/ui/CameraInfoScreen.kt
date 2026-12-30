package il.ac.huji.buzzer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import il.ac.huji.buzzer.camera.CameraInfo
import il.ac.huji.buzzer.camera.CameraInfoReader

/** The frame rate we plan to film at (app/README.md). */
private const val PLANNED_FPS = 120

/** Issue #17: shows what we need to know about the cameras of this phone. */
@Composable
fun CameraInfoScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val report = remember { runCatching { CameraInfoReader.read(context) } }
    ScreenFrame(
        title = "Camera info",
        onBack = onBack,
        bottom = report.getOrNull()?.let { r ->
            { MainButton("Copy the camera table", { copy(context, r.toMarkdown()) }) }
        },
    ) {
        report.onFailure { Notice("Could not read the cameras: ${it.message}", Tone.BAD) }
        report.onSuccess { r ->
            Body("${r.manufacturer} ${r.model}, Android ${r.androidVersion} (API ${r.sdk})")
            if (r.cameras.isEmpty()) EmptyState("No cameras reported", "This phone did not list any cameras. Try again after a restart, or use another phone.")
            for (c in r.cameras.sortedByDescending { it.facing == "back" }) CameraPanel(c)
        }
    }
}

@Composable
private fun CameraPanel(c: CameraInfo) {
    val fastest = maxOf(c.maxFps ?: 0, c.maxHighSpeedFps ?: 0)
    val exact = c.timestampSource == "REALTIME"
    Panel {
        PanelTitle("Camera ${c.id}, ${c.facing}")
        CheckLine(fastest >= PLANNED_FPS, if (fastest >= PLANNED_FPS) "Offers $PLANNED_FPS fps" else "Does not offer $PLANNED_FPS fps")
        CheckLine(exact, if (exact) "Exact frame times" else "Frame times are estimated")
        Rule()
        DetailRow("Normal video, up to", c.maxFps?.let { "$it fps" } ?: "not reported")
        DetailRow("Slow motion, up to", c.maxHighSpeedFps?.let { "$it fps" } ?: "none")
        DetailRow("Clock of the frames", c.timestampSource)
        DetailRow("Hardware level", c.hardwareLevel)
    }
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("Camera info", text))
    // Android 13 and newer show their own note when something is copied.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) say(context, "Copied. Paste it into issue #17.")
}
