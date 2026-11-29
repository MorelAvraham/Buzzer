package il.ac.huji.buzzer.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionFoldersTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun session(base: File, name: String, kinds: List<String>, modified: Long): File {
        val dir = File(base, name).also { it.mkdirs() }
        for (k in kinds) File(dir, "$name$k").writeText("x".repeat(100))
        dir.setLastModified(modified)
        return dir
    }

    @Test
    fun listsNewestFirstWithSizeAndMissingFiles() {
        val base = tmp.newFolder("sessions")
        session(base, "20261201_P01_S01", SessionFolder.REQUIRED, 1_000_000)
        session(base, "20261201_P01_S02", listOf("_video.mp4", "_frametimes.csv", "_meta.json"), 2_000_000)
        File(base, "stray.txt").writeText("not a folder")

        val list = SessionFolders.list(base)
        assertEquals(listOf("20261201_P01_S02", "20261201_P01_S01"), list.map { it.name })
        assertFalse(list[0].complete)
        assertEquals(listOf("_hand.csv"), list[0].missing)
        assertTrue(list[1].complete)
        assertEquals(400L, list[1].bytes)
    }

    @Test
    fun deletesOnlyFoldersInsideTheBase() {
        val base = tmp.newFolder("sessions")
        val inside = session(base, "20261201_P01_S01", SessionFolder.REQUIRED, 0)
        val outside = tmp.newFolder("other")
        assertFalse(SessionFolders.delete(base, outside))
        assertTrue(outside.exists())
        assertTrue(SessionFolders.delete(base, inside))
        assertFalse(inside.exists())
    }

    @Test
    fun emptyOrMissingBaseGivesEmptyList() {
        assertEquals(0, SessionFolders.list(File(tmp.root, "nothing")).size)
    }

    @Test
    fun warnsOnlyWhenSpaceIsLow() {
        val gb = 1024L * 1024 * 1024
        assertNull(SessionFolders.storageWarning(20 * gb, 120))
        // 2 GB at about 6 MB/s is about 5 min.
        assertNotNull(SessionFolders.storageWarning(2 * gb, 120))
        // The same 2 GB is about 17 min at 30 fps.
        assertNull(SessionFolders.storageWarning(2 * gb, 30))
    }

    @Test
    fun formatsSizes() {
        assertEquals("12 kB", SessionFolders.formatBytes(12 * 1024))
        assertEquals("350 MB", SessionFolders.formatBytes(350L * 1024 * 1024))
        assertEquals("1.5 GB", SessionFolders.formatBytes(1536L * 1024 * 1024))
    }
}
