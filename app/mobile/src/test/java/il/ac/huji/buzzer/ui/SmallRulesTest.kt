package il.ac.huji.buzzer.ui

import il.ac.huji.buzzer.ble.Link
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.ble.SleeveState
import il.ac.huji.buzzer.record.SessionFolders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The small decisions behind the screens, which need no screen to be checked. */
class SmallRulesTest {
    private val idle = SleeveState()
    private fun step(granted: Boolean = true, blocked: Boolean = false, state: SleeveState = idle, locationOff: Boolean = false) =
        sleeveStep(granted, blocked, state, locationOff)

    @Test
    fun theSleeveScreenShowsTheFirstThingThatIsMissing() {
        assertEquals(SleeveStep.ALLOW, step(granted = false, state = idle.copy(bluetoothOn = false)))
        assertEquals(SleeveStep.ALLOW_IN_SETTINGS, step(granted = false, blocked = true))
        assertEquals(SleeveStep.BLUETOOTH_OFF, step(state = idle.copy(bluetoothOn = false), locationOff = true))
        assertEquals(SleeveStep.LOCATION_OFF, step(locationOff = true))
        assertEquals(SleeveStep.FIND, step())
        assertEquals(SleeveStep.LOOKING, step(state = idle.copy(link = Link.SCANNING)))
        assertEquals(SleeveStep.CONNECTING, step(state = idle.copy(link = Link.CONNECTING)))
        assertEquals(SleeveStep.CONNECTED, step(state = idle.copy(link = Link.CONNECTED)))
        assertEquals(SleeveStep.LIVE, step(state = idle.copy(link = Link.CONNECTED, streaming = true)))
        assertEquals(SleeveStep.FIND, step(state = idle.copy(link = Link.DISCONNECTED)))
    }

    @Test
    fun locationOnlyMattersForASearch() {
        // A link that is up, or coming up again, is not hidden behind a request to turn on location.
        assertEquals(SleeveStep.LIVE, step(state = idle.copy(link = Link.CONNECTED, streaming = true), locationOff = true))
        assertEquals(SleeveStep.CONNECTING, step(state = idle.copy(link = Link.CONNECTING, attempt = 2), locationOff = true))
    }

    @Test
    fun askingAgainIsPointlessOnlyWhenAndroidAnswersByItself() {
        assertTrue(permissionIsBlocked(granted = false, canExplain = false, answerMs = 30))
        // The person looked at the question and said no: asking again still works.
        assertFalse(permissionIsBlocked(granted = false, canExplain = true, answerMs = 30))
        assertFalse(permissionIsBlocked(granted = false, canExplain = false, answerMs = 2_500))
        assertFalse(permissionIsBlocked(granted = true, canExplain = false, answerMs = 30))
    }

    @Test
    fun dataThatStopsIsNoticed() {
        val live = idle.copy(link = Link.CONNECTED, streaming = true, lastPacketMs = 10_000.0, streamingSinceMs = 9_000.0, received = 50)
        assertFalse(dataIsSilent(live, 10_000.0 + SleeveConnection.SILENT_AFTER_MS))
        assertTrue(dataIsSilent(live, 10_001.0 + SleeveConnection.SILENT_AFTER_MS))
        // A stream that never produced a packet is also a stall, once the wait has passed.
        val waiting = live.copy(lastPacketMs = null, streamingSinceMs = 10_000.0, received = 0)
        assertFalse(dataIsSilent(waiting, 10_000.0 + SleeveConnection.SILENT_AFTER_MS))
        assertTrue(dataIsSilent(waiting, 10_001.0 + SleeveConnection.SILENT_AFTER_MS))
        assertFalse(dataIsSilent(live.copy(streaming = false), 99_000.0))
        assertFalse(dataIsSilent(live.copy(link = Link.CONNECTING), 99_000.0))
        assertEquals(Tone.BAD, linkQuality(live, silent = true).second)
        assertEquals(Tone.GOOD, linkQuality(live, silent = false).second)
        assertEquals(Tone.WARN, linkQuality(live.copy(received = 999, lost = 1), silent = false).second)
        assertEquals(Tone.BAD, linkQuality(live.copy(received = 90, lost = 10), silent = false).second)
        assertEquals(Tone.QUIET, linkQuality(live.copy(received = 0), silent = false).second)
    }

    @Test
    fun theLinkIsDescribedInWords() {
        assertEquals("connecting", linkText(idle.copy(link = Link.CONNECTING)))
        assertEquals("connecting again", linkText(idle.copy(link = Link.CONNECTING, attempt = 1)))
        assertEquals("live", linkText(idle.copy(link = Link.CONNECTED, streaming = true)))
        assertEquals("not connected", linkText(idle.copy(link = Link.DISCONNECTED)))
    }

    @Test
    fun startSaysWhatIsMissingInAUsefulOrder() {
        assertEquals("Starting the camera", startBlocker(playerOk = false, camera = CameraState.STARTING, enoughSpace = false))
        assertEquals("Starting the camera", startBlocker(playerOk = true, camera = CameraState.OFF, enoughSpace = true))
        assertTrue(startBlocker(playerOk = true, camera = CameraState.FAILED, enoughSpace = true)!!.startsWith("The camera did not start"))
        assertTrue(startBlocker(playerOk = false, camera = CameraState.READY, enoughSpace = false)!!.startsWith("Not enough free space"))
        assertEquals("Add a player code to start.", startBlocker(playerOk = false, camera = CameraState.READY, enoughSpace = true))
        assertEquals("Finish the clock check and the tap test first.", startBlocker(playerOk = true, camera = CameraState.READY, enoughSpace = true, clockReady = false))
        assertNull(startBlocker(playerOk = true, camera = CameraState.READY, enoughSpace = true))
    }

    @Test
    fun oneMinuteOfVideoIsTheLeastToStart() {
        val mb = 1024L * 1024
        assertTrue(SessionFolders.enoughToStart(120 * mb, 30))
        assertFalse(SessionFolders.enoughToStart(119 * mb, 30))
        assertFalse(SessionFolders.enoughToStart(300 * mb, 120))
        assertTrue(SessionFolders.enoughToStart(360 * mb, 120))
    }

    @Test
    fun aShotScreenIsFoundFromItsName() {
        assertEquals("20261201_P01_S01" to 2, Navigator.parseShot(Navigator.shot("20261201_P01_S01", 2)))
        assertEquals("sample" to 12, Navigator.parseShot("shot/sample/12"))
        assertNull(Navigator.parseShot("shot/sample"))
        assertNull(Navigator.parseShot("shot/sample/two"))
        assertNull(Navigator.parseShot("shot//2"))
        assertNull(Navigator.parseShot("session/sample"))
    }

    @Test
    fun theListOfOpenScreensIsNeverEmpty() {
        val empty = Navigator(emptyList())
        assertEquals(Tab.HOME.name, empty.current)
        assertFalse(empty.canGoBack)
        empty.back()
        assertEquals(Tab.HOME.name, empty.current)

        val old = Navigator(listOf(Tab.HOME.name, Tab.SESSIONS.name, "a-screen-that-is-gone"))
        assertEquals(Tab.SESSIONS, old.tab)
        old.open(Tab.TOOLS)
        assertEquals(listOf(Tab.HOME.name, Tab.TOOLS.name), old.save())
        old.open(Navigator.VIDEO_TEST)
        old.open(Navigator.VIDEO_TEST)
        assertEquals(3, old.save().size)
        assertEquals(Tab.TOOLS, old.tab)
    }

    @Test
    fun aSensorThatDoesNotAnswerIsNamed() {
        val all = il.ac.huji.buzzer.ble.SensorPoint.entries
        val ok = il.ac.huji.buzzer.ble.SleeveStatus("0.3.0", 3, all.toSet(), 0, listOf(0, 0, 0), listOf(0, 0, 0))
        assertEquals(null, boardProblem(null)) // older firmware sends no report
        assertEquals(null, boardProblem(ok))
        assertEquals(
            "The sensor on the forearm does not answer. Check its cable.",
            boardProblem(ok.copy(sensors = setOf(all[0], all[2]))),
        )
        assertEquals(
            "The sensors on the hand, forearm and upper arm do not answer. Check their cables.",
            boardProblem(ok.copy(sensors = emptySet())),
        )
        // The hand only sleeve has no arm sensors to miss.
        assertEquals(null, boardProblem(ok.copy(points = 1, sensors = setOf(all[0]))))
    }
}
