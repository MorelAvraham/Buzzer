package il.ac.huji.buzzer.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/**
 * The colours of a court: the painted floor, the chalk lines and the ball.
 * [ball] is kept for the main action and for the hand's movement in graphs, so it always means the same thing.
 */
@Immutable
data class CourtColors(
    val floor: Color,
    val panel: Color,
    val raised: Color,
    val edge: Color,
    /** The outline of buttons and fields. Unlike [edge] it must be easy to see, also in the sun. */
    val line: Color,
    val chalk: Color,
    val muted: Color,
    val ball: Color,
    val onBall: Color,
    val good: Color,
    val bad: Color,
    val warn: Color,
)

/** Indoors and in the evening. */
val NightCourt = CourtColors(
    floor = Color(0xFF0B2530),
    panel = Color(0xFF133643),
    raised = Color(0xFF1D4958),
    edge = Color(0xFF2C5D6E),
    line = Color(0xFF7BA3B1),
    chalk = Color(0xFFF1F6F4),
    muted = Color(0xFFB4CBD3),
    ball = Color(0xFFFF8038),
    onBall = Color(0xFF2B1204),
    good = Color(0xFF5BD6A2),
    bad = Color(0xFFFFA39B),
    warn = Color(0xFFFFC857),
)

/**
 * Outdoors: dark text on a light floor is easier to read in the sun. The text colours here are darker
 * than a normal light theme needs, because glare takes away contrast. CourtColorsTest keeps the numbers.
 */
val DayCourt = CourtColors(
    floor = Color(0xFFE9F0F2),
    panel = Color(0xFFFFFFFF),
    raised = Color(0xFFE1ECEF),
    edge = Color(0xFFA9BFC7),
    line = Color(0xFF5B7782),
    chalk = Color(0xFF0B2530),
    muted = Color(0xFF334953),
    ball = Color(0xFFA93B00),
    onBall = Color(0xFFFFFFFF),
    good = Color(0xFF07603F),
    bad = Color(0xFF9E1F19),
    warn = Color(0xFF704800),
)

private val LocalCourt = staticCompositionLocalOf { NightCourt }

object Court {
    val colors: CourtColors @Composable get() = LocalCourt.current
}

/** Follows the light or dark setting of the phone, unless the person chose one in Tools. */
@Composable
fun BuzzerTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = if (dark) NightCourt else DayCourt
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.ball,
        onPrimary = c.onBall,
        secondary = c.chalk,
        onSecondary = c.floor,
        background = c.floor,
        onBackground = c.chalk,
        surface = c.floor,
        onSurface = c.chalk,
        surfaceVariant = c.panel,
        onSurfaceVariant = c.muted,
        surfaceContainer = c.panel,
        surfaceContainerHigh = c.panel,
        surfaceContainerHighest = c.raised,
        outline = c.line,
        outlineVariant = c.edge,
        error = c.bad,
    )
    val activity = LocalActivity.current as? ComponentActivity
    LaunchedEffect(activity, dark) {
        val clear = Color.Transparent.toArgb()
        val bars = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
        activity?.enableEdgeToEdge(bars, bars)
    }
    // The app is in English only. On a phone in Hebrew or Arabic, Android would mirror every screen and
    // turn "30.0 fps" around, so the direction is fixed.
    CompositionLocalProvider(LocalCourt provides c, LocalLayoutDirection provides LayoutDirection.Ltr) {
        MaterialTheme(colorScheme = scheme, typography = BuzzerType, content = content)
    }
}
