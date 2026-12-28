package il.ac.huji.buzzer.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import il.ac.huji.buzzer.analysis.SessionDetails
import il.ac.huji.buzzer.ble.Link
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.record.SessionController
import il.ac.huji.buzzer.record.SessionFolders
import il.ac.huji.buzzer.ui.theme.Court

/** The first screen: is everything ready, and one large button to start. */
@Composable
fun HomeScreen(
    sleeve: SleeveConnection,
    onRecord: () -> Unit,
    onSleeve: () -> Unit,
    onSession: (String) -> Unit,
) {
    val context = LocalContext.current
    val state by sleeve.state.collectAsStateWithLifecycle()
    // Read again when the person comes back, for example from the phone settings.
    var visit by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        visit++
        onPauseOrDispose {}
    }
    val base = remember { SessionController.sessionsDir(context) }
    val free = remember(visit) { freeBytes(context, base) }
    val camera = remember(visit) { hasCameraPermission(context) }
    val last = remember(visit) { SessionFolders.list(base).firstOrNull { !it.name.startsWith("videotest_") } }
    val connected = state.link == Link.CONNECTED

    ScreenFrame(title = "Buzzer") {
        CourtHero {
            Text(
                "Free throw practice",
                style = MaterialTheme.typography.displaySmall,
                color = Court.colors.chalk,
            )
            Spacer(Modifier.height(4.dp))
            Body(
                if (connected) "Ready to record the video and your hand together."
                else "Film your shots. Connect the sleeve to record your hand too.",
                Modifier.fillMaxWidth(0.56f),
                color = Court.colors.chalk,
            )
        }
        MainButton("Record a session", onRecord, icon = Icons.Record)

        Panel {
            PanelTitle("Before you shoot")
            CheckLine(connected, "Sleeve", linkText(state), missing = Tone.QUIET)
            CheckLine(camera, "Camera", if (camera) "allowed" else "asked when you record", missing = Tone.QUIET)
            val space = SessionFolders.storageWarning(free, 30) == null
            CheckLine(space, "Space", "${SessionFolders.formatBytes(free)} free")
            if (!connected) {
                QuietButton("Connect the sleeve", onSleeve, Modifier.fillMaxWidth(), icon = Icons.Bluetooth)
            }
        }

        if (last != null) {
            OpenRow(
                "Last session",
                listOfNotNull(sessionTitle(last.name), sessionDay(last.name)).joinToString(", "),
                Icons.Pulse,
            ) { onSession(last.name) }
        }
        OpenRow(
            SampleData.HOME_TITLE,
            SampleData.HOME_TEXT,
            Icons.Info,
            badge = { SampleBadge() },
        ) { onSession(SessionDetails.SAMPLE) }
    }
}

/** The free throw line and circle seen from above, with a shot on its way to the rim. */
@Composable
private fun CourtHero(content: @Composable () -> Unit) {
    val c = Court.colors
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.panel)) {
        Canvas(Modifier.fillMaxWidth().height(216.dp)) {
            // Metres on the court, from the baseline up. The hoop is on the right.
            val m = size.height / 6.1f
            val rim = Offset(size.width - 1.55f * m, size.height * 0.5f)
            val lineX = rim.x - 4.2f * m
            val s = Stroke(2.5.dp.toPx())
            val half = 2.45f * m
            drawRect(c.raised, Offset(lineX, rim.y - half), Size(size.width - lineX, 2 * half))
            drawRect(c.edge, Offset(lineX, rim.y - half), Size(size.width - lineX + 20f, 2 * half), style = s)
            val r = 1.8f * m
            drawArc(c.edge, 90f, 180f, false, Offset(lineX - r, rim.y - r), Size(2 * r, 2 * r), style = s)
            drawArc(
                c.edge, -90f, 180f, false, Offset(lineX - r, rim.y - r), Size(2 * r, 2 * r),
                style = Stroke(2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 8.dp.toPx()))),
            )
            drawLine(c.chalk, Offset(rim.x + 0.38f * m, rim.y - 0.9f * m), Offset(rim.x + 0.38f * m, rim.y + 0.9f * m), 4.dp.toPx())
            drawCircle(c.chalk, 0.26f * m, rim, style = Stroke(3.dp.toPx()))
        }
        Box(Modifier.matchParentSize().background(heroShade()))
        Canvas(Modifier.fillMaxWidth().height(216.dp)) {
            val m = size.height / 6.1f
            val rim = Offset(size.width - 1.55f * m, size.height * 0.5f)
            val from = Offset(rim.x - 1.95f * m, size.height - 0.85f * m)
            val dots = PathEffect.dashPathEffect(floatArrayOf(2f, 9.dp.toPx()))
            val shot = Path().apply {
                moveTo(from.x, from.y)
                cubicTo(from.x + 0.1f * m, rim.y - 1.2f * m, rim.x - 0.7f * m, rim.y - 2.6f * m, rim.x, rim.y)
            }
            drawPath(shot, c.ball, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, pathEffect = dots))
            ball(from, 0.42f * m, c.ball, c.onBall)
        }
        Column(Modifier.padding(22.dp)) { content() }
    }
}

@Composable
private fun heroShade() = Brush.horizontalGradient(
    0f to Court.colors.panel,
    0.45f to Court.colors.panel.copy(alpha = 0.7f),
    1f to Court.colors.panel.copy(alpha = 0f),
)

fun hasCameraPermission(context: Context) =
    context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
