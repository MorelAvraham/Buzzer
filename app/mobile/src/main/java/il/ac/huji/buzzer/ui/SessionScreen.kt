package il.ac.huji.buzzer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import il.ac.huji.buzzer.analysis.MadeAverage
import il.ac.huji.buzzer.analysis.ResultImport
import il.ac.huji.buzzer.analysis.SessionDetails
import il.ac.huji.buzzer.analysis.ShotResult
import il.ac.huji.buzzer.analysis.SnapDetector
import il.ac.huji.buzzer.record.SessionController
import il.ac.huji.buzzer.record.SessionFolder
import il.ac.huji.buzzer.record.SessionFolders
import il.ac.huji.buzzer.ui.theme.Court
import il.ac.huji.buzzer.ui.theme.steady
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reads a session off the main thread. Null while it loads. [version] reads it again. */
@Composable
fun loadSession(name: String, version: Int = 0): Pair<SessionFolder?, SessionDetails?> {
    val context = LocalContext.current
    val folder = remember(name, version) {
        SessionFolders.list(SessionController.sessionsDir(context)).firstOrNull { it.name == name }
    }
    val details by produceState<SessionDetails?>(null, name, version) {
        value = withContext(Dispatchers.IO) {
            if (name == SessionDetails.SAMPLE) SessionDetails.sample(context) else folder?.let(SessionDetails::load)
        }
    }
    return folder to details
}

/** One session: the shots if the laptop has analysed it, the hand sensor, and the files. */
@Composable
fun SessionScreen(name: String, onShot: (String, Int) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val (folder, details) = loadSession(name, version)
    var deleting by remember { mutableStateOf(false) }
    var importMessage by remember { mutableStateOf<Pair<String, Tone>?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || folder == null) return@rememberLauncherForActivityResult
        scope.launch {
            importMessage = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                    ResultImport.save(folder.folder, text)
                }.fold({ (if (it == "shots") "Shot results added." else "Ball positions added.") to Tone.GOOD }, { (it.message ?: "Could not read the file.") to Tone.BAD })
            }
            version++
        }
    }

    ScreenFrame(title = sessionTitle(name), onBack = onBack) {
        sessionDay(name)?.let { Body(it) }
        if (SampleData.isSampleSession(name)) SampleBanner(SampleData.SESSION_BANNER)
        if (details == null) {
            if (folder == null && name != SessionDetails.SAMPLE) {
                EmptyState("This session is not on the phone", "It was deleted, or the files were moved away.") {
                    QuietButton("Back", onBack, Modifier.fillMaxWidth(), icon = Icons.Back)
                }
            } else {
                Loading()
            }
            return@ScreenFrame
        }
        for (p in details.problems) Notice(p, Tone.BAD)
        importMessage?.let { (text, tone) -> Notice(text, tone) }

        if (details.shots.isNotEmpty()) ShotsPanel(details) { onShot(name, it) }
        HandPanel(details)
        if (details.hand == null && details.shots.isEmpty() && details.problems.isEmpty()) {
            EmptyState(
                "Nothing to show yet",
                "This folder has no hand sensor file and no shot results. Share it, or record a new session.",
            )
        }

        if (folder != null) {
            if (details.shots.isEmpty() && !name.startsWith("videotest_")) {
                Panel {
                    PanelTitle("Shots")
                    Body("Release height, made or missed, and the ball path come from the analysis on the laptop. Share the session, run it, and add the results here.")
                    QuietButton("Add results from the laptop", { pick.launch(arrayOf("text/*", "application/octet-stream")) }, Modifier.fillMaxWidth(), icon = Icons.Import)
                }
            } else if (details.frames.isEmpty() && details.shots.isNotEmpty()) {
                QuietButton("Add ball positions", { pick.launch(arrayOf("text/*", "application/octet-stream")) }, Modifier.fillMaxWidth(), icon = Icons.Import)
            }
            if (!name.startsWith("videotest_")) FilesPanel(folder)
            details.info?.let { i ->
                Panel {
                    PanelTitle("Recording")
                    i.shotType?.let { DetailRow("Shot type", it) }
                    i.cameraSide?.let { DetailRow("Camera on the player's", it) }
                    DetailRow("Frame rate", i.measuredFps?.let { "${number(it)} of ${i.askedFps} fps" } ?: "not measured")
                    DetailRow("Lost packets", "${count(i.packetsLost)} of ${count(i.packetsReceived + i.packetsLost)}")
                    DetailRow("Clock checks", count(i.clockPings))
                    DetailRow("Folder", name)
                    i.notes?.let { Body(it) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuietButton("Share", { shareFiles(context, folder.files, "Share ${folder.name}") }, Modifier.weight(1f), icon = Icons.Share)
                QuietButton("Delete", { deleting = true }, Modifier.weight(1f), icon = Icons.Delete, color = Court.colors.bad)
            }
        }
    }

    if (deleting && folder != null) {
        DeleteDialog(
            sessionTitle(name),
            onDelete = {
                deleting = false
                SessionFolders.delete(SessionController.sessionsDir(context), folder.folder)
                onBack()
            },
            onCancel = { deleting = false },
        )
    }
}

@Composable
private fun ShotsPanel(d: SessionDetails, onShot: (Int) -> Unit) {
    val made = d.shots.count { it.made == true }
    val all = MadeAverage.of(d.shots)
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$made of ${d.shots.size}", style = MaterialTheme.typography.displayLarge.steady(), color = Court.colors.chalk)
                Text("shots made", style = MaterialTheme.typography.titleMedium, color = Court.colors.muted)
            }
        }
        ShotStrip(d.shots)
        if (all != null) {
            Rule()
            Text("Average of your made shots", style = MaterialTheme.typography.labelMedium, color = Court.colors.muted)
            StatRow {
                all.releaseHeightM?.let { Stat("Release height", number(it, 2), Modifier.weight(1f), unit = "m") }
                all.releaseAngleDeg?.let { Stat("Release angle", number(it, 0), Modifier.weight(1f), unit = "°") }
                all.snapDps?.let { Stat("Wrist snap", number(it, 0), Modifier.weight(1f), unit = "°/s") }
            }
        }
    }
    Panel {
        PanelTitle("Shot by shot")
        d.shots.forEachIndexed { i, s ->
            if (i > 0) Rule()
            ShotRow(s) { onShot(s.shot) }
        }
    }
}

/** The tally a coach keeps on paper: a full circle for a make, an empty one for a miss. */
@Composable
private fun ShotStrip(shots: List<ShotResult>) {
    val c = Court.colors
    val text = shots.joinToString { "shot ${it.shot} ${madeText(it.made).lowercase()}" }
    Column(Modifier.semantics { contentDescription = text }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (line in shots.chunked(10)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (s in line) {
                    val dot = Modifier.size(22.dp).clip(CircleShape)
                    Box(if (s.made == true) dot.background(c.good) else dot.border(2.5.dp, if (s.made == null) c.muted else c.bad, CircleShape))
                }
            }
        }
    }
}

fun madeText(made: Boolean?) = when (made) {
    true -> "Made"
    false -> "Missed"
    null -> "Not known"
}

fun madeTone(made: Boolean?) = when (made) {
    true -> Tone.GOOD
    false -> Tone.BAD
    null -> Tone.QUIET
}

@Composable
private fun ShotRow(s: ShotResult, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${s.shot}", style = MaterialTheme.typography.headlineMedium.steady(), color = Court.colors.chalk, modifier = Modifier.width(40.dp))
        StatusLabel(madeText(s.made), madeTone(s.made), Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(s.releaseHeightM?.let { "${number(it, 2)} m" } ?: "-", style = MaterialTheme.typography.titleMedium.steady(), color = Court.colors.chalk)
            Text(s.snapDps?.let { "${number(it, 0)} °/s" } ?: "-", style = MaterialTheme.typography.bodySmall.steady(), color = Court.colors.muted)
        }
        Spacer(Modifier.width(10.dp))
        Icon(Icons.Forward, contentDescription = "Open shot ${s.shot}", tint = Court.colors.muted, modifier = Modifier.size(20.dp))
    }
}

/** What the hand sensor saw during the whole session. This part is computed on the phone. */
@Composable
private fun HandPanel(d: SessionDetails) {
    val hand = d.hand ?: return
    val marks = if (d.shots.isNotEmpty()) {
        d.shots.map { Mark((it.releaseMs - hand.startMs) / 1000, "${it.shot}") }
    } else {
        d.snaps.mapIndexed { i, s -> Mark((s.tMs - hand.startMs) / 1000, "${i + 1}") }
    }
    Panel {
        PanelTitle("Your hand")
        SpeedChart(
            bins = remember(d) { hand.buckets(320).toList() },
            fromSecond = 0.0,
            seconds = hand.durationS,
            marks = if (marks.size <= 12) marks else emptyList(),
            top = niceTop(hand.peak),
            description = "Turning speed of the hand over ${number(hand.durationS)} seconds, with ${plural(d.snaps.size, "wrist snap")}",
        )
        StatRow {
            Stat("Wrist snaps", count(d.snaps.size), Modifier.weight(1f))
            Stat("Fastest", count(hand.peak.toInt()), Modifier.weight(1f), unit = "°/s")
            Stat("Length", clock((hand.durationS * 1000).toLong()), Modifier.weight(1f))
        }
        Body(
            "A snap is a turn faster than ${SnapDetector.THRESHOLD_DPS.toInt()} °/s. This first rule has not been checked on real shots yet.",
        )
    }
}
