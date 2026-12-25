package il.ac.huji.buzzer

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import il.ac.huji.buzzer.camera.VideoRecorder
import il.ac.huji.buzzer.camera.VideoResult
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File

/**
 * Stands in for the camera, which does not exist on the laptop. It writes no video.
 * Tests that use it need `@Config(shadows = [NoCamera::class], instrumentedPackages = ["il.ac.huji.buzzer.camera"])`.
 */
@Implements(VideoRecorder::class, isInAndroidSdk = false)
class NoCamera {
    private var finish: (() -> Unit)? = null

    @Implementation
    @Suppress("UNUSED_PARAMETER")
    fun bind(owner: LifecycleOwner, previewView: PreviewView, fps: Int, onReady: () -> Unit, onError: (String) -> Unit) {
        check(finish == null) { "the camera was set up again during a recording" }
        binds++
        when {
            failWith != null -> onError(failWith!!)
            ready -> onReady()
        }
    }

    @Implementation
    fun unbind() {
        check(finish == null) { "the camera was given back during a recording" }
        unbinds++
    }

    @Implementation
    fun setTargetRotation(rotation: Int) {
        check(finish == null) { "the direction of the video was changed during a recording" }
        rotations.add(rotation)
    }

    @Implementation
    @Suppress("UNUSED_PARAMETER")
    fun start(videoFile: File, frameTimesFile: File, onDone: (VideoResult) -> Unit) {
        starts++
        finish = { onDone(VideoResult(videoFile, null, 0, 0, 0, "none", endWith)) }
    }

    @Implementation
    fun stop() {
        val f = finish ?: return
        finish = null
        f()
    }

    companion object {
        const val NO_VIDEO = "no camera in this test"

        var binds = 0
        var unbinds = 0
        var starts = 0
        val rotations = mutableListOf<Int>()

        /** False for a camera that takes for ever to start. */
        var ready = true

        /** Set for a camera that cannot start. */
        var failWith: String? = null

        /** What the recording ends with. */
        var endWith: String = NO_VIDEO

        fun reset() {
            binds = 0
            unbinds = 0
            starts = 0
            rotations.clear()
            ready = true
            failWith = null
            endWith = NO_VIDEO
        }
    }
}
