package il.ac.huji.buzzer.camera

import android.view.Surface
import kotlin.math.abs

/**
 * Which way up a video should be saved, from the way the phone is held.
 *
 * The screen cannot be trusted for this: with rotation locked it stays upright while the phone lies on
 * its side on the tripod. So the direction comes from the orientation sensor of the phone.
 */
object VideoRotation {
    /** Degrees past the border between two directions before the direction changes. Stops flipping back and forth. */
    const val HOLD = 15

    /**
     * [degrees] is what OrientationEventListener reports: 0 upright, 90 turned a quarter clockwise,
     * and a negative value when the phone lies flat. Returns a Surface.ROTATION value, or [current]
     * when the phone is flat or still close to the direction it had.
     */
    fun of(degrees: Int, current: Int): Int {
        if (degrees < 0) return current
        val centre = when (current) {
            Surface.ROTATION_0 -> 0
            Surface.ROTATION_270 -> 90
            Surface.ROTATION_180 -> 180
            else -> 270
        }
        val away = abs((degrees - centre + 540) % 360 - 180)
        if (away <= 45 + HOLD) return current
        return when ((degrees % 360 + 45) % 360 / 90) {
            0 -> Surface.ROTATION_0
            1 -> Surface.ROTATION_270
            2 -> Surface.ROTATION_180
            else -> Surface.ROTATION_90
        }
    }

    /** True if the phone lies on its side, which gives the wide picture the side view needs. */
    fun onItsSide(rotation: Int): Boolean = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
}
