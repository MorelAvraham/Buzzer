package il.ac.huji.buzzer.ui

import android.media.MediaPlayer
import android.media.PlaybackParams
import android.widget.VideoView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import il.ac.huji.buzzer.analysis.MadeAverage
import il.ac.huji.buzzer.analysis.ShotClip
import il.ac.huji.buzzer.ui.theme.Court
import il.ac.huji.buzzer.ui.theme.steady
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs

/** One shot: the flight of the ball, the snap of the wrist, and what was different from the made shots. */
@Composable
fun ShotScreen(session: String, number: Int, onBack: () -> Unit) {
    val (folder, d) = loadSession(session)
    val shot = d?.shots?.firstOrNull { it.shot == number }
    val shotCount = plural(d?.shots?.size ?: 0, "shot")
    ScreenFrame(
        title = "Shot $number",
        onBack = onBack,
        actions = { if (shot != null) StatusLabel(madeText(shot.made), madeTone(shot.made), Modifier.padding(end = 12.dp)) },
    ) {
        if (d == null || shot == null) {
            if (d == null) {
                Loading()
            } else {
                EmptyState(
                    "This shot is not in the results",
                    "The results of this session have $shotCount, and this is number $number.",
                ) {
                    QuietButton("Back", onBack, Modifier.fillMaxWidth(), icon = Icons.Back)
                }
            }
            return@ScreenFrame
        }
        if (SampleData.isSampleSession(session)) SampleBanner(SampleData.SHOT_BANNER)

        val path = remember(d, shot) { d.path(shot) }
        if (path != null) {
            Panel {
                PanelTitle("The ball")
                ArcChart(path, shot.made, releaseHeightM = shot.releaseHeightM)
            }
        } else {
            EmptyState("No ball path for this shot", "Ball positions come from the laptop analysis. Add frames.csv on the session screen.")
        }

        val video = folder?.files?.firstOrNull { it.name.endsWith("_video.mp4") }
        val clip = remember(d, shot) { d.clip(shot) }
        if (video != null && clip != null) ShotReplay(video, clip)

        val made = remember(d, shot) { MadeAverage.of(d.shots, except = shot) }
        Panel {
            PanelTitle("Against your other made shots")
            if (made == null) {
                Body("There is no other made shot in this session to compare with.")
            } else if (!made.enough) {
                Body("Only ${plural(made.shots, "other made shot")} in this session. Record at least ${MadeAverage.MIN_SHOTS} before you change anything.")
            }
            Compare("Release height", shot.releaseHeightM, made?.releaseHeightM, 2, "m", "higher", "lower", smallest = 0.01) {
                "${number(it * 100, 0)} cm"
            }
            Rule()
            Compare("Release angle", shot.releaseAngleDeg, made?.releaseAngleDeg, 1, "°", "steeper", "flatter", smallest = 0.1)
            Rule()
            Compare("Wrist snap", shot.snapDps, made?.snapDps, 0, "°/s", "faster", "slower", smallest = 1.0)
        }

        val hand = d.hand
        if (hand != null) {
            val from = shot.releaseMs - 500
            val near = remember(d, shot) { hand.window(from, from + 1_000) }
            if (near.size > 1) {
                Panel {
                    PanelTitle("The wrist at the release")
                    SpeedChart(
                        bins = remember(near) { near.buckets(minOf(160, near.size), from, from + 1_000).toList() },
                        fromSecond = -0.5,
                        seconds = 1.0,
                        marks = listOf(Mark(0.0, "release", strong = true)),
                        top = niceTop(hand.peak),
                        description = "Turning speed of the hand half a second before and after the release",
                    )
                }
            }
        }
    }
}

/**
 * The video of one shot, from a little before the release until the ball is at the rim. It plays once when the
 * screen opens. Slow motion is a quarter of the speed, without sound.
 */
@Composable
private fun ShotReplay(video: File, clip: ShotClip) {
    var failed by remember(video) { mutableStateOf(false) }
    var player by remember(video) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(video) { mutableStateOf(false) }

    fun play(speed: Float) {
        val p = player ?: return
        // A player that Android has taken away throws. Then the panel says so, and the rest of the screen stays.
        runCatching {
            p.setOnSeekCompleteListener {
                runCatching {
                    it.playbackParams = PlaybackParams().setSpeed(speed)
                    it.start()
                    playing = true
                }.onFailure { failed = true }
            }
            p.seekTo(clip.fromMs, MediaPlayer.SEEK_CLOSEST)
        }.onFailure { failed = true }
    }

    // Stops at the end of the shot. The next shot of the session is not part of this screen.
    LaunchedEffect(player, playing) {
        val p = player ?: return@LaunchedEffect
        while (playing) {
            delay(40)
            val ended = runCatching { !p.isPlaying || p.currentPosition >= clip.toMs }.getOrDefault(true)
            if (ended) {
                runCatching { if (p.isPlaying) p.pause() }
                playing = false
            }
        }
    }

    Panel {
        PanelTitle("The video of this shot")
        if (failed) {
            Body("This phone could not play the video file. Share the session and watch it on a computer.")
            return@Panel
        }
        AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    setOnPreparedListener { p ->
                        p.setVolume(0f, 0f)
                        player = p
                        play(1f)
                    }
                    setOnErrorListener { _, _, _ ->
                        failed = true
                        true
                    }
                    setVideoPath(video.path)
                }
            },
            onRelease = {
                player = null
                it.stopPlayback()
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .semantics { contentDescription = "Video of the shot" },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietButton("Play again", { play(1f) }, Modifier.weight(1f))
            QuietButton("Slow motion", { play(SLOW_MOTION) }, Modifier.weight(1f))
        }
    }
}

private const val SLOW_MOTION = 0.25f

private fun withUnit(v: Double, digits: Int, unit: String) =
    if (unit == "°") "${number(v, digits)}°" else "${number(v, digits)} $unit"

/** One measure of this shot, and how far it is from the made shots, in words. */
@Composable
private fun Compare(
    name: String,
    value: Double?,
    reference: Double?,
    digits: Int,
    unit: String,
    more: String,
    less: String,
    smallest: Double,
    difference: (Double) -> String = { withUnit(it, digits, unit) },
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Stat(name, value?.let { number(it, digits) } ?: "-", Modifier.weight(1f), unit = unit)
        if (value != null && reference != null) {
            val diff = value - reference
            Column(horizontalAlignment = Alignment.End) {
                val same = abs(diff) < smallest / 2
                Text(
                    if (same) "the same" else "${difference(abs(diff))} ${if (diff > 0) more else less}",
                    style = MaterialTheme.typography.titleMedium.steady(),
                    color = Court.colors.chalk,
                )
                Text(
                    "${if (same) "as" else "than"} ${withUnit(reference, digits, unit)}",
                    style = MaterialTheme.typography.bodySmall.steady(),
                    color = Court.colors.muted,
                )
            }
        }
    }
}
