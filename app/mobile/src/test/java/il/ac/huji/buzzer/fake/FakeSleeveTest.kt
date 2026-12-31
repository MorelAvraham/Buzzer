package il.ac.huji.buzzer.fake

import il.ac.huji.buzzer.ble.AccelRange
import il.ac.huji.buzzer.ble.GyroRange
import il.ac.huji.buzzer.ble.PacketStats
import il.ac.huji.buzzer.ble.RawSample
import il.ac.huji.buzzer.ble.SensorPacketDecoder
import il.ac.huji.buzzer.ble.SensorPacketEncoder
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.ble.SleeveStatus
import il.ac.huji.buzzer.ble.TimePing
import il.ac.huji.buzzer.record.SensorRecording
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter

class FakeSleeveTest {

    @Test
    fun encoderAndDecoderAgree() {
        val samples = listOf(RawSample(1, -2, 3, -32768, 32767, 0), RawSample(5, 6, 7, 8, 9, 10))
        val bytes = SensorPacketEncoder.encode(
            65535, SensorPoint.UPPER_ARM, 0xFFFF_FFF0L, 2083, AccelRange.G16, GyroRange.DPS4000, samples,
        )
        val p = SensorPacketDecoder.decode(bytes)
        assertEquals(65535, p.seq)
        assertEquals(SensorPoint.UPPER_ARM, p.point)
        assertEquals(0xFFFF_FFF0L, p.t0Us)
        assertEquals(2083, p.dtUs)
        assertEquals(AccelRange.G16, p.accelRange)
        assertEquals(GyroRange.DPS4000, p.gyroRange)
        assertEquals(samples, p.samples)
    }

    @Test
    fun mtuLimitsSamplesPerPacket() {
        assertEquals(19, SensorPacketEncoder.maxSamplesForMtu(247))
        assertEquals(0, SensorPacketEncoder.maxSamplesForMtu(23)) // the default MTU is too small
        assertEquals(4, SensorPacketEncoder.maxSamplesForMtu(64))
    }

    @Test
    fun streamSendsEverySampleOnceWithoutGaps() {
        val stream = FakeStream(rateHz = 240, startBoardUs = 1_000_000)
        val stats = PacketStats()
        val times = ArrayList<Long>()
        var now = 1_000_000L
        repeat(500) { // 5 s in 10 ms steps
            now += 10_000
            for (bytes in stream.due(now, maxSamples = 19)) {
                val p = SensorPacketDecoder.decode(bytes)
                stats.add(p)
                for (i in p.samples.indices) times.add(p.sampleTimeUs(i))
            }
        }
        assertEquals(0, stats.lost)
        assertEquals(12, stream.batchSize(19))
        // Samples are evenly spaced, none twice.
        assertTrue(times.zipWithNext { a, b -> b - a }.all { it == stream.dtUs.toLong() })
        // About 5 s of 240 Hz, minus the last batch that is not full yet.
        assertTrue(times.size in 1188..1200)
    }

    @Test
    fun boardClockWrapsAndDriftsAsPlanned() {
        val clock = FakeBoardClock()
        val before = clock.boardUs(90_000_000) // 90 s
        val after = clock.boardUs(100_000_000) // 100 s
        assertTrue("wraps between 90 and 100 s", after < before)
        // 50 ppm fast: 100 s of phone time is 100.005 s of board time.
        assertEquals(100_005_000L, clock.unwrappedUs(100_000_000) - clock.unwrappedUs(0))
    }

    @Test
    fun motionHasAWristSnapEveryFourSeconds() {
        val m = FakeMotion()
        val dps = { tUs: Long -> m.sample(tUs).gz * 0.07 }
        assertEquals(800.0, dps(2_000_000), 10.0) // middle of the first period
        assertEquals(800.0, dps(6_000_000), 10.0)
        assertEquals(1_200.0, dps(22_000_000), 15.0) // every sixth is faster
        assertTrue(dps(0) < 20.0)
    }

    @Test
    fun parsesCommandsAndAnswersPings() {
        assertEquals(FakeCommand.Start(240), FakeCommand.parse(byteArrayOf(0x01, 0xF0.toByte(), 0x00)))
        assertEquals(FakeCommand.Stop, FakeCommand.parse(byteArrayOf(0x02)))
        assertEquals(
            FakeCommand.Vibrate(1, 300, 255),
            FakeCommand.parse(byteArrayOf(0x10, 0x01, 0x2C, 0x01, 0xFF.toByte())),
        )
        val ping = TimePing.encodeRequest(123_456L)
        assertEquals(FakeCommand.Ping(123_456L), FakeCommand.parse(ping))
        assertTrue(FakeCommand.parse(byteArrayOf(0x01)) is FakeCommand.Unknown)
        val reply = FakeCommand.pingReply(123_456L, 0x1_0000_0007L)
        assertEquals(TimePing.Reply(123_456L, 7L), TimePing.decodeReply(reply))
    }

    /**
     * The whole chain without Bluetooth: fake board, packets, pings with delay, the app's recording
     * and clock fit. The sample times in hand.csv must land on the phone clock even though the board
     * clock wraps and runs 50 ppm fast.
     */
    @Test
    fun recordingOfTheFakeSleeveLandsOnThePhoneClock() {
        val clock = FakeBoardClock()
        val startPhoneUs = 60_000_000L
        val stream = FakeStream(240, clock.unwrappedUs(startPhoneUs))
        val rec = SensorRecording(SensorPoint.HAND)
        var phoneUs = startPhoneUs
        while (phoneUs < startPhoneUs + 120_000_000) { // 2 minutes, across the wrap
            phoneUs += 10_000
            for (bytes in stream.due(clock.unwrappedUs(phoneUs), 19)) {
                rec.addPacket(SensorPacketDecoder.decode(bytes))
            }
            if (phoneUs % 1_000_000 == 0L) { // a ping every second, 8 ms each way
                val sendMs = phoneUs / 1000.0
                val boardAtBoard = clock.boardUs(phoneUs + 8_000)
                rec.addPing(sendMs, sendMs + 16, boardAtBoard)
            }
        }
        val out = StringWriter()
        val mapping = rec.writeCsv(out)!!
        val rows = out.toString().trim().lines().drop(1).map { it.split(",") }
        assertTrue(rows.size > 28_000)
        // board_us in the CSV is unwrapped. It must have passed 2^32, so the wrap really happened.
        assertTrue(rows.last()[7].toLong() > (1L shl 32))
        // Check that phone time = board time mapped back, against the true clock.
        for (r in rows.filterIndexed { i, _ -> i % 1000 == 0 }) {
            val tMs = r[0].toDouble()
            val truePhoneMs = (r[7].toLong() - 4_200_000_000L) / (1 + 50e-6) / 1000.0
            assertEquals(truePhoneMs, tMs, 0.5)
        }
        assertEquals(1.0 / (1 + 50e-6), mapping.rate, 1e-7)
    }

    @Test
    fun theReportOfTheFakeSleeveIsReadable() {
        val s = SleeveStatus.decode(fakeStatus(streamingHz = 240, packetsDropped = 70_000).encode())!!
        assertEquals(FAKE_FIRMWARE, s.firmware)
        assertEquals(emptyList<SensorPoint>(), s.missing)
        assertEquals(240, s.rateHz)
        assertEquals(65535, s.droppedTotal)
        assertEquals(0, SleeveStatus.decode(fakeStatus(null, 0).encode())!!.rateHz)
    }
}
