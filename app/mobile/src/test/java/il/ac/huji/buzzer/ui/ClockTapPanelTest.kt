package il.ac.huji.buzzer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import il.ac.huji.buzzer.sync.ClockFitReport
import il.ac.huji.buzzer.ui.theme.BuzzerTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The check may never stop a filming day, because its limits are estimates. */
@RunWith(RobolectricTestRunner::class)
class ClockTapPanelTest {
    @get:Rule
    val rule = createComposeRule()

    private val skip = "Start without the check"
    private fun report(passed: Boolean, pings: Int = 6) =
        ClockFitReport(passed, pings, 3.0, 5.0, 1.0, if (passed) 40.0 else 120.0, if (passed) emptyList() else listOf("The ping round trip is too long (120 ms)."))

    @Test
    fun itCanBeSkippedOnceItFailedOrTakesTooLong() {
        assertFalse(ClockTapState().canSkip)
        assertFalse(ClockTapState(report(false, pings = 2)).canSkip)
        assertTrue(ClockTapState(report(false)).canSkip)
        assertTrue(ClockTapState(report(true), taps = 0, timedOut = true).canSkip)
        assertTrue(ClockTapState(null, timedOut = true).canSkip)
        assertFalse(ClockTapState(report(true), taps = 3, passed = true).canSkip)
    }

    @Test
    fun theButtonSaysThatTheCheckWasSkipped() {
        var skipped by mutableStateOf(false)
        rule.setContent { BuzzerTheme { ClockTapPanel(ClockTapState(report(false)), skipped, onSkip = { skipped = true }, onRetry = {}) } }
        rule.onNodeWithText(skip).performClick()
        assertTrue(skipped)
        rule.onAllNodesWithText(skip).assertCountEquals(0)
        rule.onNodeWithText("The clock check is skipped.", substring = true).assertExists()
    }

    @Test
    fun missingTapsCanBeSkippedToo() {
        rule.setContent { BuzzerTheme { ClockTapPanel(ClockTapState(report(true), taps = 1, timedOut = true), onRetry = {}) } }
        rule.onNodeWithText("Taps so far: 1.", substring = true).assertExists()
        rule.onNodeWithText(skip).assertExists()
    }
}
