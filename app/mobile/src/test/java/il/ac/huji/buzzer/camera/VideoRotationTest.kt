package il.ac.huji.buzzer.camera

import android.view.Surface
import androidx.camera.video.VideoRecordEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRotationTest {
    @Test
    fun followsThePhoneThroughAFullTurn() {
        var r = Surface.ROTATION_0
        val seen = mutableListOf(r)
        for (degrees in 0 until 360 step 5) {
            val next = VideoRotation.of(degrees, r)
            if (next != r) seen.add(next)
            r = next
        }
        // Turned clockwise, the picture has to turn the other way to stay upright.
        assertEquals(
            listOf(Surface.ROTATION_0, Surface.ROTATION_270, Surface.ROTATION_180, Surface.ROTATION_90, Surface.ROTATION_0),
            seen,
        )
    }

    @Test
    fun doesNotFlipBackAndForthAtTheBorder() {
        // 45 degrees is the border between upright and on its side.
        assertEquals(Surface.ROTATION_0, VideoRotation.of(50, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_270, VideoRotation.of(40, Surface.ROTATION_270))
        assertEquals(Surface.ROTATION_270, VideoRotation.of(61, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_0, VideoRotation.of(29, Surface.ROTATION_270))
        assertEquals(Surface.ROTATION_0, VideoRotation.of(350, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_90, VideoRotation.of(270, Surface.ROTATION_0))
    }

    @Test
    fun aPhoneLyingFlatKeepsItsDirection() {
        for (r in listOf(Surface.ROTATION_0, Surface.ROTATION_90, Surface.ROTATION_180, Surface.ROTATION_270)) {
            assertEquals(r, VideoRotation.of(-1, r))
        }
    }

    @Test
    fun knowsWhenThePhoneIsOnItsSide() {
        assertTrue(VideoRotation.onItsSide(Surface.ROTATION_90))
        assertTrue(VideoRotation.onItsSide(Surface.ROTATION_270))
        assertFalse(VideoRotation.onItsSide(Surface.ROTATION_0))
        assertFalse(VideoRotation.onItsSide(Surface.ROTATION_180))
    }

    @Test
    fun saysWhyARecordingEndedByItself() {
        assertNull(VideoRecorder.endMessage(VideoRecordEvent.Finalize.ERROR_NONE, null))
        assertEquals(VideoRecorder.CAMERA_STOPPED, VideoRecorder.endMessage(VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE, null))
        assertTrue(VideoRecorder.endMessage(VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE, null)!!.contains("ran out of space"))
        assertTrue(VideoRecorder.endMessage(VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA, null)!!.contains("too short"))
        // A code this version does not know still gives a sentence, with the code in it.
        assertTrue(VideoRecorder.endMessage(77, "boom")!!.contains("code 77, boom"))
    }
}
