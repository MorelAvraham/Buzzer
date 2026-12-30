package il.ac.huji.buzzer.ui

import android.Manifest
import android.content.res.Configuration
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import il.ac.huji.buzzer.analysis.LiveShot
import il.ac.huji.buzzer.analysis.MadeAverage
import il.ac.huji.buzzer.ble.Link
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.ble.SleeveState
import il.ac.huji.buzzer.camera.VideoRotation
import il.ac.huji.buzzer.record.LiveCounts
import il.ac.huji.buzzer.record.SessionController
import il.ac.huji.buzzer.record.SessionFolder
import il.ac.huji.buzzer.record.SessionFolders
import il.ac.huji.buzzer.record.SessionForm
import il.ac.huji.buzzer.record.SessionName
import il.ac.huji.buzzer.record.SessionSummary
import il.ac.huji.buzzer.ui.theme.Court
import il.ac.huji.buzzer.ui.theme.steady

/** How long the app reminds the player to tap the sensor on the ball (#23). */
private const val TAP_REMINDER_MS = 6_000L

/** Why the Start button cannot be used yet, in the order the person can do something about it. Null if it can. */
fun startBlocker(playerOk: Boolean, camera: CameraState, enoughSpace: Boolean, clockReady: Boolean = true): String? = when {
    camera == CameraState.FAILED -> "The camera did not start. Try again above."
    camera != CameraState.READY -> "Starting the camera"
    !enoughSpace -> "Not enough free space for a video. Share and delete old sessions first."
    !playerOk -> "Add a player code to start."
    !clockReady -> "Finish the clock check and the tap test first."
    else -> null
}

/** What the app says about a shot that differs. It names a difference, not a mistake. */
fun differenceText(shot: LiveShot): String? {
    val d = shot.difference ?: return null
    val where = when (d.point) {
        SensorPoint.HAND -> "hand"
        SensorPoint.FOREARM -> "forearm"
        SensorPoint.UPPER_ARM -> "upper arm"
    }
    return "Shot ${shot.number}: the $where was ${if (d.faster) "faster" else "slower"} than in your made shots."
}

/**
 * Issue #22: record one session (video and hand sensor) and export the folder.
 * One screen with three moments: set up, record, and what was saved. The recording itself lives in
 * [RecordViewModel]. The camera picture keeps its place when the phone is turned, see [RecordLayout].
 */
@Composable
fun RecordScreen(
    vm: RecordViewModel,
    sleeve: SleeveConnection,
    settings: AppSettings,
    onOpenSleeve: () -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val state by vm.state.collectAsStateWithLifecycle()
    val sleeveState by sleeve.state.collectAsStateWithLifecycle()
    val permission = rememberPermission(arrayOf(Manifest.permission.CAMERA))
    val phase = state.phase

    val last = remember { settings.lastForm }
    var playerText by rememberSaveable { mutableStateOf(last.player) }
    var shotType by rememberSaveable { mutableStateOf("free throw") }
    var plannedText by rememberSaveable { mutableStateOf("") }
    var side by rememberSaveable { mutableStateOf(last.side) }
    var distanceText by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var fps by rememberSaveable { mutableIntStateOf(last.fps) }
    var rateHz by rememberSaveable { mutableIntStateOf(last.sensorRateHz) }
    var vibrate by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    var clockRetry by remember { mutableIntStateOf(0) }

    var elapsedMs by remember { mutableLongStateOf(0L) }
    /** Goes up with every mark, so that the counts change at once and not with the next tick of the clock. */
    var marked by remember { mutableIntStateOf(0) }
    val counts = remember(elapsedMs, marked, phase) { vm.counts }
    var askToStop by remember { mutableStateOf(false) }
    val free = remember(phase) { freeBytes(context, SessionController.sessionsDir(context)) }

    KeepScreenOn(state.running)
    BackHandler(enabled = state.running) { askToStop = phase == RecordPhase.RECORDING }
    // Android closes the camera when the app is not on the screen. Stop first, so the files are closed in order.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.stop(RecordViewModel.INTERRUPTED) }
    LaunchedEffect(phase) {
        if (phase != RecordPhase.RECORDING) {
            askToStop = false
            return@LaunchedEffect
        }
        elapsedMs = 0
        val start = withFrameMillis { it }
        // Ten times a second is enough for the clock and the counters.
        while (true) {
            val t = withFrameMillis { it } - start
            if (t / 100 != elapsedMs / 100) elapsedMs = t
        }
    }

    if (!permission.granted) {
        ScreenFrame(
            title = "Record",
            bottom = {
                if (permission.blocked) {
                    MainButton("Open the app settings", permission.openSettings, icon = Icons.Tools)
                } else {
                    MainButton("Allow camera", permission.ask, icon = Icons.Camera)
                }
            },
        ) {
            if (permission.blocked) {
                Explain(
                    "The camera is not allowed",
                    "Android no longer asks. Open the app settings, choose Permissions, and allow the camera. Then come back here.",
                )
            } else {
                Explain(
                    "Film your shots",
                    "The app needs the camera to film the ball and the rim. No sound is recorded, and the video stays on this phone until you share it.",
                )
            }
        }
        return
    }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val showCamera = phase != RecordPhase.DONE
    // A view that can be clipped to round corners and resized without the picture breaking.
    // FIT_CENTER shows the whole frame, so what is on the screen is what the video gets.
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }
    var cameraTry by remember { mutableIntStateOf(0) }
    val rotation = rememberPhoneRotation()
    if (showCamera) {
        // The camera is taken while this screen shows a picture, and given back when it does not:
        // on another screen, and on the summary. "Record again" and "Try again" start it fresh.
        DisposableEffect(Unit) { onDispose { vm.closeCamera() } }
        LaunchedEffect(fps, cameraTry) { vm.openCamera(owner, previewView, fps) }
        // Never during a recording: a video keeps the direction it started with.
        LaunchedEffect(rotation, state.camera) { if (!state.running) vm.setVideoRotation(rotation) }
    }

    val sleeveConnected = sleeveState.link == Link.CONNECTED
    val clockTap = rememberClockTap(
        sleeve, sleeveConnected, phase == RecordPhase.SETUP, rateHz, clockRetry,
    )
    // A new link, a new try or a new recording asks again.
    var clockSkipped by remember(sleeveConnected, clockRetry, phase == RecordPhase.SETUP) { mutableStateOf(false) }
    val clockReady = !sleeveConnected || clockTap.passed || clockSkipped
    DisposableEffect(Unit) {
        onDispose {
            val p = vm.state.value.phase
            if (p != RecordPhase.RECORDING && p != RecordPhase.SAVING) sleeve.stopStreaming()
        }
    }
    LaunchedEffect(phase) {
        sleeve.sessionHold = phase == RecordPhase.RECORDING || phase == RecordPhase.SAVING
    }

    val player = SessionName.normalisePlayer(playerText)
    val blocker = startBlocker(player != null, state.camera, SessionFolders.enoughToStart(free, fps), clockReady)
    fun start() {
        val form = SessionForm(
            player = player ?: return,
            shotType = shotType.trim().ifEmpty { "free throw" },
            plannedShots = plannedText.toIntOrNull(),
            cameraSide = side,
            cameraDistanceM = distanceText.replace(',', '.').toDoubleOrNull(),
            notes = notes.trim(),
            frameRate = fps,
            sensorRateHz = rateHz,
            vibrate = vibrate,
            clockCheck = if (!sleeveConnected) null else if (clockTap.passed) "passed" else "skipped",
        )
        if (vm.start(form, sleeve)) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            settings.lastForm = LastForm(form.player, side, fps, rateHz)
        }
    }
    fun mark(made: Boolean?) {
        if (made == null) vm.undoMark() else vm.mark(made)
        marked++
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    fun stop() {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        vm.stop()
    }

    val body: @Composable ColumnScope.() -> Unit = {
        when (phase) {
            RecordPhase.SETUP -> {
                if (state.camera == CameraState.FAILED) {
                    Notice(state.cameraError ?: "The camera did not start.", Tone.BAD) {
                        QuietButton("Try again", { cameraTry++ }, Modifier.fillMaxWidth())
                    }
                }
                SleeveLine(sleeveState, onOpenSleeve)
                if (sleeveConnected) ClockTapPanel(clockTap, clockSkipped, onSkip = { clockSkipped = true }) { clockRetry++ }
                Panel {
                    PanelTitle("Player and shots")
                    Field(
                        playerText, { playerText = it.take(8) }, "Player code",
                        help = if (playerText.isNotEmpty() && player == null) "Use P and a number, like P01" else "Like P01. Never a name.",
                        error = playerText.isNotEmpty() && player == null,
                        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    )
                    Field(
                        plannedText, { plannedText = it.filter(Char::isDigit).take(3) }, "Planned shots (optional)",
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Panel {
                    PanelTitle("Camera")
                    Choice("Frames per second", FRAME_RATES, fps, { fps = it }, { "$it" })
                    Choice("Side of the player", listOf("left", "right"), side, { side = it }, { it.replaceFirstChar(Char::uppercase) })
                }
                if (more) {
                    Panel {
                        PanelTitle("More details")
                        Field(shotType, { shotType = it.take(40) }, "Shot type")
                        Field(
                            distanceText, { distanceText = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(5) },
                            "Camera distance in metres (optional)",
                            keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                        Choice("Sensor samples per second (not decided yet)", SAMPLE_RATES, rateHz, { rateHz = it }, { "$it" })
                        Choice("Vibrate when a shot differs (experiment)", listOf(false, true), vibrate, { vibrate = it }, { if (it) "On" else "Off" })
                        Field(notes, { notes = it.take(500) }, "Notes (optional)", singleLine = false)
                    }
                } else {
                    QuietButton("More details", { more = true }, Modifier.fillMaxWidth(), icon = Icons.Down)
                }
                SessionFolders.storageWarning(free, fps)?.let { Notice(it, Tone.WARN) }
            }
            RecordPhase.RECORDING, RecordPhase.SAVING ->
                RecordingPanel(sleeve, sleeveState, state.recordsSensor, vm.sensorSamples, elapsedMs, counts, if (landscape) 76.dp else 170.dp)
            RecordPhase.DONE -> state.summary?.let { DonePanel(it) }
        }
    }
    val action: @Composable ColumnScope.() -> Unit = {
        when (phase) {
            RecordPhase.SETUP -> {
                if (blocker != null) Body(blocker)
                MainButton("Start recording", ::start, icon = Icons.Record, enabled = blocker == null)
            }
            RecordPhase.RECORDING -> {
                MarkButtons(counts, ::mark)
                MainButton("Stop and save", ::stop, color = Court.colors.chalk, onColor = Court.colors.floor)
            }
            RecordPhase.SAVING -> MainButton("Saving", {}, enabled = false)
            RecordPhase.DONE -> {
                val summary = state.summary
                MainButton("Open the session", { summary?.let { onOpenSession(it.folder.name) } }, icon = Icons.Pulse)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton("Share", { summary?.let { shareFiles(context, it.files, "Share session") } }, Modifier.weight(1f), icon = Icons.Share)
                    QuietButton("Record again", { vm.again() }, Modifier.weight(1f))
                }
            }
        }
    }

    val scroll = rememberScrollState()
    RecordLayout(
        landscape = landscape,
        camera = if (showCamera) {
            { CameraBox(previewView, state, elapsedMs, fps, side, landscape, VideoRotation.onItsSide(rotation)) }
        } else {
            null
        },
    ) {
        val edge = if (landscape && showCamera) 0.dp else ScreenPadding
        val gap = if (landscape) 12.dp else 16.dp
        if (landscape && !showCamera) {
            // The summary on a phone on its side: what was saved on the left, what to do next on the right.
            Row(Modifier.fillMaxSize().padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(
                    Modifier.weight(1.5f).fillMaxHeight().fadeAtBottom(scroll).verticalScroll(scroll).padding(vertical = gap),
                    verticalArrangement = Arrangement.spacedBy(gap),
                    content = body,
                )
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(vertical = gap),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    content = action,
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().fadeAtBottom(scroll).verticalScroll(scroll).padding(horizontal = edge, vertical = gap),
                    verticalArrangement = Arrangement.spacedBy(gap),
                    content = body,
                )
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = action,
                )
            }
        }
    }

    if (askToStop) {
        AlertDialog(
            onDismissRequest = { askToStop = false },
            containerColor = Court.colors.panel,
            title = { Text("Stop the recording?") },
            text = { Text("What was recorded until now is saved.") },
            confirmButton = {
                TextButton(onClick = {
                    askToStop = false
                    stop()
                }) { Text("Stop and save") }
            },
            dismissButton = { TextButton(onClick = { askToStop = false }) { Text("Keep recording") } },
        )
    }
}

/**
 * The way the phone is held, as a Surface.ROTATION value, from the orientation sensor. Before the
 * sensor has spoken, and on a phone without one, it is the direction of the screen.
 */
@Composable
private fun rememberPhoneRotation(): Int {
    val context = LocalContext.current
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    var rotation by remember { mutableIntStateOf(view.display?.rotation ?: Surface.ROTATION_0) }
    var sensed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees != ORIENTATION_UNKNOWN) sensed = true
                val next = VideoRotation.of(degrees, rotation)
                if (next != rotation) rotation = next
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
    LaunchedEffect(configuration) {
        if (!sensed) rotation = view.display?.rotation ?: rotation
    }
    return rotation
}

/**
 * Puts the camera picture and the rest of the screen next to each other when the phone lies on its
 * side, and above each other when it stands.
 *
 * Both orders are one layout with the same two children, and only the sizes and places change. The
 * camera view therefore stays in the window when the phone is turned. Taking it out, as two separate
 * layouts would, closes the surface the camera draws on, in the middle of a recording.
 */
@Composable
private fun RecordLayout(landscape: Boolean, camera: (@Composable () -> Unit)?, panel: @Composable () -> Unit) {
    Layout(
        content = {
            if (camera != null) Box(Modifier.layoutId(CAMERA_SLOT)) { camera() }
            Box(Modifier.layoutId(PANEL_SLOT)) { panel() }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val pad = 12.dp.roundToPx()
        val cam = measurables.firstOrNull { it.layoutId == CAMERA_SLOT }
        val pan = measurables.first { it.layoutId == PANEL_SLOT }
        layout(w, h) {
            when {
                cam == null -> pan.measure(Constraints.fixed(w, h)).place(0, 0)
                landscape -> {
                    // On a tripod the phone lies on its side: the picture on the left, everything else on the right.
                    val gap = 16.dp.roundToPx()
                    val camW = ((w - 2 * pad - gap) * 0.57f).toInt().coerceAtLeast(0)
                    val panW = (w - 2 * pad - gap - camW).coerceAtLeast(0)
                    cam.measure(Constraints.fixed(camW, (h - 2 * pad).coerceAtLeast(0))).place(pad, pad)
                    pan.measure(Constraints.fixed(panW, h)).place(pad + camW + gap, 0)
                }
                else -> {
                    val top = 8.dp.roundToPx()
                    val camW = (w - 2 * pad).coerceAtLeast(0)
                    // Wide like the video, but never more than half of a short screen.
                    val camH = minOf(camW * 9 / 16, h / 2)
                    cam.measure(Constraints.fixed(camW, camH)).place(pad, top)
                    pan.measure(Constraints.fixed(w, (h - top - camH).coerceAtLeast(0))).place(0, top + camH)
                }
            }
        }
    }
}

private const val CAMERA_SLOT = "camera"
private const val PANEL_SLOT = "panel"

/** The camera picture, with what matters while filming drawn on top of it. */
@Composable
private fun CameraBox(
    view: PreviewView,
    state: RecordState,
    elapsedMs: Long,
    fps: Int,
    side: String,
    landscape: Boolean,
    phoneOnItsSide: Boolean,
) {
    val white = Color.White
    val shade = Color(0xCC081A22)
    val phase = state.phase
    val chip = Modifier.clip(RoundedCornerShape(10.dp)).background(shade).padding(horizontal = 12.dp, vertical = 6.dp)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(24.dp)).background(Color.Black)) {
            AndroidView(factory = { view }, modifier = Modifier.matchParentSize())
            when {
                state.camera == CameraState.FAILED && !state.running ->
                    Text("No picture", style = MaterialTheme.typography.titleSmall, color = white, modifier = Modifier.align(Alignment.Center))
                state.camera != CameraState.READY && !state.running ->
                    Text("Starting the camera", style = MaterialTheme.typography.titleSmall, color = white, modifier = Modifier.align(Alignment.Center))
            }
            if (phase == RecordPhase.SETUP && state.camera == CameraState.READY) {
                // The drawing of the player and the rim only fits when the picture fills the box.
                if (landscape) FramingGuide(side, Modifier.matchParentSize())
                Text(
                    when {
                        landscape -> "Fit the player and the rim"
                        phoneOnItsSide -> "Turn on auto-rotate to see the whole picture"
                        else -> "Turn the phone on its side for a wider picture"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = white,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).then(chip),
                )
            }
            if (phase == RecordPhase.RECORDING) {
                Row(
                    Modifier.padding(12.dp).clip(RoundedCornerShape(12.dp)).background(shade).padding(horizontal = 14.dp, vertical = 6.dp)
                        .semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val blink = !animationsOn() || elapsedMs % 1_200 < 800
                    Box(Modifier.size(12.dp).graphicsLayer { alpha = if (blink) 1f else 0.25f }.clip(CircleShape).background(Color(0xFFFF5A4D)))
                    Spacer(Modifier.width(10.dp))
                    Text(clock(elapsedMs), style = MaterialTheme.typography.headlineMedium.steady(), color = white)
                }
                if (elapsedMs < TAP_REMINDER_MS) {
                    Text(
                        "Tap the hand sensor on the ball, in front of the camera",
                        style = MaterialTheme.typography.titleSmall,
                        color = white,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).then(chip),
                    )
                }
            }
            if (state.camera == CameraState.READY || state.running) {
                Text(
                    "$fps fps",
                    style = MaterialTheme.typography.labelMedium,
                    color = white,
                    modifier = Modifier.align(if (phase == RecordPhase.SETUP) Alignment.TopCenter else Alignment.TopEnd).padding(12.dp)
                        .clip(RoundedCornerShape(10.dp)).background(shade).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Where to stand: a player on one side and the rim on the other, seen from the side. */
@Composable
private fun FramingGuide(side: String, modifier: Modifier) {
    Canvas(modifier) {
        val white = Color.White.copy(alpha = 0.75f)
        val w = 2.5.dp.toPx()
        // Corners of the safe area.
        val a = 18.dp.toPx()
        val l = 26.dp.toPx()
        for (sx in listOf(0, 1)) for (sy in listOf(0, 1)) {
            val p = Offset(if (sx == 0) a else size.width - a, if (sy == 0) a else size.height - a)
            drawLine(white, p, p + Offset(if (sx == 0) l else -l, 0f), w, StrokeCap.Round)
            drawLine(white, p, p + Offset(0f, if (sy == 0) l else -l), w, StrokeCap.Round)
        }
        // From the player's right side the shot goes to the right in the picture, from the left side to the left.
        val dir = if (side == "right") 1f else -1f
        fun p(x: Float, y: Float) = Offset(size.width / 2 + dir * (x - 0.5f) * size.width, y * size.height)
        val faint = white.copy(alpha = 0.5f)
        val floor = 0.74f
        drawLine(faint, p(0.12f, floor), p(0.9f, floor), w)
        drawCircle(faint, 0.035f * size.height, p(0.22f, 0.41f))
        drawLine(faint, p(0.22f, 0.5f), p(0.22f, 0.65f), w * 1.6f, StrokeCap.Round)
        drawLine(faint, p(0.22f, 0.65f), p(0.2f, floor), w * 1.6f, StrokeCap.Round)
        drawLine(faint, p(0.22f, 0.65f), p(0.24f, floor), w * 1.6f, StrokeCap.Round)
        drawLine(faint, p(0.22f, 0.53f), p(0.25f, 0.43f), w * 1.6f, StrokeCap.Round)
        drawLine(faint, p(0.25f, 0.43f), p(0.26f, 0.36f), w * 1.6f, StrokeCap.Round)
        drawLine(faint, p(0.8f, floor), p(0.8f, 0.22f), w)
        drawLine(faint, p(0.72f, 0.33f), p(0.78f, 0.33f), w * 1.6f, StrokeCap.Round)
        drawLine(faint, p(0.785f, 0.2f), p(0.785f, 0.36f), w * 1.6f, StrokeCap.Round)
    }
}

@Composable
private fun SleeveLine(state: SleeveState, onOpenSleeve: () -> Unit) {
    val connected = state.link == Link.CONNECTED
    val connecting = state.link == Link.CONNECTING
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            StatusLabel(
                when {
                    connected -> "Sleeve connected"
                    connecting && state.attempt > 0 -> "Connecting to the sleeve again"
                    connecting -> "Connecting to the sleeve"
                    else -> "Sleeve not connected"
                },
                linkTone(state),
            )
            Spacer(Modifier.size(2.dp))
            Body(
                when {
                    connected -> "Video and hand are recorded together."
                    connecting -> "If you start before it is connected, only the video is recorded."
                    else -> "Only the video will be recorded."
                },
            )
        }
        if (!connected) QuietButton(if (connecting) "Open" else "Connect", onOpenSleeve)
    }
}

@Composable
private fun RecordingPanel(
    sleeve: SleeveConnection,
    state: SleeveState,
    recordsSensor: Boolean,
    samples: Int,
    elapsedMs: Long,
    counts: LiveCounts,
    chartHeight: Dp,
) {
    if (!recordsSensor) {
        Notice("The sleeve is not connected. Only the video is recorded.", Tone.WARN)
        return
    }
    val live by sleeve.live.collectAsStateWithLifecycle()
    val silent = dataIsSilent(state, rememberPhoneNowMs(true))
    val trouble = state.link != Link.CONNECTED || silent
    when {
        state.link == Link.CONNECTING -> Notice("The sleeve disconnected. The app is connecting again, and the video goes on.", Tone.WARN)
        state.link != Link.CONNECTED -> Notice("The sleeve is disconnected. The video goes on without the hand data.", Tone.BAD)
        silent -> Notice("No data is arriving from the sleeve. The video goes on.", Tone.BAD)
    }
    counts.lastShot?.let(::differenceText)?.let { Notice(it, Tone.WARN) }
    // With a notice above it the chart gets shorter, so the counts stay on the screen.
    LivePanel(live, state.streaming && !silent, chartHeight = if (trouble && chartHeight > 104.dp) 104.dp else chartHeight)
    StatRow {
        Stat("Wrist snaps", count(live.snaps), Modifier.weight(1f))
        // Counted again with every tick of the clock on the screen.
        Stat("Samples", count(remember(elapsedMs) { samples }), Modifier.weight(1f))
        Stat("Lost", number(lostPercent(state)), Modifier.weight(1f), unit = "%")
    }
    if (counts.reference < MadeAverage.MIN_SHOTS) {
        Body("Mark ${MadeAverage.MIN_SHOTS} made shots and the app compares the next ones with them. So far ${counts.reference}.")
    }
}

/** For the person beside the phone, after every shot. The marks are saved with the session. */
@Composable
private fun MarkButtons(counts: LiveCounts, onMark: (Boolean?) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietButton("Made ${counts.made}", { onMark(true) }, Modifier.weight(1.2f), color = Court.colors.good)
        QuietButton("Missed ${counts.missed}", { onMark(false) }, Modifier.weight(1.4f), color = Court.colors.bad)
        QuietButton("Undo", { onMark(null) }, Modifier.weight(1f), enabled = counts.made + counts.missed > 0)
    }
}

@Composable
private fun DonePanel(s: SessionSummary) {
    val folder = remember(s) { SessionFolder(s.folder, s.files, s.files.sumOf { it.length() }) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Check, null, tint = Court.colors.good, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Session saved", style = MaterialTheme.typography.headlineSmall, color = Court.colors.chalk)
            Body("${sessionTitle(folder.name)}, ${SessionFolders.formatBytes(folder.bytes)}")
        }
    }
    for (w in s.warnings) Notice(w, Tone.WARN)
    Panel {
        StatRow {
            Stat("Video frames", count(s.video?.videoFrames ?: 0), Modifier.weight(1f))
            Stat("Real frame rate", s.video?.measuredFps?.let { number(it) } ?: "-", Modifier.weight(1f), unit = "fps")
        }
        StatRow {
            Stat("Sensor samples", count(s.sensorSamples), Modifier.weight(1f))
            Stat("Clock checks", count(s.clockPings), Modifier.weight(1f))
        }
        s.video?.longGaps?.takeIf { it > 0 }?.let { Notice("${plural(it, "frame")} dropped or late.", Tone.WARN) }
    }
    FilesPanel(folder)
}

/** The files a full session should have, and which ones are here. */
@Composable
fun FilesPanel(folder: SessionFolder) {
    Panel {
        PanelTitle("Files")
        for ((ending, name) in listOf(
            "_video.mp4" to "Video",
            "_frametimes.csv" to "Time of every frame",
            "_hand.csv" to "Hand sensor",
            "_meta.json" to "Session details",
        )) {
            val f = folder.files.firstOrNull { it.name.endsWith(ending) }
            CheckLine(f != null, name, f?.let { SessionFolders.formatBytes(it.length()) } ?: "missing")
        }
        for ((ending, name) in listOf(
            "_marks.csv" to "Made and missed marks",
            "_feedback.csv" to "Shots the sleeve found",
            "_shots.csv" to "Shot results",
            "_frames.csv" to "Ball positions",
        )) {
            folder.files.firstOrNull { it.name.endsWith(ending) }?.let {
                CheckLine(true, name, SessionFolders.formatBytes(it.length()))
            }
        }
    }
}
