package il.ac.huji.buzzer.ble

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LiveTraceTest {
    /** Ten samples, 2.5 ms apart, that all turn at [dps] around one axis (70 mdps per step at 2000 dps). */
    private fun packet(t0Us: Long, dps: Int, point: SensorPoint = SensorPoint.HAND): SensorPacket {
        val raw = TestPackets.encode(point = point, t0Us = t0Us, dtUs = 2_500, n = 10)
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 10) {
            for (axis in 0 until 6) buf.putShort(12 + 12 * i + 2 * axis, 0)
            buf.putShort(12 + 12 * i + 6, (dps * 1000 / 70).toShort())
        }
        return SensorPacketDecoder.decode(raw)
    }

    @Test
    fun startsEmpty() = assertEquals(LiveSignal(), LiveTrace().signal())

    @Test
    fun showsTheNewestDataOnTheRight() {
        val t = LiveTrace()
        t.add(packet(1_000_000, 100))
        t.add(packet(1_025_000, 500))
        val s = t.signal()
        assertEquals(LiveTrace.BINS, s.bins.size)
        assertEquals(listOf(0f, 100f, 500f), s.bins.takeLast(3).map { Math.round(it / 10) * 10f })
        assertEquals(500f, s.now, 1f)
        assertEquals(500f, s.peak, 1f)
    }

    @Test
    fun lostPacketsLeaveAGap() {
        val t = LiveTrace()
        t.add(packet(0, 200))
        t.add(packet(100_000, 200))
        assertEquals(listOf(true, false, false, false, true), t.signal().bins.takeLast(5).map { it > 0 })
    }

    @Test
    fun goesOnWhenTheBoardClockStartsAgain() {
        val t = LiveTrace()
        t.add(packet(0xFFFF_FFFFL - 24_999, 200))
        t.add(packet(0, 300))
        assertEquals(listOf(false, true, true), t.signal().bins.takeLast(3).map { it > 0 })
    }

    @Test
    fun ignoresLatePacketsAndOtherSensors() {
        val t = LiveTrace()
        t.add(packet(50_000, 200))
        t.add(packet(25_000, 900))
        t.add(packet(75_000, 900, SensorPoint.FOREARM))
        assertEquals(200f, t.signal().peak, 1f)
    }

    @Test
    fun countsOneSnapPerFastTurn() {
        val t = LiveTrace()
        for (i in 0 until 120) t.add(packet(i * 25_000L, if (i == 10 || i == 11 || i == 80) 700 else 20))
        assertEquals(2, t.signal().snaps)
        t.reset()
        assertEquals(LiveSignal(), t.signal())
    }

    @Test
    fun aLongPauseClearsTheGraph() {
        val t = LiveTrace()
        t.add(packet(0, 700))
        t.add(packet(60_000_000, 100))
        assertEquals(1, t.signal().bins.count { it > 0 })
    }
}
