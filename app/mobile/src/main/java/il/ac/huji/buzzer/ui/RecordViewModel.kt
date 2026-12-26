package il.ac.huji.buzzer.ui

import android.app.Application
import androidx.camera.view.PreviewView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.camera.VideoRecorder
import il.ac.huji.buzzer.record.LiveCounts
import il.ac.huji.buzzer.record.SessionController
import il.ac.huji.buzzer.record.SessionForm
import il.ac.huji.buzzer.record.SessionSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class RecordPhase { SETUP, RECORDING, SAVING, DONE }

enum class CameraState { OFF, STARTING, READY, FAILED }

data class RecordState(
    val phase: RecordPhase = RecordPhase.SETUP,
    val camera: CameraState = CameraState.OFF,
    val cameraError: String? = null,
    val summary: SessionSummary? = null,
    /** True if the running session records the sleeve and not only the video. */
    val recordsSensor: Boolean = false,
) {
    val running: Boolean get() = phase == RecordPhase.RECORDING || phase == RecordPhase.SAVING
}

/**
 * Owns one recording from start to "saved". It lives longer than the screen, so a recording and its
 * summary are not lost when Android builds the screen again, for example after a change of language.
 * The camera itself belongs to the screen: it is taken when the screen opens and given back when it closes.
 */
class RecordViewModel(app: Application) : AndroidViewModel(app) {
    private val video = VideoRecorder(app)
    private var controller: SessionController? = null
    private var stopReason: String? = null

    private val _state = MutableStateFlow(RecordState())
    val state: StateFlow<RecordState> = _state.asStateFlow()

    /** Sensor samples recorded so far in the running session. */
    val sensorSamples: Int get() = controller?.sensorSamples ?: 0

    /** The shots that were marked and found so far in the running session. */
    val counts: LiveCounts get() = controller?.counts ?: LiveCounts()

    /** The person beside the phone says if the last shot went in. */
    fun mark(made: Boolean) {
        if (_state.value.phase == RecordPhase.RECORDING) controller?.mark(made)
    }

    fun undoMark() {
        if (_state.value.phase == RecordPhase.RECORDING) controller?.undoMark()
    }

    /** Starts the camera for the set up screen. Ignored during a recording, which keeps the camera it has. */
    fun openCamera(owner: LifecycleOwner, view: PreviewView, fps: Int) {
        if (_state.value.running) return
        _state.update { it.copy(camera = CameraState.STARTING, cameraError = null) }
        video.bind(
            owner, view, fps,
            onReady = { _state.update { it.copy(camera = CameraState.READY, cameraError = null) } },
            onError = { message -> _state.update { it.copy(camera = CameraState.FAILED, cameraError = message) } },
        )
    }

    /**
     * Gives the camera back, when the screen closes or the summary is shown. A running recording is
     * stopped first and the camera is released when its file is closed.
     */
    fun closeCamera(reason: String = INTERRUPTED) {
        if (_state.value.running) {
            stop(reason)
        } else {
            video.unbind()
            _state.update { it.copy(camera = CameraState.OFF) }
        }
    }

    /** Follows the way the phone is held, see [VideoRecorder.setTargetRotation]. */
    fun setVideoRotation(rotation: Int) = video.setTargetRotation(rotation)

    /** Returns false and does nothing if a recording is running or the camera is not ready. */
    fun start(form: SessionForm, sleeve: SleeveConnection): Boolean {
        val s = _state.value
        if (s.phase != RecordPhase.SETUP || s.camera != CameraState.READY) return false
        val c = SessionController(getApplication(), sleeve, video)
        controller = c
        stopReason = null
        // Set before the start, because a start that fails answers at once.
        _state.update { it.copy(phase = RecordPhase.RECORDING, summary = null) }
        val started = c.start(form) { summary -> finished(summary) }
        if (started && _state.value.phase == RecordPhase.RECORDING) {
            _state.update { it.copy(recordsSensor = c.recordsSensor) }
        }
        return started
    }

    /** Stops the video. [reason] is shown with the summary when the app stopped the recording, not the person. */
    fun stop(reason: String? = null) {
        if (_state.value.phase != RecordPhase.RECORDING) return
        stopReason = reason
        _state.update { it.copy(phase = RecordPhase.SAVING) }
        controller?.stop()
    }

    /** Back to the set up screen for the next session. */
    fun again() {
        if (_state.value.phase == RecordPhase.DONE) _state.update { it.copy(phase = RecordPhase.SETUP, summary = null) }
    }

    private fun finished(summary: SessionSummary) {
        val reason = stopReason
        // One reason is enough: ours says the same as the camera's own "stopped early".
        val warnings =
            if (reason == null) summary.warnings
            else listOf(reason) + summary.warnings.filterNot { it == VideoRecorder.CAMERA_STOPPED }
        controller = null
        stopReason = null
        _state.update {
            it.copy(phase = RecordPhase.DONE, summary = summary.copy(warnings = warnings), recordsSensor = false)
        }
        // The summary does not need the camera. "Record again" starts it fresh.
        video.unbind()
        _state.update { it.copy(camera = CameraState.OFF) }
    }

    override fun onCleared() {
        controller?.stop()
        video.unbind()
    }

    companion object {
        /** Android closes the camera when the app is not on the screen, so a recording cannot go on then. */
        const val INTERRUPTED = "The recording stopped because the app left the screen. What was recorded until then is saved."
    }
}
