package il.ac.huji.buzzer.analysis

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import il.ac.huji.buzzer.record.SessionFolders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SessionDetailsTest {
    @get:Rule
    val tmp = TemporaryFolder()
    private val name = "20261201_P01_S01"

    private fun folder(vararg files: Pair<String, String>): File {
        val dir = tmp.newFolder(name)
        for ((kind, text) in files) File(dir, "${name}_$kind").writeText(text)
        return dir
    }

    private fun load() = SessionDetails.load(SessionFolders.list(tmp.root).single())

    @Test
    fun readsARecording() {
        folder(
            "hand.csv" to "t_ms,ax,ay,az,gx,gy,gz\n0,0,0,9.8,0,0,1\n10,0,0,9.8,0,0,500\n20,0,0,9.8,0,0,2\n",
            "meta.json" to """{"shot_type":"free throw","camera_side":"right","frame_rate":30,"measured_fps":null,"packets_received":10,"packets_lost":1,"notes":""}""",
        )
        val d = load()
        assertEquals(1, d.snaps.size)
        assertEquals("free throw", d.info!!.shotType)
        assertEquals(30, d.info.askedFps)
        assertNull(d.info.measuredFps)
        assertNull(d.info.notes)
        assertEquals(1L, d.info.packetsLost)
        assertTrue(d.shots.isEmpty())
        assertFalse(d.isSample)
        assertTrue(d.problems.isEmpty())
    }

    @Test
    fun aBrokenFileIsReportedAndTheRestIsShown() {
        folder("hand.csv" to "wrong\n", "meta.json" to """{"notes":"hello"}""")
        val d = load()
        assertNull(d.hand)
        assertEquals("hello", d.info!!.notes)
        assertEquals(1, d.problems.size)
        assertTrue(d.problems[0].startsWith("Could not read hand.csv"))
    }

    @Test
    fun theSampleHasThreeShotsWithPaths() {
        val d = SessionDetails.sample(ApplicationProvider.getApplicationContext<Context>())
        assertTrue(d.isSample)
        assertEquals(listOf(true, false, true), d.shots.map { it.made })
        assertEquals(3, d.snaps.size)
        for (s in d.shots) {
            val path = d.path(s)
            assertNotNull(path)
            // The first point of the path is the release, within a few centimetres of the laptop result.
            assertEquals(s.releaseHeightM!!, path!!.points.first().y, 0.05)
        }
    }

    @Test
    fun resultFilesAreRecognisedByTheirColumns() {
        val dir = folder("hand.csv" to "t_ms,gx,gy,gz\n0,0,0,1\n9,0,0,1\n")
        val header = "shot,release_t_ms,release_height_m,apex_height_m,made,release_angle_deg,gyro_peak_dps"
        assertEquals("shots", ResultImport.save(dir, "$header\n1,5,2.2,3.9,1,51,800\n"))
        assertEquals(1, load().shots.size)
    }

    @Test
    fun otherFilesAreRefusedAndNothingIsSaved() {
        val dir = folder("hand.csv" to "t_ms,gx,gy,gz\n0,0,0,1\n")
        assertThrows(IllegalStateException::class.java) { ResultImport.save(dir, "a,b\n1,2\n") }
        assertThrows(IllegalArgumentException::class.java) { ResultImport.save(dir, "release_height_m\n1\n") }
        assertThrows(IllegalStateException::class.java) {
            ResultImport.save(dir, "shot,release_t_ms,release_height_m,apex_height_m,made,release_angle_deg,gyro_peak_dps\n")
        }
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun aShotIsFoundInTheVideoOfItsOwnSession() {
        val shots = "shot,release_t_ms,release_height_m,apex_height_m,release_angle_deg,made,gyro_peak_dps\n" +
            "1,5000,2.1,3.9,52,1,900\n2,99000,2.1,3.9,52,0,900\n"
        folder(
            "shots.csv" to shots,
            "frametimes.csv" to "frame,t_ms,sensor_ts_ns,matched\n0,1000.000,1,1\n1,1033.000,2,1\n2,9000.000,3,1\n",
        )
        val d = load()
        assertEquals(VideoSpan(1_000.0, 9_000.0), d.video)
        assertEquals(ShotClip(2_500, 6_500, 4_000), d.clip(d.shots[0]))
        // The second release is after the end of the video, so there is nothing to play.
        assertNull(d.clip(d.shots[1]))
        // The sample has no video at all.
        val sample = SessionDetails.sample(ApplicationProvider.getApplicationContext<Context>())
        assertNull(sample.clip(sample.shots[0]))
    }
}
