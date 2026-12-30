package il.ac.huji.buzzer.record

import java.io.File
import java.io.Writer
import java.util.Locale

/** One press of Made or Missed, with its time on the phone clock. */
data class ShotMark(val tMs: Double, val made: Boolean)

/**
 * The shots that a person marked while the session was recorded. The laptop analysis gives every mark to the
 * shot before it. So a mark can come late, but it has to come before the next shot.
 */
class ShotMarks {
    private val marks = ArrayList<ShotMark>()

    val made: Int @Synchronized get() = marks.count { it.made }
    val missed: Int @Synchronized get() = marks.count { !it.made }

    @Synchronized
    fun add(tMs: Double, made: Boolean) {
        marks.add(ShotMark(tMs, made))
    }

    /** Takes back the last mark. Returns false if there is none. */
    @Synchronized
    fun undo(): Boolean = marks.removeLastOrNull() != null

    @Synchronized
    fun writeCsv(out: Writer) {
        out.write("$HEADER\n")
        for (m in marks) out.write(String.format(Locale.ROOT, "%.1f,%d\n", m.tMs, if (m.made) 1 else 0))
        out.flush()
    }

    /** Writes the marks file now, so a crash does not lose the presses of this session. */
    @Synchronized
    fun writeTo(file: File) {
        if (marks.isEmpty()) {
            file.delete()
            return
        }
        file.bufferedWriter().use { writeCsv(it) }
    }

    companion object {
        const val HEADER = "t_ms,made"
    }
}
