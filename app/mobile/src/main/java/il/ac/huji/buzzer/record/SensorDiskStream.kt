package il.ac.huji.buzzer.record

import il.ac.huji.buzzer.ble.ScaledSample
import il.ac.huji.buzzer.sync.ClockMapping
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Writes one sensor CSV to disk while a session is running.
 *
 * Samples are queued to a single IO thread, so the BLE callback never waits on storage.
 * The file is flushed every [flushEverySamples] rows or every [flushEveryMs], so a crash
 * loses at most that window. [finish] puts in the phone times of the final clock mapping
 * and closes the handle. If the process dies first, the flushed rows stay readable.
 */
class SensorDiskStream(
    val file: File,
    private val flushEverySamples: Int = DEFAULT_FLUSH_SAMPLES,
    private val flushEveryMs: Long = DEFAULT_FLUSH_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : AutoCloseable {
    private val io = Executors.newSingleThreadExecutor { task ->
        Thread(task, "sensor-disk-${file.name}").apply { isDaemon = true }
    }
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    var isClosed: Boolean = false
        private set

    val isOpen: Boolean get() = started.get() && !isClosed

    private var writer: BufferedWriter? = null
    private var samplesSinceFlush = 0
    private var lastFlushMs = 0L
    private var sampleCount = 0
    private var ticker: Thread? = null

    /** Creates the file and writes the CSV header. Safe to call more than once. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        runOnIoAndWait {
            try {
                file.parentFile?.mkdirs()
                writer = BufferedWriter(FileWriter(file, false))
                writer!!.write(SensorRecording.HEADER)
                writer!!.write("\n")
                writer!!.flush()
                lastFlushMs = nowMs()
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                closeWriter()
            }
        }
        ticker = Thread({
            while (!closed.get()) {
                try {
                    Thread.sleep(minOf(flushEveryMs, 50L).coerceAtLeast(10L))
                } catch (_: InterruptedException) {
                    break
                }
                io.execute { flushIfDue() }
            }
        }, "sensor-disk-flush-${file.name}").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Queues one sample. [mapping] is the clock fit so far; if it is still missing the row
     * uses board time in milliseconds so a crash still leaves parseable numbers.
     */
    fun append(boardUs: Long, sample: ScaledSample, mapping: ClockMapping?) {
        if (closed.get() || lastError != null) return
        if (!started.get()) start()
        io.execute {
            if (closed.get() || lastError != null) return@execute
            val out = writer ?: return@execute
            try {
                val tMs = mapping?.toPhoneMs(boardUs) ?: (boardUs / 1000.0)
                out.write(SensorRecording.formatRow(tMs, sample, boardUs))
                sampleCount++
                samplesSinceFlush++
                if (samplesSinceFlush >= flushEverySamples) flushWriter()
                else flushIfDue()
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                closeWriter()
            }
        }
    }

    /** Waits until every queued sample is written and flushed. */
    fun flush() {
        if (!started.get() || closed.get()) return
        runOnIoAndWait {
            try {
                flushWriter()
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
    }

    /**
     * Closes the file and puts the phone times of the final [mapping] into it, sorted by board time.
     *
     * Returns the mapping if the file is there, or null and deletes the file if there is no mapping or no sample.
     * If the new times cannot be written, the file of the recording stays as it is, with the phone times of the
     * clock fit at that moment, and [lastError] says why. A recording is never deleted because writing failed or
     * took long.
     */
    fun finish(mapping: ClockMapping?): ClockMapping? {
        if (!started.get()) start()
        var result: ClockMapping? = null
        // No time limit: a long recording may take a while on a slow phone, and giving up here would lose it.
        runOnIoAndWait(limitS = null) {
            try {
                flushWriter()
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
            closeWriter()
            if (mapping == null || sampleCount == 0 || !file.exists()) {
                file.delete()
            } else {
                result = mapping
                try {
                    rewrite(mapping)
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                }
            }
            shutDown()
        }
        return result
    }

    /** Flushes and closes without rewriting. Used when the session ends without a clock fit. */
    override fun close() {
        if (closed.get()) return
        if (!started.get()) {
            shutDown()
            return
        }
        runOnIoAndWait {
            try {
                flushWriter()
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            } finally {
                closeWriter()
                shutDown()
            }
        }
    }

    /** Writes a new file next to the old one and swaps them at the end, so there is a whole file at every moment. */
    private fun rewrite(mapping: ClockMapping) {
        val fresh = File(file.parentFile, file.name + ".part")
        try {
            if (!copyWithTimes(mapping, fresh, sort = false)) copyWithTimes(mapping, fresh, sort = true)
            if (!fresh.renameTo(file)) throw IOException("could not replace ${file.name}")
        } finally {
            fresh.delete()
        }
    }

    /**
     * Copies the rows and changes only the first column. The other columns are copied as text, which is much faster
     * than reading and writing seven numbers. Without [sort] it stops and returns false at the first row that is out
     * of order. That is rare, so the whole file is only held in memory when it is needed.
     */
    private fun copyWithTimes(mapping: ClockMapping, to: File, sort: Boolean): Boolean {
        val rows = ArrayList<Pair<Long, String>>()
        var last = Long.MIN_VALUE
        to.bufferedWriter().use { out ->
            out.write(SensorRecording.HEADER)
            out.write("\n")
            fun put(boardUs: Long, rest: String) {
                out.write(SensorRecording.formatMs(mapping.toPhoneMs(boardUs)))
                out.write(rest)
                out.write("\n")
            }
            file.bufferedReader().use { reader ->
                reader.readLine() // header
                while (true) {
                    val line = reader.readLine() ?: break
                    val first = line.indexOf(',')
                    val boardUs = line.substringAfterLast(',').toLongOrNull()
                    if (first < 0 || boardUs == null) continue
                    val rest = line.substring(first)
                    if (sort) rows.add(boardUs to rest)
                    else {
                        if (boardUs < last) return false
                        put(boardUs, rest)
                    }
                    last = boardUs
                }
            }
            rows.sortBy { it.first }
            for ((boardUs, rest) in rows) put(boardUs, rest)
        }
        return true
    }

    private fun flushIfDue() {
        if (samplesSinceFlush == 0) return
        if (nowMs() - lastFlushMs >= flushEveryMs) {
            try {
                flushWriter()
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
    }

    private fun flushWriter() {
        writer?.flush()
        samplesSinceFlush = 0
        lastFlushMs = nowMs()
    }

    private fun closeWriter() {
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        writer = null
    }

    private fun shutDown() {
        closed.set(true)
        isClosed = true
        ticker?.interrupt()
        ticker = null
        io.shutdown() // Not waiting for the end here: this runs on the IO thread itself.
    }

    private fun runOnIoAndWait(limitS: Long? = 10, block: () -> Unit) {
        if (io.isShutdown) {
            block()
            return
        }
        val done = CountDownLatch(1)
        io.execute {
            try {
                block()
            } finally {
                done.countDown()
            }
        }
        if (limitS == null) done.await() else done.await(limitS, TimeUnit.SECONDS)
    }

    companion object {
        const val DEFAULT_FLUSH_SAMPLES = 240
        const val DEFAULT_FLUSH_MS = 1_000L
    }
}
