package il.ac.huji.buzzer.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ClockFitCheckTest {
    private fun simulatePings(
        startMs: Double,
        rate: Double,
        count: Int,
        everyMs: Double,
        delayMs: Double = 8.0,
        seed: Int = 1,
    ): List<Ping> {
        val rnd = Random(seed)
        return List(count) { i ->
            val send = 10_000.0 + i * everyMs
            val up = delayMs + rnd.nextDouble() * 4.0
            val down = delayMs + rnd.nextDouble() * 4.0
            val boardMs = (send + up - startMs) * rate
            Ping(send, send + up + down, (boardMs * 1000).toLong())
        }
    }

    @Test
    fun tooFewPingsFail() {
        val report = ClockFitCheck.evaluate(simulatePings(3_000.0, 1.0, count = 2, everyMs = 1_000.0))
        assertFalse(report.passed)
        assertTrue(report.reasons.any { it.contains("ping", ignoreCase = true) })
    }

    @Test
    fun aSteadyClockWithShortRoundTripsPasses() {
        val report = ClockFitCheck.evaluate(simulatePings(3_000.0, 1.00005, count = 8, everyMs = 1_000.0))
        assertTrue(report.reasons.joinToString(), report.passed)
        assertTrue(report.pingsUsed >= ClockFitCheck.MIN_PINGS)
        assertTrue(report.rmsResidualMs!! < ClockFitCheck.MAX_RMS_MS)
    }

    @Test
    fun longRoundTripsFail() {
        val pings = List(8) { i ->
            val send = 10_000.0 + i * 1_000.0
            Ping(send, send + 200.0, ((send - 3_000.0) * 1000).toLong())
        }
        val report = ClockFitCheck.evaluate(pings)
        assertFalse(report.passed)
        assertTrue(report.reasons.any { it.contains("round trip", ignoreCase = true) })
    }

    @Test
    fun aClockThatDriftsTooFarFails() {
        // 2 % fast is far more than a crystal. The fit can follow it, but the check must refuse it.
        val report = ClockFitCheck.evaluate(simulatePings(3_000.0, 1.02, count = 10, everyMs = 1_000.0, delayMs = 4.0))
        assertFalse(report.passed)
        assertTrue(report.reasons.any { it.contains("drift", ignoreCase = true) || it.contains("rate", ignoreCase = true) })
    }

    @Test
    fun emptyPingsFail() {
        val report = ClockFitCheck.evaluate(emptyList())
        assertFalse(report.passed)
    }
}
