package il.ac.huji.buzzer

import android.Manifest
import android.app.Application
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import il.ac.huji.buzzer.record.SessionController
import il.ac.huji.buzzer.ui.AppSettings
import il.ac.huji.buzzer.ui.ThemeChoice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

// Starts MainActivity with Robolectric on the laptop and checks the screens.
// This does not replace opening the app on a real phone.
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [NoCamera::class], instrumentedPackages = ["il.ac.huji.buzzer.camera"])
class MainActivityTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun aCameraThatStartsAtOnce() = NoCamera.reset()

    private fun tab(name: String) =
        composeRule.onNode(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun back() =
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    /** The sample is read on another thread, so its screens need a moment. */
    private fun waitFor(text: String) = composeRule.waitUntil(10_000) {
        composeRule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun homeScreenShowsAppName() {
        composeRule.onNodeWithText("Buzzer").assertExists()
        composeRule.onNodeWithText("See a sample analysis").performScrollTo()
        composeRule.onNodeWithText("Sample data").assertExists()
    }

    @Test
    fun sleeveScreenAsksForBluetoothPermission() {
        tab("Sleeve").performClick()
        composeRule.onNodeWithText("Needs permission").assertExists()
        composeRule.onNode(hasText("Allow Bluetooth") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertExists()
    }

    @Test
    fun videoTestScreenAsksForCameraPermission() {
        tab("Tools").performClick()
        composeRule.onNodeWithText("Video test").performClick()
        composeRule.onNodeWithText("Allow camera").assertExists()
    }

    @Test
    fun recordScreenAsksForCameraPermission() {
        composeRule.onNodeWithText("Record a session").performScrollTo().performClick()
        composeRule.onNodeWithText("Allow camera").assertExists()
        tab("Record").assertIsSelected()
    }

    @Test
    fun sessionsScreenOpensWithNoRecordings() {
        tab("Sessions").performClick()
        composeRule.onNodeWithText("No recordings yet").assertExists()
        composeRule.onNodeWithText("Sample session").performScrollTo()
        composeRule.onNodeWithText("Sample data").assertExists()
    }

    @Test
    fun fakeSleeveScreenAsksForBluetoothPermission() {
        tab("Tools").performClick()
        composeRule.onNodeWithText("Fake sleeve").performScrollTo().performClick()
        composeRule.onNodeWithText("Allow Bluetooth").assertExists()
        composeRule.onNodeWithText("Sample data").assertExists()
    }

    @Test
    fun opensCameraInfoAndGoesBack() {
        tab("Tools").performClick()
        composeRule.onNodeWithText("Camera info").performScrollTo().performClick()
        composeRule.onNodeWithText("Copy the camera table").assertExists()
        back()
        composeRule.onNodeWithText("Video test").assertExists()
        back()
        composeRule.onNodeWithText("Buzzer").assertExists()
    }

    @Test
    fun recordingNeedsAPlayerCode() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        tab("Record").performClick()
        composeRule.onNodeWithText("Start recording").assertIsNotEnabled()
        composeRule.onNodeWithText("Add a player code to start.").assertExists()
        val code = composeRule.onNode(hasSetTextAction() and hasText("Player code", substring = true))
        code.performTextInput("Eitan")
        composeRule.onNodeWithText("Start recording").assertIsNotEnabled()
        composeRule.onNodeWithText("Use P and a number, like P01").assertExists()
    }

    @Test
    fun theFormIsKeptWhileConnectingTheSleeve() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        tab("Record").performClick()
        composeRule.onNode(hasSetTextAction() and hasText("Player code", substring = true)).performTextInput("7")
        composeRule.onNodeWithText("Start recording").assertIsEnabled()
        tab("Sleeve").performClick()
        tab("Record").performClick()
        composeRule.onNodeWithText("Start recording").assertIsEnabled()
    }

    @Test
    fun theSampleIsAlwaysMarkedAsMadeUp() {
        composeRule.onNodeWithText("See a sample analysis").performScrollTo().performClick()
        waitFor("2 of 3")
        composeRule.onNodeWithText("Sample data").assertExists()
        composeRule.onNodeWithText("These three shots are made up, to show what the analysis looks like. They are not a real result.").assertExists()
        composeRule.onNodeWithContentDescription("Open shot 2").performScrollTo().performClick()
        waitFor("The ball")
        composeRule.onNodeWithText("Sample data").assertExists()
        composeRule.onNodeWithText("This shot is made up, not a real measurement.").assertExists()
        composeRule.onNodeWithText("Only 2 other made shots in this session. Record at least 5 before you change anything.").assertExists()
        composeRule.onNodeWithText("7 cm higher").assertExists()
    }

    @Test
    fun aRecordingCanBeOpenedAndDeleted() {
        val name = "20261201_P01_S01"
        val dir = File(SessionController.sessionsDir(app), name).also { it.mkdirs() }
        File(dir, "${name}_hand.csv").writeText("t_ms,ax,ay,az,gx,gy,gz\n0,0,0,9.8,0,0,1\n10,0,0,9.8,0,0,500\n20,0,0,9.8,0,0,2\n")
        tab("Sessions").performClick()
        composeRule.onNodeWithText("No video").assertExists()
        composeRule.onNodeWithText("P01, session 1").performClick()
        waitFor("Your hand")
        composeRule.onNodeWithText("Sample data").assertDoesNotExist()
        composeRule.onNodeWithText("Delete").performScrollTo().performClick()
        composeRule.onNodeWithText("Delete P01, session 1?").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        assertTrue(dir.exists())
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onAllNodes(hasText("Delete"))[1].performClick()
        composeRule.waitForIdle()
        assertFalse(dir.exists())
        composeRule.onNodeWithText("No recordings yet").assertExists()
    }

    @Test
    fun staysOnTheSameScreenAfterARestart() {
        tab("Tools").performClick()
        composeRule.onNodeWithText("Camera info").performScrollTo().performClick()
        composeRule.activityRule.scenario.recreate()
        composeRule.onNodeWithText("Copy the camera table").assertExists()
    }

    @Test
    fun theLightColoursCanBeChosenAndAreRemembered() {
        tab("Tools").performClick()
        composeRule.onNodeWithText("Auto").assertIsSelected()
        composeRule.onNodeWithText("Light").performClick()
        composeRule.onNodeWithText("Light").assertIsSelected()
        assertEquals(ThemeChoice.LIGHT, AppSettings(app).theme.value)
        composeRule.activityRule.scenario.recreate()
        composeRule.onNodeWithText("Light").assertIsSelected()
    }

    @Test
    fun theBarShowsWhereYouAre() {
        tab("Home").assertIsSelected()
        tab("Sessions").performClick()
        tab("Sessions").assertIsSelected()
        composeRule.onNodeWithText("Sample session").performScrollTo().performClick()
        waitFor("2 of 3")
        // A screen that was opened from Sessions still belongs to Sessions.
        tab("Sessions").assertIsSelected()
        back()
        back()
        tab("Home").assertIsSelected()
    }

    @Test
    fun aSessionThatIsGoneSaysSoAndLeadsBack() {
        val name = "20261201_P01_S01"
        val dir = File(SessionController.sessionsDir(app), name).also { it.mkdirs() }
        File(dir, "${name}_meta.json").writeText("{}")
        tab("Sessions").performClick()
        composeRule.onNodeWithText("P01, session 1").performClick()
        composeRule.waitForIdle()
        dir.deleteRecursively()
        // Android builds the screen again, for example after the app was in the background for long.
        composeRule.activityRule.scenario.recreate()
        composeRule.onNodeWithText("This session is not on the phone").assertExists()
        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithText("No recordings yet").assertExists()
    }

    @Test
    fun aShotOfARecordingOffersItsVideo() {
        val name = "20261201_P01_S01"
        val dir = File(SessionController.sessionsDir(app), name).also { it.mkdirs() }
        File(dir, "${name}_video.mp4").writeBytes(ByteArray(16))
        File(dir, "${name}_frametimes.csv").writeText("frame,t_ms,sensor_ts_ns,matched\n0,1000.000,1,1\n1,9000.000,2,1\n")
        File(dir, "${name}_shots.csv").writeText(
            "shot,release_t_ms,release_height_m,apex_height_m,release_angle_deg,made,gyro_peak_dps\n" +
                "1,5000,2.1,3.9,52,1,900\n2,99000,2.1,3.9,52,0,900\n",
        )
        tab("Sessions").performClick()
        composeRule.onNodeWithText("P01, session 1").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasContentDescription("Open shot 1")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Open shot 1").performScrollTo().performClick()
        waitFor("The video of this shot")
        composeRule.onNodeWithText("Slow motion").assertExists()
        back()
        // Shot 2 was released after the video ended, so the screen has nothing to play.
        composeRule.onNodeWithContentDescription("Open shot 2").performScrollTo().performClick()
        waitFor("Against your other made shots")
        composeRule.onNodeWithText("The video of this shot").assertDoesNotExist()
    }
}
