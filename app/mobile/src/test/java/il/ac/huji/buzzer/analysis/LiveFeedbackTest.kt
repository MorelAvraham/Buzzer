package il.ac.huji.buzzer.analysis

import il.ac.huji.buzzer.ble.AccelRange
import il.ac.huji.buzzer.ble.GyroRange
import il.ac.huji.buzzer.ble.RawSample
import il.ac.huji.buzzer.ble.SensorPacket
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.sync.ClockMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter
import java.util.Random
import kotlin.math.exp
import kotlin.math.roundToInt

/** The comparison during a session, on made up movement. The phone clock is the board clock here. */
class LiveFeedbackTest {
    private val live = LiveFeedback()
    private var seq = 0

    /** Sends the time from [fromS] to [toS] as packets of 12 samples, with one snap in the middle for each point. */
    private fun play(fromS: Double, toS: Double, speeds: Map<SensorPoint, Double>, offsetUs: Long = 0): List<LiveShot> {
        val out = ArrayList<LiveShot>()
        val middle = (fromS + toS) / 2
        val dt = 4167
        var t0 = (fromS * 1e6).toLong()
        while (t0 < toS * 1e6) {
            for ((point, dps) in speeds) {
                val samples = List(12) {
                    val s = (t0 + it * dt) / 1e6 - middle
                    RawSample(0, 0, 0, 0, 0, (dps * exp(-0.5 * (s / 0.04) * (s / 0.04)) / 0.07).roundToInt().toShort())
                }
                val board = (t0 + offsetUs) and 0xFFFF_FFFFL
                val packet = SensorPacket(1, point, seq++ and 0xFFFF, board, dt, AccelRange.G8, GyroRange.DPS2000, samples)
                live.onPacket(packet, (t0 + 12 * dt) / 1000.0)?.let(out::add)
            }
            t0 += 12L * dt
        }
        return out
    }

    private fun shot(i: Int, hand: Double, forearm: Double? = null) =
        play(i * 4.0, i * 4.0 + 4, listOfNotNull(forearm?.let { SensorPoint.FOREARM to it }, SensorPoint.HAND to hand).toMap()).single()

    private fun usual(n: Int, forearm: Double? = null) = repeat(n) {
        val s = shot(it, 800.0 + 5 * it, forearm?.plus(3 * it))
        assertNull(s.difference)
        assertTrue(live.mark(true, s.decidedMs + 1_500))
    }

    @Test
    fun findsEachSnapOnceAndSoon() {
        val s = shot(0, 800.0)
        assertEquals(2_000_000.0, s.peakUs.toDouble(), 5_000.0)
        assertEquals(800f, s.speeds.getValue(SensorPoint.HAND), 5f)
        // The wait to be sure and one packet.
        assertTrue(s.decidedMs - s.peakUs / 1000.0 in 120.0..180.0)
        assertTrue(play(4.0, 8.0, mapOf(SensorPoint.HAND to 200.0)).isEmpty())
    }

    @Test
    fun saysNothingBeforeThereAreTenMadeShots() {
        usual(9)
        assertNull(shot(9, 1_500.0).difference)
    }

    @Test
    fun saysWhichPointMovedDifferently() {
        usual(10, forearm = 400.0)
        assertNull(shot(10, 820.0, 410.0).difference)
        assertEquals(Difference(SensorPoint.HAND, faster = true), shot(11, 1_100.0, 410.0).difference)
        assertEquals(Difference(SensorPoint.FOREARM, faster = false), shot(12, 820.0, 200.0).difference)
    }

    /** Shots that only differ by chance. The rule has to stay quiet for most of them, also with three points. */
    @Test
    fun rarelyNamesAPointInOrdinaryShots() {
        val random = Random(1)
        fun ordinary(i: Int): LiveShot {
            val speeds = SensorPoint.entries.associateWith { (1_000 + 100 * random.nextGaussian()).toFloat() }
            return LiveShot(i, 0, 0.0, speeds, 0, null, made = true)
        }
        val rounds = 20_000
        val named = (1..rounds).count {
            LiveFeedback.compare(ordinary(0).speeds, List(LiveFeedback.MIN_MADE, ::ordinary)) != null
        }
        assertEquals(0.055, named.toDouble() / rounds, 0.015)
    }

    @Test
    fun missedAndUnmarkedShotsAreNotTheReference() {
        usual(10)
        repeat(5) { live.mark(false, shot(10 + it, 1_400.0).decidedMs) }
        shot(15, 1_400.0)
        val s = shot(16, 1_400.0)
        assertEquals(10, s.comparedWith)
        assertEquals(Difference(SensorPoint.HAND, faster = true), s.difference)
    }

    @Test
    fun aMarkBelongsToOneShotOnly() {
        assertFalse(live.mark(true, 0.0))
        val s = shot(0, 800.0)
        assertFalse(live.mark(true, s.decidedMs + LiveFeedback.MARK_MS + 1))
        assertTrue(live.mark(true, s.decidedMs + 1_000))
        assertFalse(live.mark(false, s.decidedMs + 2_000))
        assertEquals(1, live.madeShots)
        live.undoMark()
        assertEquals(0, live.madeShots)
    }

    @Test
    fun worksWhenTheBoardClockStartsAgain() {
        // The board counter passes 2^32 during the second shot.
        val offset = (1L shl 32) - 6_000_000
        val found = play(0.0, 4.0, mapOf(SensorPoint.HAND to 800.0), offset) + play(4.0, 8.0, mapOf(SensorPoint.HAND to 800.0), offset)
        assertEquals(2, found.size)
        assertEquals(4_000_000.0, (found[1].peakUs - found[0].peakUs).toDouble(), 10_000.0)
    }

    @Test
    fun writesOneRowForEachShot() {
        usual(10)
        val s = shot(10, 1_200.0)
        val out = StringWriter()
        live.writeCsv(out, ClockMapping(0.0, 1.0, 1, 0.0), setOf(s.number))
        val rows = out.toString().trim().lines()
        assertEquals(LiveFeedback.HEADER, rows[0])
        assertEquals(12, rows.size)
        assertTrue(rows.all { it.count { c -> c == ',' } == 10 })
        assertTrue(rows[1].endsWith(",,,1,0,,,0"))
        assertTrue(rows[11].endsWith(",,,,10,hand,faster,1"))
    }
}
