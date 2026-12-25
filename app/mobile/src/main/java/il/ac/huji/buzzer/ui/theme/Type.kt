package il.ac.huji.buzzer.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import il.ac.huji.buzzer.R

/** Barlow: a road sign and scoreboard kind of typeface. SIL Open Font License, see app/licenses. */
private val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

/** The narrow cut, for titles and for numbers that must be read from a few metres away. */
private val BarlowCondensed = FontFamily(
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
)

private fun title(size: Int, line: Int, weight: FontWeight = FontWeight.SemiBold) =
    TextStyle(
        fontFamily = BarlowCondensed, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp,
        // Large text without the empty space above it, so panels keep even margins.
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
    )

private fun text(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Barlow, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

val BuzzerType = Typography(
    displayLarge = title(76, 76, FontWeight.Bold),
    displayMedium = title(52, 54, FontWeight.Bold),
    displaySmall = title(40, 42, FontWeight.Bold),
    headlineLarge = title(36, 40),
    headlineMedium = title(30, 34),
    headlineSmall = title(24, 28),
    titleLarge = text(19, 25, FontWeight.SemiBold),
    titleMedium = text(17, 23, FontWeight.SemiBold),
    titleSmall = text(15, 20, FontWeight.SemiBold),
    bodyLarge = text(17, 25),
    bodyMedium = text(15, 22),
    bodySmall = text(13, 18),
    labelLarge = text(17, 22, FontWeight.SemiBold),
    labelMedium = text(14, 18, FontWeight.Medium),
    labelSmall = text(12, 16, FontWeight.Medium),
)

/** Every digit has the same width, so changing numbers do not jump around. */
fun TextStyle.steady(): TextStyle = copy(fontFeatureSettings = "tnum")
