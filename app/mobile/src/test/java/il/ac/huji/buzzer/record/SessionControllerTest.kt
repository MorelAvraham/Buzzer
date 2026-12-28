package il.ac.huji.buzzer.record

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import il.ac.huji.buzzer.NoCamera
import il.ac.huji.buzzer.ble.BuzzerGatt
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.ble.TestPackets
import il.ac.huji.buzzer.camera.VideoRecorder
import il.ac.huji.buzzer.fake.FakeCommand
import il.ac.huji.buzzer.fake.FakeStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/** One session with a link that misbehaves. The camera is a stand-in, the link is told what happens to it. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [NoCamera::class], instrumentedPackages = ["il.ac.huji.buzzer.camera"])
class SessionControllerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var sleeve: SleeveConnection
    private lateinit var controller: SessionController
    private var summary: SessionSummary? = null

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun meta(): String = summary!!.files.single { it.name.endsWith("_meta.json") }.readText()

    /** One packet and one answered clock check, so hand.csv can be written. */
    private fun data(seq: Int, atMs: Double) {
        sleeve.onNotification(BuzzerGatt.SENSOR_DATA, TestPackets.encode(seq = seq, t0Us = (atMs * 1000).toLong(), n = 10), atMs)
        val echo = sleeve.rememberPing(atMs)
        val reply = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).put(0x20).putInt(echo.toInt()).putInt((atMs * 1000).toInt()).array()
        sleeve.onNotification(BuzzerGatt.STATUS, reply, atMs + 10)
    }

    @Before
    fun connect() {
        NoCamera.reset()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        sleeve = SleeveConnection(app)
        sleeve.connect("02:00:00:00:00:01")
        sleeve.linkReady()
        controller = SessionController(app, sleeve, VideoRecorder(app))
        assertTrue(controller.start(SessionForm(player = "P01")) { summary = it })
        assertTrue(controller.recordsSensor)
        data(0, 1_000.0)
    }

    @Test
    fun aQuietSessionHasNoWordAboutTheLink() {
        data(1, 1_040.0)
        controller.stop()
        assertEquals(listOf(NoCamera.NO_VIDEO), summary!!.warnings)
        assertEquals(20, summary!!.sensorSamples)
        assertTrue(meta().contains("\"sleeve_disconnects\": 0"))
        assertNotNull(summary!!.files.singleOrNull { it.name.endsWith("_hand.csv") })
        assertFalse(controller.isRunning)
    }

    @Test
    fun theFullSleeveGivesOneFileForEachPoint() {
        for ((seq, atMs) in listOf(0 to 1_020.0, 1 to 1_060.0)) {
            for (point in listOf(SensorPoint.FOREARM, SensorPoint.UPPER_ARM)) {
                val packet = TestPackets.encode(point = point, seq = seq, t0Us = (atMs * 1000).toLong(), n = 5)
                sleeve.onNotification(BuzzerGatt.SENSOR_DATA, packet, atMs)
            }
        }
        data(1, 1_080.0)
        controller.stop()
        fun lines(kind: String) = summary!!.files.single { it.name.endsWith("_$kind.csv") }.readLines().size - 1
        assertEquals(listOf(20, 10, 10), listOf(lines("hand"), lines("forearm"), lines("upper")))
        assertTrue(meta().contains("\"sensor_points\": [\"hand\", \"forearm\", \"upper\"]"))
        // Every point counts its own packets, so the three together are not lost packets.
        assertTrue(meta().contains("\"packets_lost\": 0"))
    }

    @Test
    fun oneSensorGivesOnlyTheHand() {
        data(1, 1_040.0)
        controller.stop()
        assertTrue(summary!!.files.none { it.name.endsWith("_forearm.csv") || it.name.endsWith("_upper.csv") })
        assertTrue(meta().contains("\"sensor_points\": [\"hand\"]"))
    }

    @Test
    fun marksAreSavedAndCanBeTakenBack() {
        controller.mark(true, 5_000.0)
        controller.mark(false, 9_000.0)
        controller.mark(false, 9_100.0)
        controller.undoMark()
        assertEquals(LiveCounts(made = 1, missed = 1), controller.counts)
        controller.stop()
        val file = summary!!.files.single { it.name.endsWith("_marks.csv") }
        assertEquals(listOf("t_ms,made", "5000.0,1", "9000.0,0"), file.readLines())
        assertTrue(meta().contains("\"marked_made\": 1") && meta().contains("\"marked_missed\": 1"))
    }

    /** The fake sleeve of the app, with a snap every 4 s. The sixth of every six is faster. */
    private fun playFakeSleeve(vibrate: Boolean): List<List<String>> {
        controller.stop()
        summary = null
        assertTrue(controller.start(SessionForm(player = "P01", vibrate = vibrate)) { summary = it })
        val stream = FakeStream(240, 0)
        var marked = 0
        for (now in 0L..23_900_000L step 10_000) {
            for (bytes in stream.due(now, 19)) sleeve.onNotification(BuzzerGatt.SENSOR_DATA, bytes, now / 1000.0)
            if (now % 1_000_000 == 0L) {
                val echo = sleeve.rememberPing(now / 1000.0)
                sleeve.onNotification(BuzzerGatt.STATUS, FakeCommand.pingReply(echo, now), now / 1000.0)
            }
            val shot = controller.counts.lastShot
            if (shot != null && shot.number > marked) {
                controller.mark(true, now / 1000.0)
                marked = shot.number
            }
        }
        controller.stop()
        return summary!!.files.single { it.name.endsWith("_feedback.csv") }.readLines().drop(1).map { it.split(",") }
    }

    @Test
    fun theFastSnapOfTheFakeSleeveIsNoticed() {
        val rows = playFakeSleeve(vibrate = true)
        assertEquals(6, rows.size)
        assertTrue(rows.take(5).all { it[8] == "" && it[10] == "0" })
        assertEquals(listOf("hand", "faster", "1"), rows[5].drop(8))
        assertTrue(meta().contains("\"vibration\": true"))
    }

    @Test
    fun withoutTheChoiceNothingVibratesButTheShotIsWritten() {
        assertEquals(listOf("hand", "faster", "0"), playFakeSleeve(vibrate = false)[5].drop(8))
    }

    @Test
    fun aDropThatComesBackIsWrittenDown() {
        sleeve.linkLost(null, 8)
        idle(SleeveConnection.retryDelayMs(1))
        sleeve.linkReady()
        data(0, 3_000.0)
        controller.stop()
        assertTrue(summary!!.warnings.any { it.startsWith("The sleeve disconnected once during the recording and came back.") })
        assertTrue(meta().contains("\"sleeve_disconnects\": 1"))
        // The samples from before and after the drop are both in the file.
        assertEquals(20, summary!!.sensorSamples)
    }

    @Test
    fun aDropThatStaysIsWrittenDown() {
        sleeve.linkLost(null, 8)
        controller.stop()
        assertTrue(summary!!.warnings.any { it.startsWith("The sleeve disconnected during the recording and did not come back.") })
        assertTrue(meta().contains("\"sleeve_disconnects\": 1"))
        // What arrived before the drop is kept.
        assertEquals(10, summary!!.sensorSamples)
    }

    @Test
    fun aSecondStartIsRefusedAndTheFirstGoesOn() {
        assertFalse(controller.start(SessionForm(player = "P02")) { error("the second session must not run") })
        assertEquals(1, NoCamera.starts)
        controller.stop()
        assertTrue(summary!!.folder.name.contains("_P01_"))
    }

    @Test
    fun withoutASleeveOnlyTheVideoIsRecorded() {
        controller.stop()
        sleeve.disconnect()
        summary = null
        assertTrue(controller.start(SessionForm(player = "P03")) { summary = it })
        assertFalse(controller.recordsSensor)
        controller.stop()
        assertTrue(summary!!.warnings.contains("The sleeve was not connected. Only the video was recorded."))
        assertTrue(meta().contains("\"sleeve_disconnects\": null"))
    }

    private fun sessionFolder(): File =
        SessionController.sessionsDir(app).listFiles()!!.filter { it.isDirectory }.maxBy { it.lastModified() }

    private fun waitForFile(nameSuffix: String, minLines: Int, timeoutMs: Long = 3_000): File {
        val end = System.currentTimeMillis() + timeoutMs
        var last: File? = null
        while (System.currentTimeMillis() < end) {
            last = sessionFolder().listFiles()?.firstOrNull { it.name.endsWith(nameSuffix) }
            if (last != null && last.exists() && last.readLines().size >= minLines) return last
            Thread.sleep(20)
        }
        throw AssertionError("$nameSuffix did not reach $minLines lines. Last=${last?.readText()}")
    }

    @Test
    fun sessionFilesAreOnDiskWhileTheRecordingIsStillRunning() {
        // @Before already sent one packet and one ping. More samples force a flush.
        for (seq in 1..30) data(seq, 1_000.0 + seq * 40.0)
        val hand = waitForFile("_hand.csv", minLines = 2)
        val lines = hand.readLines()
        assertEquals(il.ac.huji.buzzer.record.SensorRecording.HEADER, lines[0])
        assertTrue(lines.size > 2)
        assertEquals(8, lines[1].split(",").size)
        assertTrue(sessionFolder().listFiles()!!.any { it.name.endsWith("_meta.json") })
        assertTrue(controller.isRunning)
        controller.stop()
    }

    @Test
    fun aCrashWithoutStopLeavesParseableSensorData() {
        for (seq in 1..30) data(seq, 1_000.0 + seq * 40.0)
        controller.mark(true, 5_000.0)
        val hand = waitForFile("_hand.csv", minLines = 2)
        waitForFile("_marks.csv", minLines = 2)
        waitForFile("_meta.json", minLines = 2)
        // Do not call stop(): this is the crash / process-kill case.
        val rows = hand.readLines()
        assertEquals(SensorRecording.HEADER, rows[0])
        rows.drop(1).forEach { row ->
            val cols = row.split(",")
            assertEquals(8, cols.size)
            cols[0].toDouble()
            cols[7].toLong()
        }
        assertTrue(controller.isRunning)
        assertTrue(sessionFolder().listFiles()!!.any { it.name.endsWith("_meta.json") })
    }

    @Test
    fun aNormalStopWritesTheExpectedFilesAndClosesThem() {
        data(1, 1_040.0)
        controller.mark(false, 2_000.0)
        controller.stop()
        val folder = summary!!.folder
        val hand = folder.listFiles()!!.single { it.name.endsWith("_hand.csv") }
        val lines = hand.readLines()
        assertEquals(SensorRecording.HEADER, lines[0])
        assertEquals(21, lines.size)
        assertTrue(lines.drop(1).all { it.split(",").size == 8 })
        val marks = folder.listFiles()!!.single { it.name.endsWith("_marks.csv") }
        assertEquals(listOf("t_ms,made", "2000.0,0"), marks.readLines())
        assertTrue(folder.listFiles()!!.any { it.name.endsWith("_meta.json") })
        // Handles are closed: the files can be renamed.
        assertTrue(hand.renameTo(File(folder, "closed_hand.csv")))
        assertTrue(marks.renameTo(File(folder, "closed_marks.csv")))
        assertFalse(controller.isRunning)
    }
}
