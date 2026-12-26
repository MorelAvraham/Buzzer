package il.ac.huji.buzzer

import android.Manifest
import android.app.Application
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import androidx.camera.view.PreviewView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import il.ac.huji.buzzer.record.SessionController
import il.ac.huji.buzzer.ui.CameraState
import il.ac.huji.buzzer.ui.RecordPhase
import il.ac.huji.buzzer.ui.RecordViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The way through one recording on the Record screen. The camera itself is not tested here. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [NoCamera::class], instrumentedPackages = ["il.ac.huji.buzzer.camera"], qualifiers = "w400dp-h800dp-port")
class RecordFlowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val aTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private fun tabs() = composeRule.onAllNodes(aTab).fetchSemanticsNodes().size
    private fun vm() = ViewModelProvider(composeRule.activity)[RecordViewModel::class.java]
    private fun sessions() = SessionController.sessionsDir(app).listFiles()!!.count { it.name.contains("_P01_S") }

    private fun cameraView(): PreviewView? {
        fun find(v: View): PreviewView? =
            v as? PreviewView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        return find(composeRule.activity.window.decorView)
    }

    private fun turn(to: String) {
        RuntimeEnvironment.setQualifiers(to)
        composeRule.activityRule.scenario.onActivity { it.onConfigurationChanged(it.resources.configuration) }
        composeRule.mainClock.advanceTimeBy(1_000)
    }

    @Before
    fun openTheRecordScreen() {
        NoCamera.reset()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        composeRule.onNode(hasText("Record") and aTab).performClick()
        composeRule.onNode(hasSetTextAction() and hasText("Player code", substring = true)).performTextInput("p1")
        assertEquals(5, tabs())
    }

    /** The clock on the screen never stops, so from here the test moves the time by itself. */
    private fun startRecording() {
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithText("Start recording").performClick()
        composeRule.mainClock.advanceTimeBy(500)
    }

    private fun stopRecording() {
        composeRule.onNodeWithText("Stop and save").performClick()
        composeRule.mainClock.advanceTimeBy(500)
    }

    @Test
    fun theBarIsHiddenUntilTheSessionIsSaved() {
        startRecording()
        assertEquals(0, tabs())
        composeRule.mainClock.advanceTimeBy(3_000)
        composeRule.onNodeWithText("0:03").assertExists()
        stopRecording()
        composeRule.onNodeWithText("Session saved").assertExists()
        composeRule.onNodeWithText(NoCamera.NO_VIDEO).assertExists()
        assertEquals(5, tabs())
        assertEquals(1, sessions())
    }

    @Test
    fun shotsCanBeMarkedDuringTheRecording() {
        startRecording()
        composeRule.onNodeWithText("Undo").assertIsNotEnabled()
        composeRule.onNodeWithText("Made 0").performClick()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithText("Made 1").performClick()
        composeRule.onNodeWithText("Missed 0").performClick()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithText("Missed 1").assertExists()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithText("Missed 0").assertExists()
        stopRecording()
        val file = SessionController.sessionsDir(app).walk().single { it.name.endsWith("_marks.csv") }
        assertEquals(3, file.readLines().size)
    }

    @Test
    fun goingBackAsksFirst() {
        startRecording()
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithText("Stop the recording?").assertExists()
        composeRule.onNodeWithText("Keep recording").performClick()
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithText("Stop and save").assertExists()
        assertEquals(0, tabs())
    }

    @Test
    fun turningThePhoneDoesNotTouchTheCameraDuringARecording() {
        startRecording()
        val view = cameraView()!!
        var detached = 0
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                detached++
            }
        })
        val before = NoCamera.rotations.size
        turn("+land")
        assertEquals(Configuration.ORIENTATION_LANDSCAPE, composeRule.activity.resources.configuration.orientation)
        turn("+port")
        turn("+land")
        composeRule.onNodeWithText("Stop and save").assertExists()
        // Taking the view out of the window would close the surface the camera draws on.
        assertEquals("the camera view was taken out of the window", 0, detached)
        assertSame(view, cameraView())
        assertTrue(view.isAttachedToWindow)
        // NoCamera fails the test by itself if the camera is set up again or given back during the recording.
        assertEquals(1, NoCamera.binds)
        assertEquals(before, NoCamera.rotations.size)
        stopRecording()
        composeRule.onNodeWithText("Session saved").assertExists()
    }

    @Test
    fun turningThePhoneWhileSettingUpKeepsTheCameraAndTheForm() {
        turn("+land")
        assertEquals(1, NoCamera.binds)
        composeRule.onNodeWithText("Start recording").assertIsEnabled()
        composeRule.onNodeWithText("Fit the player and the rim").assertExists()
        turn("+port")
        composeRule.onNodeWithText("Turn the phone on its side for a wider picture").assertExists()
    }

    @Test
    fun recordAgainStartsTheCameraFresh() {
        startRecording()
        stopRecording()
        // The summary does not keep the camera on.
        assertEquals(CameraState.OFF, vm().state.value.camera)
        assertEquals(null, cameraView())
        assertTrue(NoCamera.unbinds >= 1)
        composeRule.onNodeWithText("Record again").performClick()
        composeRule.mainClock.advanceTimeBy(500)
        assertEquals(2, NoCamera.binds)
        assertEquals(CameraState.READY, vm().state.value.camera)
        assertTrue(cameraView()!!.isAttachedToWindow)
        // The form is still filled in, so the next session is one tap away.
        composeRule.onNodeWithText("Start recording").assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeBy(500)
        stopRecording()
        assertEquals(2, sessions())
    }

    @Test
    fun aCameraThatDoesNotStartCanBeTriedAgain() {
        NoCamera.failWith = "The camera is used by another app."
        composeRule.onNode(hasText("Sleeve") and aTab).performClick()
        composeRule.onNode(hasText("Record") and aTab).performClick()
        composeRule.onNodeWithText("The camera is used by another app.").assertExists()
        composeRule.onNodeWithText("Start recording").assertIsNotEnabled()
        composeRule.onNodeWithText("The camera did not start. Try again above.").assertExists()
        NoCamera.failWith = null
        composeRule.onNodeWithText("Try again").performClick()
        composeRule.onNodeWithText("Start recording").assertIsEnabled()
    }

    @Test
    fun startWaitsForTheCamera() {
        NoCamera.ready = false
        composeRule.onNode(hasText("Sleeve") and aTab).performClick()
        composeRule.onNode(hasText("Record") and aTab).performClick()
        composeRule.onNodeWithText("Start recording").assertIsNotEnabled()
        assertEquals(2, composeRule.onAllNodes(hasText("Starting the camera")).fetchSemanticsNodes().size)
        assertEquals(0, NoCamera.starts)
    }

    @Test
    fun leavingTheScreenGivesTheCameraBack() {
        val before = NoCamera.unbinds
        composeRule.onNode(hasText("Sessions") and aTab).performClick()
        composeRule.waitForIdle()
        assertEquals(before + 1, NoCamera.unbinds)
        assertEquals(CameraState.OFF, vm().state.value.camera)
    }

    @Test
    fun theRecordingIsSavedWhenTheAppGoesToTheBackground() {
        startRecording()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(RecordPhase.DONE, vm().state.value.phase)
        assertEquals(1, sessions())
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithText("Session saved").assertExists()
        composeRule.onNodeWithText(RecordViewModel.INTERRUPTED).assertExists()
        assertEquals(5, tabs())
    }

    @Test
    fun theSummaryIsStillThereWhenAndroidBuildsTheScreenAgain() {
        startRecording()
        // For example a change of language or font size, which the app does not handle by itself.
        composeRule.activityRule.scenario.recreate()
        composeRule.mainClock.advanceTimeBy(500)
        assertEquals(1, sessions())
        composeRule.onNodeWithText("Session saved").assertExists()
        composeRule.onNodeWithText(RecordViewModel.INTERRUPTED).assertExists()
        assertFalse(vm().state.value.running)
    }

    @Test
    fun aSecondStartDoesNothing() {
        startRecording()
        val form = il.ac.huji.buzzer.record.SessionForm(player = "P01")
        val sleeve = ViewModelProvider(composeRule.activity)[il.ac.huji.buzzer.ui.SleeveViewModel::class.java].connection
        assertFalse(vm().start(form, sleeve))
        assertEquals(1, NoCamera.starts)
        stopRecording()
        assertEquals(1, sessions())
    }

    @Test
    fun theFormStartsWithTheChoicesOfTheLastSession() {
        startRecording()
        stopRecording()
        assertEquals("P01", il.ac.huji.buzzer.ui.AppSettings(app).lastForm.player)
    }

    @Test
    fun theSummaryOnItsSideKeepsWhatWasSavedAndWhatToDoNext() {
        startRecording()
        stopRecording()
        turn("+land")
        composeRule.onNodeWithText("Session saved").assertIsDisplayed()
        composeRule.onNodeWithText("Open the session").assertIsDisplayed()
        composeRule.onNodeWithText("Record again").assertIsDisplayed()
        assertEquals(5, tabs())
        turn("+port")
        composeRule.onNodeWithText("Session saved").assertIsDisplayed()
        composeRule.onNodeWithText("Record again").assertIsDisplayed()
        assertEquals(1, sessions())
    }
}
