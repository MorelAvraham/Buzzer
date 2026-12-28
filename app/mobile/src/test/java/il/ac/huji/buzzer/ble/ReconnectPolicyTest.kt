package il.ac.huji.buzzer.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reconnect and backoff rules, without a radio. */
class ReconnectPolicyTest {
    @Test
    fun idleConnectGivesUpAfterTheUsualTries() {
        val p = ReconnectPolicy()
        assertTrue(p.shouldRetry(retriesSoFar = 0, sessionHold = false))
        assertTrue(p.shouldRetry(retriesSoFar = 2, sessionHold = false))
        assertFalse(p.shouldRetry(retriesSoFar = 3, sessionHold = false))
    }

    @Test
    fun aRecordingKeepsTryingAfterTheUsualLimit() {
        val p = ReconnectPolicy()
        assertTrue(p.shouldRetry(retriesSoFar = 3, sessionHold = true))
        assertTrue(p.shouldRetry(retriesSoFar = 20, sessionHold = true))
    }

    @Test
    fun backoffDoublesThenCaps() {
        val p = ReconnectPolicy()
        assertEquals(1_000L, p.delayMs(1))
        assertEquals(2_000L, p.delayMs(2))
        assertEquals(4_000L, p.delayMs(3))
        assertEquals(8_000L, p.delayMs(4))
        assertEquals(8_000L, p.delayMs(12))
    }

    @Test
    fun gatt133WaitsABitLongerThanANormalDrop() {
        val p = ReconnectPolicy()
        assertTrue(p.delayMs(1, status = 133) > p.delayMs(1, status = 8))
        assertEquals(p.delayMs(1), p.delayMs(1, status = 8))
    }
}
