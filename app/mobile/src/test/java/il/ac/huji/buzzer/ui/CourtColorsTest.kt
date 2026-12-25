package il.ac.huji.buzzer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import il.ac.huji.buzzer.ui.theme.CourtColors
import il.ac.huji.buzzer.ui.theme.DayCourt
import il.ac.huji.buzzer.ui.theme.NightCourt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Keeps the colours readable. The numbers are contrast ratios as WCAG 2 defines them:
 * 4.5 is the least for normal text, 3 for the outline of a control, 7 is the stricter level.
 */
class CourtColorsTest {
    private fun ratio(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return (maxOf(la, lb) / minOf(la, lb)).toDouble()
    }

    private fun check(name: String, a: Color, b: Color, least: Double) {
        val r = ratio(a, b)
        assertTrue("$name is %.2f, should be at least $least".format(r), r >= least)
    }

    private fun everyTheme(c: CourtColors, name: String) {
        for ((ground, g) in listOf("floor" to c.floor, "panel" to c.panel, "raised" to c.raised)) {
            check("$name text on $ground", c.chalk, g, 7.0)
            check("$name quiet text on $ground", c.muted, g, 4.5)
            check("$name outline on $ground", c.line, g, 3.0)
            check("$name red on $ground", c.bad, g, 4.5)
        }
        for ((ground, g) in listOf("floor" to c.floor, "panel" to c.panel)) {
            check("$name orange on $ground", c.ball, g, 4.5)
            check("$name green on $ground", c.good, g, 4.5)
            check("$name yellow on $ground", c.warn, g, 4.5)
        }
        check("$name text on the main button", c.onBall, c.ball, 4.5)
        check("$name text on a chosen option", c.floor, c.chalk, 7.0)
    }

    @Test
    fun darkColoursAreReadable() = everyTheme(NightCourt, "dark")

    @Test
    fun lightColoursAreReadable() = everyTheme(DayCourt, "light")

    @Test
    fun lightColoursAreStrongerForTheSun() {
        // Glare lowers contrast, so the light colours aim one level higher where it is possible.
        for ((ground, g) in listOf("floor" to DayCourt.floor, "panel" to DayCourt.panel, "raised" to DayCourt.raised)) {
            check("light quiet text on $ground", DayCourt.muted, g, 7.0)
        }
        check("light green on panel", DayCourt.good, DayCourt.panel, 7.0)
        check("light red on panel", DayCourt.bad, DayCourt.panel, 7.0)
        check("light yellow on panel", DayCourt.warn, DayCourt.panel, 7.0)
        check("light orange on panel", DayCourt.ball, DayCourt.panel, 6.0)
    }
}
