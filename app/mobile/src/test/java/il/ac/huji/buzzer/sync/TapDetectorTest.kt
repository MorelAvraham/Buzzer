package il.ac.huji.buzzer.sync

import il.ac.huji.buzzer.ble.ScaledSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class TapDetectorTest {
    private fun still(ax: Double = 0.0, ay: Double = 0.0, az: Double = 9.8) =
        ScaledSample(ax, ay, az, 0.0, 0.0, 0.0)

    private fun tap() = ScaledSample(0.0, 0.0, 28.0, 0.0, 0.0, 0.0)

    @Test
    fun stillHandIsNotATap() {
        val d = TapDetector()
        repeat(40) { i -> assertFalse(d.add(still(az = 9.8 + 0.1 * sin(i.toDouble())), i * 4.0)) }
        assertEquals(0, d.taps)
    }

    @Test
    fun aSpikeCountsAsOneTap() {
        val d = TapDetector()
        repeat(10) { d.add(still(), it * 4.0) }
        assertTrue(d.add(tap(), 50.0))
        // The same spike lasting a few samples is still one tap.
        assertFalse(d.add(tap(), 54.0))
        assertFalse(d.add(still(), 80.0))
        assertEquals(1, d.taps)
    }

    @Test
    fun threeTapsAreCountedApart() {
        val d = TapDetector()
        var t = 0.0
        repeat(3) {
            repeat(8) { d.add(still(), t); t += 4.0 }
            d.add(tap(), t); t += 4.0
            d.add(still(), t); t += TapDetector.MIN_GAP_MS
        }
        assertEquals(3, d.taps)
        assertTrue(d.enough)
    }
}
