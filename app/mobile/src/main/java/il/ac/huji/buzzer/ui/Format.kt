package il.ac.huji.buzzer.ui

import il.ac.huji.buzzer.analysis.SessionDetails
import il.ac.huji.buzzer.record.SessionName
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** What a person calls a recording. The folder name stays visible in the details. */
fun sessionTitle(folder: String): String {
    if (folder == SessionDetails.SAMPLE) return "Sample session"
    if (folder.startsWith("videotest_")) return "Video test"
    val n = SessionName.parse(folder) ?: return folder
    return "${n.player}, session ${n.session}"
}

fun sessionDay(folder: String): String? = SessionName.parse(folder)?.date?.format(DAY)

/** Always with a decimal point, whatever the phone language is. */
fun number(v: Double, digits: Int = 1): String = String.format(Locale.ROOT, "%.${digits}f", v)

/** 1240 becomes "1,240". */
fun count(n: Number): String = String.format(Locale.ROOT, "%,d", n.toLong())

/** Minutes and seconds, for the clock of a recording. */
fun clock(ms: Long): String = String.format(Locale.ROOT, "%d:%02d", ms / 60_000, ms / 1000 % 60)

fun plural(n: Int, one: String, many: String = one + "s"): String = "${count(n)} ${if (n == 1) one else many}"
