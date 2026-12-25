package il.ac.huji.buzzer.ui

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which colours the app uses. Light is the one to pick on a court in the sun. */
enum class ThemeChoice(val title: String) { PHONE("Auto"), DARK("Dark"), LIGHT("Light") }

/** What the form of the Record screen starts with: the choices of the last session. */
data class LastForm(val player: String = "", val side: String = "right", val fps: Int = 30, val sensorRateHz: Int = 240)

/**
 * The few choices the app remembers between launches. They are kept on the phone only.
 * A value that cannot be read, for example from an older version, falls back to the default.
 */
class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("buzzer_settings", Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(readTheme())
    val theme: StateFlow<ThemeChoice> = _theme.asStateFlow()

    fun setTheme(choice: ThemeChoice) {
        prefs.edit { putString(THEME, choice.name) }
        _theme.value = choice
    }

    private fun readTheme(): ThemeChoice =
        ThemeChoice.entries.firstOrNull { it.name == prefs.getString(THEME, null) } ?: ThemeChoice.PHONE

    var lastForm: LastForm
        get() = LastForm(
            player = prefs.getString(PLAYER, "").orEmpty(),
            side = prefs.getString(SIDE, "right").takeIf { it == "left" } ?: "right",
            fps = prefs.getInt(FPS, 30).takeIf { it in FRAME_RATES } ?: 30,
            sensorRateHz = prefs.getInt(SENSOR_RATE, 240).takeIf { it in SAMPLE_RATES } ?: 240,
        )
        set(v) = prefs.edit {
            putString(PLAYER, v.player)
            putString(SIDE, v.side)
            putInt(FPS, v.fps)
            putInt(SENSOR_RATE, v.sensorRateHz)
        }

    private companion object {
        const val THEME = "theme"
        const val PLAYER = "player"
        const val SIDE = "camera_side"
        const val FPS = "frame_rate"
        const val SENSOR_RATE = "sensor_rate_hz"
    }
}
