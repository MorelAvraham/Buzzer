package il.ac.huji.buzzer.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter
import kotlin.random.Random

class FrameTimesTest {
    private val period = 16_666_667L // 60 fps

    /** Camera reports for [n] frames at 60 fps with a little jitter, starting at [startNs]. */
    private fun captures(n: Int, startNs: Long = 5_000_000_000L, seed: Int = 3): List<Long> {
        val rnd = Random(seed)
        return List(n) { startNs + it * period + rnd.nextLong(-200_000, 200_000) }
    }

    @Test
    fun matchesEveryFrameWhenTheVideoStartsLate() {
        val caps = captures(300)
        // The recording started at report 12. The file times start at 0.
        val video = caps.drop(12).map { (it - caps[12]) / 1000 }
        val result = FrameTimes.align(caps, video).frames
        assertEquals(video.size, result.size)
        assertTrue(result.all { it.matched })
        assertEquals(caps[12], result[0].sensorTsNs)
        assertEquals(caps[299], result.last().sensorTsNs)
    }

    @Test
    fun keepsOneRowPerVideoFrameWhenTheEncoderDropsFrames() {
        val caps = captures(200)
        val kept = caps.drop(5).filterIndexed { i, _ -> i % 10 != 7 } // every tenth frame dropped
        val video = kept.map { (it - kept[0]) / 1000 }
        val result = FrameTimes.align(caps, video).frames
        assertEquals(kept.size, result.size)
        assertTrue(result.all { it.matched })
        for ((k, f) in result.withIndex()) assertEquals(kept[k], f.sensorTsNs)
    }

    @Test
    fun marksFramesWithNoReport() {
        val caps = captures(100)
        // The callback stopped early: the last 20 video frames have no report.
        val all = captures(120)
        val video = all.map { (it - all[0]) / 1000 }
        val result = FrameTimes.align(caps, video).frames
        assertEquals(120, result.size)
        assertTrue(result.take(100).all { it.matched })
        assertFalse(result.last().matched)
        // An unmatched frame still gets a time from the video file, close to the true one.
        assertEquals(all.last().toDouble(), result.last().sensorTsNs.toDouble(), 1_000_000.0)
    }

    @Test
    fun noReportsGivesTimesFromTheFileOnly() {
        val result = FrameTimes.align(emptyList(), listOf(0L, 33_333L, 66_667L)).frames
        assertEquals(3, result.size)
        assertFalse(result[0].matched)
        assertEquals(66_667_000L, result[2].sensorTsNs)
    }

    @Test
    fun offsetIsZeroForRealtimeAndTheSmallestDelayOtherwise() {
        val frames = listOf(
            CapturedFrame(1_000, 9_000_000),
            CapturedFrame(2_000, 7_002_000),
            CapturedFrame(3_000, 8_003_000),
        )
        assertEquals(0L, FrameTimes.clockOffsetNs(frames, realtimeSource = true))
        assertEquals(7_000_000L, FrameTimes.clockOffsetNs(frames, realtimeSource = false))
    }

    @Test
    fun writesCsvOnThePhoneClock() {
        val out = StringWriter()
        FrameTimes.writeCsv(
            out,
            listOf(VideoFrameTime(0, 1_000_000_000, true), VideoFrameTime(1, 1_016_666_667, false)),
            offsetNs = 2_000_000,
        )
        val lines = out.toString().trim().lines()
        assertEquals(FrameTimes.HEADER, lines[0])
        assertEquals("0,1002.000,1000000000,1", lines[1])
        assertEquals("1,1018.667,1016666667,0", lines[2])
    }

    @Test
    fun measuresTheRealFrameRate() {
        // Asked for 120 fps, but the phone delivered 100 fps with two dropped frames.
        val ts = (0 until 300).filter { it != 50 && it != 51 && it != 200 }.map { it * 10_000_000L }
        val frames = ts.mapIndexed { k, t -> VideoFrameTime(k, t, true) }
        assertEquals(100.0, FrameTimes.measuredFps(frames)!!, 0.01)
        assertEquals(2, FrameTimes.longGaps(frames))
    }

    @Test
    fun noFrameRateFromOneFrame() {
        assertEquals(null, FrameTimes.measuredFps(listOf(VideoFrameTime(0, 0, true))))
        assertEquals(0, FrameTimes.longGaps(emptyList()))
    }

    /** Reports of a camera that is as regular as a real one: a few microseconds of jitter. */
    private fun regular(n: Int, p: Long = 33_333_333L) =
        Random(1).let { rnd -> List(n) { 900_000_000_000L + it * p + rnd.nextLong(-3_000, 3_000) } }

    /** What the file says about [frames]: from 0, rounded to 1/90000 s. */
    private fun filePts(frames: List<Long>) = frames.map { (it - frames[0]) / 1000 * 90 / 1000 * 1000 / 90 }

    private fun exposed(caps: List<Long>, ns: Long) = caps.associateWith { ns }

    /**
     * The first video test on a phone (Samsung SM-F966U1, 26 December 2026) had 685 reports and 676 frames, and
     * only 287 were matched. A real camera is so regular that every start fits the first frames equally well.
     */
    @Test
    fun aVeryRegularCameraIsMatchedFromTheRightFrame() {
        val caps = regular(685)
        val stop = caps[681] + 25_000_000
        val r = FrameTimes.align(caps, filePts(caps.subList(6, 682)), stop, exposed(caps, 10_000_000))
        assertEquals(676, r.frames.count { it.matched })
        assertEquals(caps.subList(6, 682), r.frames.map { it.sensorTsNs })
        assertTrue(r.startSure)
    }

    @Test
    fun aStopDuringTheExposureOfTheLastFrameIsNotSure() {
        val caps = regular(400)
        // The stop came 4 ms after frame 390 started, and it was exposed for 10 ms.
        val r = FrameTimes.align(caps, filePts(caps.subList(5, 391)), caps[390] + 4_000_000, exposed(caps, 10_000_000))
        assertEquals(386, r.frames.count { it.matched })
        assertFalse(r.startSure)
        // Wrong by one frame at the most.
        assertTrue(kotlin.math.abs(r.frames.last().sensorTsNs - caps[390]) < 34_000_000)
    }

    @Test
    fun withoutAStopMomentARegularCameraIsNotSure() {
        val caps = regular(300)
        val r = FrameTimes.align(caps, filePts(caps.subList(4, 296)))
        assertEquals(292, r.frames.count { it.matched })
        assertFalse(r.startSure)
    }

    @Test
    fun droppedFramesDoNotMoveTheRest() {
        val caps = regular(685)
        val kept = caps.subList(6, 682).filterIndexed { i, _ -> i !in setOf(100, 101, 350) }
        val r = FrameTimes.align(caps, filePts(kept), caps[681] + 25_000_000, exposed(caps, 8_000_000))
        assertEquals(kept, r.frames.map { it.sensorTsNs })
        assertEquals(2, FrameTimes.longGaps(r.frames))
    }

    @Test
    fun theVideoMayBeStampedAtTheEndOfAnExposureThatChanges() {
        val caps = regular(900)
        // It gets darker: the exposure grows from 5 to 30 ms, and the file times move with it.
        val exposure = caps.withIndex().associate { (i, t) -> t to 5_000_000L + i * 25_000_000L / 900 }
        val stamped = caps.map { it + exposure.getValue(it) }
        val stop = stamped[890] + 2_000_000
        val r = FrameTimes.align(caps, filePts(stamped.subList(7, 891)), stop, exposure)
        assertEquals(884, r.frames.count { it.matched })
        assertTrue(kotlin.math.abs(r.frames.first().sensorTsNs - caps[7]) < 34_000_000)
    }

    @Test
    fun tenMinutesAt120FramesPerSecondAreQuick() {
        val caps = regular(72_000, 8_333_333L)
        val start = System.nanoTime()
        val r = FrameTimes.align(caps, filePts(caps.subList(20, 71_990)), caps[71_989] + 5_000_000, exposed(caps, 2_000_000))
        assertTrue("took ${(System.nanoTime() - start) / 1_000_000} ms", System.nanoTime() - start < 5_000_000_000)
        assertEquals(caps[20], r.frames.first().sensorTsNs)
        assertTrue(r.startSure)
    }

    @Test
    fun aVideoWithFewMatchedFramesComesWithAWarning() {
        val file = java.io.File("video.mp4")
        val csv = java.io.File("frametimes.csv")
        val bad = VideoResult(file, csv, 676, 287, 685, "REALTIME", null)
        assertTrue(bad.timeWarning!!.startsWith("Only 287 of 676 frames"))
        assertEquals(null, bad.copy(matchedFrames = 676).timeWarning)
        assertTrue(bad.copy(matchedFrames = 676, startSure = false).timeWarning!!.contains("one frame"))
        assertEquals(null, bad.copy(videoFrames = 0, matchedFrames = 0).timeWarning)
    }
}
