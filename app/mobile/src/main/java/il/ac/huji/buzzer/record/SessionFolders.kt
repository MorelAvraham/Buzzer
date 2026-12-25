package il.ac.huji.buzzer.record

import java.io.File
import java.util.Locale

/** One folder of recordings on the phone. */
data class SessionFolder(val folder: File, val files: List<File>, val bytes: Long) {
    val name: String get() = folder.name

    /** True if the folder has the four files a full session should have (data/README.md). */
    val complete: Boolean
        get() = REQUIRED.all { kind -> files.any { it.name.endsWith(kind) } }

    val missing: List<String>
        get() = REQUIRED.filter { kind -> files.none { it.name.endsWith(kind) } }

    companion object {
        val REQUIRED = listOf("_video.mp4", "_frametimes.csv", "_hand.csv", "_meta.json")
    }
}

/** Lists, measures and deletes the recordings in the sessions folder. */
object SessionFolders {

    /** Newest first. Session names start with the date, test folders with "videotest_". */
    fun list(base: File): List<SessionFolder> =
        (base.listFiles()?.filter { it.isDirectory } ?: emptyList())
            .map { dir ->
                val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()
                SessionFolder(dir, files, files.sumOf { it.length() })
            }
            .sortedByDescending { it.folder.lastModified() }

    /** Deletes one folder, but only if it is directly inside [base]. */
    fun delete(base: File, folder: File): Boolean {
        if (folder.parentFile?.canonicalFile != base.canonicalFile) return false
        return folder.deleteRecursively()
    }

    /** "1.2 GB", "350 MB", "12 kB". */
    fun formatBytes(bytes: Long): String = when {
        bytes >= GB -> String.format(Locale.ROOT, "%.1f GB", bytes.toDouble() / GB)
        bytes >= MB -> String.format(Locale.ROOT, "%.0f MB", bytes.toDouble() / MB)
        else -> String.format(Locale.ROOT, "%.0f kB", bytes.toDouble() / KB)
    }

    /**
     * A warning before recording if the phone is low on space, or null.
     * The rates are rough estimates for Full HD video, not measurements: about 2 MB per second
     * at 30 fps, 3 at 60 fps and 6 at 120 fps. Below 10 minutes of space the app warns.
     */
    fun storageWarning(freeBytes: Long, fps: Int): String? {
        val minutes = freeBytes / bytesPerSecond(fps) / 60
        return if (minutes < 10) {
            "Only ${formatBytes(freeBytes)} free, about $minutes min of video at $fps fps (estimate). " +
                "Share and delete old sessions first."
        } else {
            null
        }
    }

    /** False if there is not even room for one minute of video. Starting then would only give a broken file. */
    fun enoughToStart(freeBytes: Long, fps: Int): Boolean = freeBytes >= bytesPerSecond(fps) * 60

    private fun bytesPerSecond(fps: Int): Long = when {
        fps > 60 -> 6 * MB
        fps > 30 -> 3 * MB
        else -> 2 * MB
    }

    private const val KB = 1024L
    private const val MB = 1024L * KB
    private const val GB = 1024L * MB
}
