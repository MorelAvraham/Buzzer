package il.ac.huji.buzzer

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The first run on a phone was on one set to Hebrew, and every screen came out mirrored: Home was on the
 * right and the frame rates went 120, 60, 30.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "iw-ldrtl", shadows = [NoCamera::class], instrumentedPackages = ["il.ac.huji.buzzer.camera"])
class HebrewPhoneTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun aCameraThatStartsAtOnce() = NoCamera.reset()

    private fun left(text: String) = composeRule.onNodeWithText(text).getBoundsInRoot().left

    @Test
    fun theEnglishScreensAreNotMirrored() {
        // The phone really is in a language that is written from right to left.
        assertEquals("iw", composeRule.activity.resources.configuration.locales[0].language.replace("he", "iw"))
        val tab = { name: String ->
            composeRule.onNode(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        }
        assertTrue(tab("Home").getBoundsInRoot().left < tab("Tools").getBoundsInRoot().left)
        tab("Tools").performClick()
        assertTrue(left("Auto") < left("Light"))
    }
}
