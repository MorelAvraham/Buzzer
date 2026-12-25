package il.ac.huji.buzzer.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HandSignalTest {
    private fun read(text: String) = HandCsv.read(text.reader().buffered())

    @Test
    fun readsColumnsByNameAndSkipsBrokenRows() {
        val s = read("gz,t_ms,gx,gy,extra\n0,1000,3,4,9\n0,x,3,4,9\n12,1010,3,4,9\n1,1020\n")
        assertEquals(listOf(1000.0, 1010.0), s.tMs.toList())
        assertEquals(listOf(5f, 13f), s.speed.toList())
        assertEquals(0.01, s.durationS, 1e-9)
    }

    @Test
    fun saysWhichColumnIsMissing() {
        val e = assertThrows(IllegalArgumentException::class.java) { read("t_ms,gx,gy\n1,2,3\n") }
        assertEquals("the file has no column \"gz\"", e.message)
    }

    @Test
    fun emptyFileHasNoSignal() {
        val s = read("t_ms,gx,gy,gz\n")
        assertEquals(0, s.size)
        assertEquals(0f, s.peak)
        assertEquals(List(4) { 0f }, s.buckets(4).toList())
    }

    @Test
    fun bucketsKeepAPeakOfOneSample() {
        val s = HandSignal(DoubleArray(1000) { it.toDouble() }, FloatArray(1000) { if (it == 501) 900f else 10f })
        val b = s.buckets(10)
        assertEquals(900f, b[5])
        assertEquals(9, b.count { it == 10f })
    }

    @Test
    fun windowKeepsOnlyTheAskedTime() {
        val s = HandSignal(doubleArrayOf(0.0, 10.0, 20.0, 30.0), floatArrayOf(1f, 2f, 3f, 4f)).window(10.0, 20.0)
        assertEquals(listOf(2f, 3f), s.speed.toList())
    }

    @Test
    fun twoSnapsAreFoundAtTheirPeaks() {
        val speed = FloatArray(400) { 20f }
        speed[100] = 400f; speed[101] = 800f; speed[102] = 500f
        speed[300] = 350f
        val snaps = SnapDetector.find(HandSignal(DoubleArray(400) { it * 10.0 }, speed))
        assertEquals(listOf(Snap(1010.0, 800f), Snap(3000.0, 350f)), snaps)
    }

    @Test
    fun twoPeaksCloseTogetherAreOneSnap() {
        val speed = FloatArray(200) { 0f }
        speed[50] = 400f; speed[90] = 600f
        assertEquals(1, SnapDetector.find(HandSignal(DoubleArray(200) { it * 10.0 }, speed)).size)
    }
}
