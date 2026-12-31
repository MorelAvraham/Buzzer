package il.ac.huji.buzzer.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShotClipTest {
    /** A video of one minute that started when the phone clock said 100 s. */
    private val video = VideoSpan(100_000.0, 160_000.0)

    @Test
    fun aShotInTheMiddleGetsTimeBeforeAndAfterTheRelease() {
        assertEquals(ShotClip(8_500, 12_500, 10_000), ShotClip.of(110_000.2, video))
    }

    @Test
    fun theClipStaysInsideTheVideo() {
        assertEquals(ShotClip(0, 3_000, 500), ShotClip.of(100_500.0, video))
        assertEquals(ShotClip(58_000, 60_000, 59_500), ShotClip.of(159_500.0, video))
    }

    @Test
    fun aReleaseOutsideTheVideoHasNoClip() {
        assertNull(ShotClip.of(99_999.0, video))
        assertNull(ShotClip.of(160_001.0, video))
    }

    @Test
    fun readsTheFirstAndTheLastFrameTime() {
        val text = "frame,t_ms,sensor_ts_ns,matched\n0,100000.000,1,1\n1,100033.400,2,1\n2,,3,0\n3,100100.200,4,1\n"
        assertEquals(VideoSpan(100_000.0, 100_100.2), FrameTimesCsv.span(text.reader().buffered()))
    }

    @Test
    fun aFileWithoutTwoFramesHasNoSpan() {
        assertNull(FrameTimesCsv.span("frame,t_ms,sensor_ts_ns,matched\n0,5.0,1,1\n".reader().buffered()))
        assertNull(FrameTimesCsv.span("frame,t_ms,sensor_ts_ns,matched\n".reader().buffered()))
    }
}
