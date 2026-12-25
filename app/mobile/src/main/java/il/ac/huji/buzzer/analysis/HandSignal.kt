package il.ac.huji.buzzer.analysis

import java.io.BufferedReader
import kotlin.math.sqrt

/**
 * How fast the hand turns during a session: the length of the gyroscope vector, in degrees per second,
 * with the time of each sample on the phone clock.
 */
class HandSignal(val tMs: DoubleArray, val speed: FloatArray) {
    init {
        require(tMs.size == speed.size) { "one time per sample" }
    }

    val size: Int get() = tMs.size
    val startMs: Double get() = if (size == 0) 0.0 else tMs.first()
    val durationS: Double get() = if (size == 0) 0.0 else (tMs.last() - tMs.first()) / 1000.0
    val peak: Float get() = speed.maxOrNull() ?: 0f

    /** The samples from [fromMs] to [toMs]. */
    fun window(fromMs: Double, toMs: Double): HandSignal {
        val keep = tMs.indices.filter { tMs[it] in fromMs..toMs }
        return HandSignal(DoubleArray(keep.size) { tMs[keep[it]] }, FloatArray(keep.size) { speed[keep[it]] })
    }

    /**
     * The highest speed in each of [n] equal parts of the time between [fromMs] and [toMs], for drawing.
     * It keeps the peaks, so a short wrist snap is never lost between two pixels.
     */
    fun buckets(n: Int, fromMs: Double = startMs, toMs: Double = if (size == 0) 0.0 else tMs.last()): FloatArray {
        val out = FloatArray(n)
        val span = toMs - fromMs
        if (size == 0 || span <= 0) return out
        for (i in tMs.indices) {
            val t = tMs[i]
            if (t < fromMs || t > toMs) continue
            val b = ((t - fromMs) / span * n).toInt().coerceIn(0, n - 1)
            if (speed[i] > out[b]) out[b] = speed[i]
        }
        return out
    }
}

/** Reads the sensor files described in data/README.md. */
object HandCsv {
    /** Finds the columns by name. Rows that are not numbers are skipped. */
    fun read(reader: BufferedReader): HandSignal {
        val table = CsvTable(reader.readLine() ?: "")
        val t = table.column("t_ms")
        val x = table.column("gx")
        val y = table.column("gy")
        val z = table.column("gz")
        val times = ArrayList<Double>()
        val speeds = ArrayList<Float>()
        reader.forEachLine { line ->
            val row = line.split(',')
            val time = row.number(t)
            val gx = row.number(x)
            val gy = row.number(y)
            val gz = row.number(z)
            if (time != null && gx != null && gy != null && gz != null) {
                times.add(time)
                speeds.add(sqrt(gx * gx + gy * gy + gz * gz).toFloat())
            }
        }
        return HandSignal(times.toDoubleArray(), speeds.toFloatArray())
    }
}

/** Column positions from the first line of a CSV file. */
internal class CsvTable(header: String) {
    private val names = header.trim().removePrefix("\uFEFF").split(',').map { it.trim() }

    fun has(name: String) = name in names

    fun column(name: String): Int {
        val i = names.indexOf(name)
        require(i >= 0) { "the file has no column \"$name\"" }
        return i
    }
}

/** The number in column [i], or null if it is empty, missing or not a number. */
internal fun List<String>.number(i: Int): Double? = getOrNull(i)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
