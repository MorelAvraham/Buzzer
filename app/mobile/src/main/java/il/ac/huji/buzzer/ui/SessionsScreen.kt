package il.ac.huji.buzzer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import il.ac.huji.buzzer.analysis.SessionDetails
import il.ac.huji.buzzer.record.SessionController
import il.ac.huji.buzzer.record.SessionFolder
import il.ac.huji.buzzer.record.SessionFolders
import il.ac.huji.buzzer.ui.theme.Court

/** The recordings on this phone, newest first. */
@Composable
fun SessionsScreen(onOpen: (String) -> Unit, onRecord: () -> Unit) {
    val context = LocalContext.current
    val base = remember { SessionController.sessionsDir(context) }
    var version by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        version++
        onPauseOrDispose {}
    }
    val sessions = remember(version) { SessionFolders.list(base) }

    ScreenFrame(title = "Sessions") {
        Body("${SessionFolders.formatBytes(sessions.sumOf { it.bytes })} used, ${SessionFolders.formatBytes(freeBytes(context, base))} free")
        if (sessions.isEmpty()) {
            EmptyState(
                "No recordings yet",
                "Record your first session. It is saved on this phone and shows up here.",
            ) {
                MainButton("Record a session", onRecord, icon = Icons.Record)
            }
        }
        for (s in sessions) SessionRow(s) { onOpen(s.name) }
        OpenRow(
            SampleData.LIST_TITLE,
            SampleData.LIST_TEXT,
            Icons.Info,
            badge = { SampleBadge() },
        ) { onOpen(SessionDetails.SAMPLE) }
    }
}

@Composable
private fun SessionRow(s: SessionFolder, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sessionTitle(s.name), style = MaterialTheme.typography.headlineSmall, color = Court.colors.chalk)
                Body(sessionDay(s.name) ?: s.name)
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Forward, contentDescription = null, tint = Court.colors.muted, modifier = Modifier.size(20.dp))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val (text, tone) = sessionState(s)
            StatusLabel(text, tone, Modifier.weight(1f))
            Body(SessionFolders.formatBytes(s.bytes))
        }
    }
}

/** What is in the folder, in words. */
fun sessionState(s: SessionFolder): Pair<String, Tone> {
    val missing = s.missing.toSet()
    return when {
        s.name.startsWith("videotest_") -> "Video only, for testing" to Tone.QUIET
        s.files.any { it.name.endsWith("_shots.csv") } -> "Analysed" to Tone.GOOD
        missing.isEmpty() -> "Complete" to Tone.GOOD
        "_video.mp4" in missing -> "No video" to Tone.WARN
        "_hand.csv" in missing -> "No hand sensor" to Tone.WARN
        else -> "Some files are missing" to Tone.WARN
    }
}

@Composable
fun DeleteDialog(title: String, onDelete: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Court.colors.panel,
        title = { Text("Delete $title?") },
        text = { Text("The video and the data are deleted from this phone. Share them first if you need them.") },
        confirmButton = { TextButton(onClick = onDelete) { Text("Delete", color = Court.colors.bad) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel", color = Court.colors.chalk) } },
    )
}
