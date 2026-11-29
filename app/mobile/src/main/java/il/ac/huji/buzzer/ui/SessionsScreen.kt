package il.ac.huji.buzzer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import il.ac.huji.buzzer.record.SessionController
import il.ac.huji.buzzer.record.SessionFolder
import il.ac.huji.buzzer.record.SessionFolders

/** The recordings on this phone, with share and delete. */
@Composable
fun SessionsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val base = remember { SessionController.sessionsDir(context) }
    var version by remember { mutableIntStateOf(0) }
    val sessions = remember(version) { SessionFolders.list(base) }
    var toDelete by remember { mutableStateOf<SessionFolder?>(null) }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Sessions on this phone", style = MaterialTheme.typography.headlineSmall)
        Text("Free space: ${SessionFolders.formatBytes(freeBytes(context, base))}")
        if (sessions.isEmpty()) Text("No recordings yet.")
        for (s in sessions) {
            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.name, style = MaterialTheme.typography.titleMedium)
                    Text("${s.files.size} files, ${SessionFolders.formatBytes(s.bytes)}")
                    if (!s.complete && !s.name.startsWith("videotest_")) {
                        Text("Missing: ${s.missing.joinToString()}", color = MaterialTheme.colorScheme.error)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { shareFiles(context, s.files, "Share ${s.name}") }) { Text("Share") }
                        OutlinedButton(onClick = { toDelete = s }) { Text("Delete") }
                    }
                }
            }
        }
    }

    toDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete ${s.name}?") },
            text = { Text("The video and the data of this session are deleted from the phone. Share them first if you need them.") },
            confirmButton = {
                TextButton(onClick = {
                    SessionFolders.delete(base, s.folder)
                    toDelete = null
                    version++
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } },
        )
    }
}
