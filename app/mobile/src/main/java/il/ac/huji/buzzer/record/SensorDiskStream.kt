package il.ac.huji.buzzer.record

import il.ac.huji.buzzer.ble.ScaledSample
import il.ac.huji.buzzer.sync.ClockMapping
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Writes one sensor CSV to disk while a session is running.
 *
 * Samples are queued to a single IO thread, so the BLE callback never waits on storage.
 * The file is flushed every [flushEverySamples] rows or every [flushEveryMs], so a crash
 * loses at most that window. [finish] rewrites phone times with the final clock mapping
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
     * Writes the final CSV with [mapping], sorted by board time, then closes the file.
     * Returns the mapping, or null and deletes the file if there is no mapping or no sample.
     */
    fun finish(mapping: ClockMapping?): ClockMapping? {
        if (!started.get()) start()
        var result: ClockMapping? = null
        runOnIoAndWait {
            try {
                flushWriter()
                closeWriter()
                result = rewrite(mapping)
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                closeWriter()
                result = null
            } finally {
                shutDown()
            }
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

    private fun rewrite(mapping: ClockMapping?): ClockMapping? {
        if (mapping == null || sampleCount == 0 || !file.exists()) {
            file.delete()
            return null
        }
        val rows = ArrayList<Pair<Long, String>>(sampleCount)
        file.bufferedReader().use { reader ->
            reader.readLine() // header
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val cols = line.split(',')
                if (cols.size < 8) continue
                val boardUs = cols[7].toLongOrNull() ?: continue
                val sample = ScaledSample(
                    cols[1].toDouble(), cols[2].toDouble(), cols[3].toDouble(),
                    cols[4].toDouble(), cols[5].toDouble(), cols[6].toDouble(),
                )
                rows.add(boardUs to SensorRecording.formatRow(mapping.toPhoneMs(boardUs), sample, boardUs))
            }
        }
        rows.sortBy { it.first }
        file.bufferedWriter().use { out ->
            out.write(SensorRecording.HEADER)
            out.write("\n")
            for ((_, row) in rows) out.write(row)
        }
        return mapping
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
        io.shutdown()
        io.awaitTermination(2, TimeUnit.SECONDS)
    }

    private fun runOnIoAndWait(block: () -> Unit) {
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
        done.await(10, TimeUnit.SECONDS)
    }

    companion object {
        const val DEFAULT_FLUSH_SAMPLES = 240
        const val DEFAULT_FLUSH_MS = 1_000L
    }
}
