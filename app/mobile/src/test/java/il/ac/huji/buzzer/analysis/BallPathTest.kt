package il.ac.huji.buzzer.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BallPathTest {
    // 305 pixels between the rim and the floor, so one pixel is 1 cm.
    private fun frame(t: Double, x: Double?, y: Double?) = BallFrame(t, x, y, rimX = 520.0, rimY = 100.0, floorY = 405.0)

    @Test
    fun turnsPixelsIntoMetresFromTheRimHeight() {
        val path = BallPath.of(listOf(frame(0.0, 50.0, 300.0), frame(100.0, 100.0, 205.0), frame(133.0, 200.0, 105.0)), 100.0)!!
        assertEquals(2, path.points.size)
        assertEquals(0.0, path.points[0].x, 1e-9)
        assertEquals(2.0, path.points[0].y, 1e-9)
        assertEquals(1.0, path.points[1].x, 1e-9)
        assertEquals(3.0, path.points[1].y, 1e-9)
        assertEquals(4.2, path.rimX, 1e-9)
    }

    @Test
    fun goesOnAfterAShortHoleAndStopsAtALongOne() {
        val start = listOf(frame(0.0, 100.0, 205.0), frame(33.0, 120.0, 180.0), frame(67.0, null, null), frame(100.0, 160.0, 150.0))
        assertEquals(3, BallPath.of(start, 0.0)!!.points.size)
        assertEquals(3, BallPath.of(start + frame(500.0, 300.0, 100.0), 0.0)!!.points.size)
    }

    @Test
    fun aShotFromTheRightIsDrawnTheSameWay() {
        val fromRight = listOf(frame(0.0, 940.0, 205.0), frame(200.0, 740.0, 100.0), frame(400.0, 640.0, 60.0))
        val path = BallPath.of(fromRight, 0.0)!!
        assertEquals(4.2, path.rimX, 1e-9)
        for ((want, point) in listOf(0.0, 2.0, 3.0).zip(path.points)) assertEquals(want, point.x, 1e-9)
        assertEquals(3, path.points.size)
    }

    @Test
    fun leavesOutTheBallOnTheFloorAfterTheShot() {
        val frames = listOf(frame(0.0, 100.0, 205.0), frame(200.0, 300.0, 100.0), frame(400.0, 520.0, 300.0))
        assertEquals(2, BallPath.of(frames, 0.0)!!.points.size)
    }

    @Test
    fun noBallAtTheReleaseGivesNoPath() {
        assertNull(BallPath.of(listOf(frame(0.0, null, null)), 0.0))
        assertNull(BallPath.of(emptyList(), 0.0))
    }

    @Test
    fun readsFramesWithAndWithoutABall() {
        val csv = "frame,t_ms,ball_x_px,ball_y_px,ball_in_hand,ball_in_rim,rim_x_px,rim_y_px,floor_y_px\n" +
            "0,1000,,,0,0,1464.1,299.9,1000.6\n1,1033,10.5,20,1,0,1464,299.5,1000.4\n"
        val frames = FramesCsv.read(csv.reader().buffered())
        assertNull(frames[0].ballX)
        assertEquals(BallFrame(1033.0, 10.5, 20.0, 1464.0, 299.5, 1000.4), frames[1])
    }
}
