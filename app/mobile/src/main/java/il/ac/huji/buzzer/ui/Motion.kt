package il.ac.huji.buzzer.ui

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** False if the person turned animations off in the phone settings. */
@Composable
fun animationsOn(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}

/** Two rings that grow while the phone looks for the sleeve. Values go from 0 to 1. Still without animations. */
@Composable
fun scanRings(on: Boolean): List<Float> {
    if (!on) return emptyList()
    if (!animationsOn()) return listOf(0.35f, 0.75f)
    val t = rememberInfiniteTransition(label = "scan")
    val a by t.animateFloat(0.25f, 1.25f, infiniteRepeatable(tween(1_600, easing = LinearEasing), RepeatMode.Restart), "ring")
    return listOf(a % 1f, (a + 0.5f) % 1f)
}
