package il.ac.huji.buzzer.record

import il.ac.huji.buzzer.ble.ScaledSample
import il.ac.huji.buzzer.sync.ClockMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class SensorDiskStreamTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val mapping = ClockMapping(offsetMs = 4_005.0, rate = 1.0, pingsUsed = 1, worstRoundTripMs = 10.0)

    private fun sample(n: Int) = ScaledSample(n.toDouble(), 0.0, 9.8, 1.0, 2.0, 3.0)

    private fun rows(file: File): List<String> =
        if (!file.exists()) emptyList() else file.readLines().filter { it.isNotBlank() }

    private fun waitUntil(timeoutMs: Long = 2_000, done: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (done()) return
            Thread.sleep(20)
        }
        assertTrue("condition not reached in ${timeoutMs} ms", done())
    }

    @Test
    fun writesHeaderOnStartBeforeAnySample() {
        val file = tmp.newFile("hand.csv")
        SensorDiskStream(file, flushEverySamples = 100, flushEveryMs = 10_000).use { stream ->
            stream.start()
            stream.flush()
            assertEquals(listOf(SensorRecording.HEADER), rows(file))
        }
    }

    @Test
    fun incrementalWritesAndSampleCountFlushDuringAnActiveRecording() {
        val file = tmp.newFile("hand.csv")
        val stream = SensorDiskStream(file, flushEverySamples = 3, flushEveryMs = 10_000)
        stream.start()
        stream.append(2_000_000, sample(1), mapping)
        stream.append(2_001_000, sample(2), mapping)
        // Still below the sample flush threshold: a crash now may lose the unflushed buffer.
        stream.append(2_002_000, sample(3), mapping)
        waitUntil { rows(file).size >= 4 }
        val lines = rows(file)
        assertEquals(SensorRecording.HEADER, lines[0])
        assertEquals(4, lines.size)
        assertEquals("2000000", lines[1].split(",")[7])
        assertEquals("2002000", lines[3].split(",")[7])
        assertFalse(stream.isClosed)
        stream.finish(mapping)
        assertTrue(stream.isClosed)
    }

    @Test
    fun periodicTimeFlushWritesWithoutWaitingForTheSampleThreshold() {
        val file = tmp.newFile("hand.csv")
        val now = AtomicLong(0)
        val stream = SensorDiskStream(
            file,
            flushEverySamples = 10_000,
            flushEveryMs = 50,
            nowMs = { now.get() },
        )
        stream.start()
        stream.append(1_000, sample(1), mapping)
        now.set(60)
        waitUntil { rows(file).size >= 2 }
        assertEquals("1000", rows(file)[1].split(",")[7])
        stream.finish(mapping)
    }

    @Test
    fun abruptStopWithoutFinishLeavesParseableRowsOnDisk() {
        val file = tmp.newFile("hand.csv")
        val stream = SensorDiskStream(file, flushEverySamples = 2, flushEveryMs = 10_000)
        stream.start()
        stream.append(2_000_000, sample(1), mapping)
        stream.append(2_001_000, sample(2), mapping)
        waitUntil { rows(file).size >= 3 }
        // Simulate a crash: do not call finish() or close().
        val lines = file.readLines()
        assertEquals(SensorRecording.HEADER, lines[0])
        assertEquals(8, lines[1].split(",").size)
        val tMs = lines[1].split(",")[0].toDouble()
        assertEquals(6_005.0, tMs, 1e-6)
        assertTrue(stream.isOpen)
    }

    @Test
    fun finishRewritesPhoneTimesWithTheFinalMappingAndClosesTheFile() {
        val file = tmp.newFile("hand.csv")
        val live = ClockMapping(offsetMs = 4_000.0, rate = 1.0, pingsUsed = 1, worstRoundTripMs = 10.0)
        val final = ClockMapping(offsetMs = 4_005.0, rate = 1.0, pingsUsed = 2, worstRoundTripMs = 8.0)
        val stream = SensorDiskStream(file, flushEverySamples = 1, flushEveryMs = 10_000)
        stream.start()
        // Out of order on purpose: finish must sort by board time, as writeCsv does.
        stream.append(2_002_000, sample(2), live)
        stream.append(2_000_000, sample(1), live)
        waitUntil { rows(file).size >= 3 }
        val mappingUsed = stream.finish(final)
        assertEquals(final, mappingUsed)
        assertTrue(stream.isClosed)
        val lines = file.readLines()
        assertEquals(SensorRecording.HEADER, lines[0])
        assertEquals(listOf("2000000", "2002000"), lines.drop(1).map { it.split(",")[7] })
        assertEquals(6_005.0, lines[1].split(",")[0].toDouble(), 1e-6)
        assertEquals(6_007.0, lines[2].split(",")[0].toDouble(), 1e-6)
        // The handle is closed: the file can be replaced.
        assertTrue(file.renameTo(File(file.parentFile, "closed.csv")))
    }

    @Test
    fun finishWithoutAMappingDeletesTheOfficialFile() {
        val file = tmp.newFile("hand.csv")
        val stream = SensorDiskStream(file, flushEverySamples = 1, flushEveryMs = 10_000)
        stream.start()
        stream.append(1_000, sample(1), mapping = null)
        waitUntil { file.exists() && file.readLines().size >= 2 }
        assertNull(stream.finish(null))
        assertFalse(file.exists())
        assertTrue(stream.isClosed)
    }

    @Test
    fun ioErrorsAreRecordedAndDoNotThrowToTheCaller() {
        val blocker = tmp.newFile("not-a-folder")
        val file = File(blocker, "hand.csv")
        val stream = SensorDiskStream(file, flushEverySamples = 1, flushEveryMs = 10_000)
        stream.start()
        stream.append(1_000, sample(1), mapping)
        stream.flush()
        assertNotNull(stream.lastError)
        stream.finish(mapping)
        assertTrue(stream.isClosed)
    }

    @Test
    fun writesTheSameRowsAsTheInMemoryRecording() {
        val rec = SensorRecording(il.ac.huji.buzzer.ble.SensorPoint.HAND)
        val decoder = il.ac.huji.buzzer.ble.SensorPacketDecoder
        rec.addPacket(decoder.decode(il.ac.huji.buzzer.ble.TestPackets.encode(seq = 0, t0Us = 2_000_000, n = 2, dtUs = 1_000)))
        rec.addPacket(decoder.decode(il.ac.huji.buzzer.ble.TestPackets.encode(seq = 1, t0Us = 2_002_000, n = 2, dtUs = 1_000)))
        rec.addPing(5_000.0, 5_010.0, 1_000_000)
        val expected = java.io.StringWriter().also { rec.writeCsv(it) }.toString()

        val file = tmp.newFile("hand.csv")
        val stream = SensorDiskStream(file, flushEverySamples = 1, flushEveryMs = 10_000)
        stream.start()
        val mapping = rec.clockMapping()
        val packets = listOf(
            decoder.decode(il.ac.huji.buzzer.ble.TestPackets.encode(seq = 0, t0Us = 2_000_000, n = 2, dtUs = 1_000)),
            decoder.decode(il.ac.huji.buzzer.ble.TestPackets.encode(seq = 1, t0Us = 2_002_000, n = 2, dtUs = 1_000)),
        )
        for (packet in packets) {
            val t0 = packet.t0Us
            for (i in packet.samples.indices) {
                stream.append(t0 + i.toLong() * packet.dtUs, packet.scaled(i), mapping)
            }
        }
        stream.finish(mapping)
        assertEquals(expected, file.readText())
    }

    @Test
    fun flushWaitsUntilQueuedSamplesReachTheDisk() {
        val file = tmp.newFile("hand.csv")
        val started = CountDownLatch(1)
        val stream = SensorDiskStream(file, flushEverySamples = 10_000, flushEveryMs = 10_000)
        stream.start()
        started.countDown()
        stream.append(5_000, sample(1), mapping)
        stream.flush()
        assertEquals(2, rows(file).size)
        stream.finish(mapping)
        assertTrue(started.await(1, TimeUnit.SECONDS))
    }

    /** Half an hour at 240 Hz. The end of a long recording once ran into a time limit, and the file was deleted. */
    @Test
    fun aLongRecordingIsWholeAfterTheStop() {
        val file = tmp.newFile("hand.csv")
        val stream = SensorDiskStream(file)
        val n = 30 * 60 * 240
        for (i in 0 until n) stream.append(i * 4_167L, sample(1), mapping)
        assertEquals(mapping, stream.finish(mapping))
        assertNull(stream.lastError)
        assertEquals(n + 1, file.useLines { it.count() })
        assertFalse(File(file.parentFile, "hand.csv.part").exists())
    }

    @Test
    fun ifTheNewTimesCannotBeWrittenTheRecordingStays() {
        val file = tmp.newFile("hand.csv")
        // A folder that is not empty is in the way of the new file.
        File(tmp.root, "hand.csv.part/x").mkdirs()
        val stream = SensorDiskStream(file)
        stream.append(2_000_000, sample(1), mapping)
        stream.append(2_001_000, sample(2), mapping)
        val later = mapping.copy(offsetMs = 4_010.0)
        assertEquals(later, stream.finish(later))
        assertNotNull(stream.lastError)
        assertEquals(3, rows(file).size)
        assertEquals("6005.000", rows(file)[1].substringBefore(','))
    }

    @Test
    fun samplesBeforeTheFirstPingGetAPhoneTimeToo() {
        val decoder = il.ac.huji.buzzer.ble.SensorPacketDecoder
        val rec = SensorRecording(il.ac.huji.buzzer.ble.SensorPoint.HAND)
        val file = tmp.newFile("hand.csv")
        rec.startStreaming(file)
        rec.addPacket(decoder.decode(il.ac.huji.buzzer.ble.TestPackets.encode(seq = 0, t0Us = 2_000_000, n = 2, dtUs = 1_000)))
        rec.flushStreaming()
        assertEquals(1, rows(file).size)
        rec.addPing(5_000.0, 5_010.0, 1_000_000)
        rec.flushStreaming()
        assertEquals(listOf("6005.000", "6006.000"), rows(file).drop(1).map { it.substringBefore(',') })
        assertNotNull(rec.finishStreaming())
        assertEquals(3, rows(file).size)
    }

    @Test
    fun millisecondsLookLikeTheFormatOfJava() {
        for (v in listOf(0.0, 0.0004, 0.9996, 1.5, 12.0456, 123_456_789.1239, -0.0001, -3.25, -1_000.0006)) {
            val java = String.format(java.util.Locale.ROOT, "%.3f", v)
            assertEquals(if (java == "-0.000") "0.000" else java, SensorRecording.formatMs(v))
        }
    }
}
