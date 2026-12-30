package il.ac.huji.buzzer.record

import il.ac.huji.buzzer.ble.ScaledSample
import il.ac.huji.buzzer.ble.SensorPacket
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.sync.BoardClockUnwrapper
import il.ac.huji.buzzer.sync.ClockMapping
import il.ac.huji.buzzer.sync.ClockSync
import il.ac.huji.buzzer.sync.Ping
import java.io.File
import java.io.Writer
import java.util.Locale
import kotlin.math.abs

/**
 * Collects the samples of one sensor point during a recording, on the board clock.
 *
 * The samples are turned into phone time only at the end, in [writeCsv] or [finishStreaming],
 * with a clock mapping fitted on all the pings of the session. This is more exact than converting
 * each sample as it arrives. During a session the same rows are also streamed to disk, so a crash
 * keeps every sample that was flushed.
 */
class SensorRecording(val point: SensorPoint) {
    private val unwrapper = BoardClockUnwrapper()
    private val times = ArrayList<Long>()
    private val values = ArrayList<ScaledSample>()
    private val pings = ArrayList<Ping>()
    private var samples = 0
    private var stream: SensorDiskStream? = null
    private var pendingFile: File? = null
    private var mapping: ClockMapping? = null

    /** Samples that came before the first ping. They wait here, because their phone time is not known yet. */
    private val early = ArrayList<Pair<Long, ScaledSample>>()

    val sampleCount: Int @Synchronized get() = samples
    val pingCount: Int @Synchronized get() = pings.size

    /** What went wrong with the file, also after [finishStreaming]. */
    var diskError: String? = null
        get() = stream?.lastError ?: field
        private set

    /** Opens [file] and writes every later sample to it while the session runs. */
    @Synchronized
    fun startStreaming(file: File) {
        pendingFile = file
        if (stream != null) return
        val next = SensorDiskStream(file)
        stream = next
        next.start()
    }

    /** Remembers [file] and opens it on the first sample, so unused sensor points leave no empty file. */
    @Synchronized
    fun prepareStreaming(file: File) {
        pendingFile = file
    }

    /** Packets from other sensor points are ignored. Called from the BLE thread. */
    @Synchronized
    fun addPacket(packet: SensorPacket) {
        if (packet.point != point) return
        val t0 = unwrapper.unwrap(packet.t0Us)
        if (stream == null) pendingFile?.let { startStreaming(it) }
        val disk = stream
        for (i in packet.samples.indices) {
            val t = t0 + i.toLong() * packet.dtUs
            val sample = packet.scaled(i)
            samples++
            if (disk != null && mapping == null) early.add(t to sample)
            else if (disk != null) disk.append(t, sample, mapping)
            else {
                times.add(t)
                values.add(sample)
            }
        }
    }

    /** [boardUsRaw] is the 32-bit board time from the ping reply. */
    @Synchronized
    fun addPing(phoneSendMs: Double, phoneReceiveMs: Double, boardUsRaw: Long) {
        pings.add(Ping(phoneSendMs, phoneReceiveMs, unwrapper.unwrap(boardUsRaw)))
        // Once per ping and not once per packet: the fit takes longer the longer the session is.
        mapping = ClockSync.fit(pings)
        writeEarly()
    }

    private fun writeEarly() {
        val disk = stream ?: return
        for ((t, sample) in early) disk.append(t, sample, mapping)
        early.clear()
    }

    @Synchronized
    fun clockMapping(): ClockMapping? = mapping

    /**
     * Writes the samples as CSV, columns as in data/README.md, sorted by time.
     * Returns the mapping used, or null and writes nothing if there was no ping.
     */
    @Synchronized
    fun writeCsv(out: Writer): ClockMapping? {
        val mapping = clockMapping() ?: return null
        out.write(HEADER)
        out.write("\n")
        for (i in times.indices.sortedBy { times[it] }) {
            out.write(formatRow(mapping.toPhoneMs(times[i]), values[i], times[i]))
        }
        out.flush()
        return mapping
    }

    /**
     * Closes the live file and rewrites it with the clock fit of the whole session.
     * Returns the mapping, or null if there is no file. If [diskError] is set, the file is there but not complete.
     */
    @Synchronized
    fun finishStreaming(): ClockMapping? {
        val disk = stream ?: return clockMapping()
        val used = disk.finish(mapping)
        stream = null
        diskError = disk.lastError
        return used
    }

    /** Flushes samples that are already queued, without ending the recording. */
    fun flushStreaming() {
        stream?.flush()
    }

    companion object {
        const val HEADER = "t_ms,ax,ay,az,gx,gy,gz,board_us"

        /** Milliseconds with three decimals. The same text as "%.3f", without its cost. */
        fun formatMs(ms: Double): String {
            val us = Math.round(abs(ms) * 1000)
            return (if (ms < 0 && us > 0) "-" else "") + us / 1000 + "." + (us % 1000).toString().padStart(3, '0')
        }

        /** One CSV row. Locale.ROOT so the decimal point is always "." whatever the phone language is. */
        fun formatRow(tMs: Double, s: ScaledSample, boardUs: Long): String =
            String.format(
                Locale.ROOT,
                "%s,%.4f,%.4f,%.4f,%.3f,%.3f,%.3f,%d\n",
                formatMs(tMs), s.ax, s.ay, s.az, s.gx, s.gy, s.gz, boardUs,
            )
    }
}
