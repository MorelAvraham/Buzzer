package il.ac.huji.buzzer.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShotResultsTest {
    private val header = "shot,release_frame,release_t_ms,m_per_px,release_height_m,apex_height_m,made," +
        "release_angle_deg,sensor_samples,gyro_peak_dps,gyro_peak_t_ms,gyro_peak_minus_release_ms\n"

    private fun shot(n: Int, made: Boolean?, height: Double? = 2.0) = ShotResult(n, n * 1000.0, height, 3.9, 50.0, made, 700.0)

    @Test
    fun readsTheFileOfTheLaptopScript() {
        val shots = ShotsCsv.read(
            (header + "1,60,3000,0.004,2.283,3.93,1,50.8,61,865.7,3017,17\n2,150,6000,0.004,,,,,0,,,\n").reader().buffered(),
        )
        assertEquals(ShotResult(1, 3000.0, 2.283, 3.93, 50.8, true, 865.7), shots[0])
        assertEquals(ShotResult(2, 6000.0, null, null, null, null, null), shots[1])
    }

    @Test
    fun aShotIsNotComparedWithItself() {
        val shots = listOf(shot(1, true, 2.0), shot(2, false, 9.0), shot(3, true, 2.4), shot(4, null, 9.0))
        assertEquals(2.2, MadeAverage.of(shots)!!.releaseHeightM!!, 1e-9)
        val other = MadeAverage.of(shots, except = shots[0])!!
        assertEquals(1, other.shots)
        assertEquals(2.4, other.releaseHeightM!!, 1e-9)
    }

    @Test
    fun noMadeShotsGiveNoReference() {
        assertNull(MadeAverage.of(listOf(shot(1, false), shot(2, null))))
        assertNull(MadeAverage.of(listOf(shot(1, true)), except = shot(1, true)))
    }

    @Test
    fun fewMadeShotsAreNotEnough() {
        assertFalse(MadeAverage.of(List(4) { shot(it, true) })!!.enough)
        assertTrue(MadeAverage.of(List(5) { shot(it, true) })!!.enough)
    }

    @Test
    fun missingValuesAreLeftOutOfTheAverage() {
        assertEquals(2.1, MadeAverage.of(listOf(shot(1, true, null), shot(2, true, 2.1)))!!.releaseHeightM!!, 1e-9)
    }
}
