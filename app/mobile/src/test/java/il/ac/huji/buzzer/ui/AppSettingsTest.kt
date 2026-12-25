package il.ac.huji.buzzer.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppSettingsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun prefs() = context.getSharedPreferences("buzzer_settings", Context.MODE_PRIVATE)

    @Test
    fun startsWithThePhoneColoursAndAnEmptyForm() {
        val s = AppSettings(context)
        assertEquals(ThemeChoice.PHONE, s.theme.value)
        assertEquals(LastForm(player = "", side = "right", fps = 30, sensorRateHz = 240), s.lastForm)
    }

    @Test
    fun remembersTheChoicesForTheNextLaunch() {
        AppSettings(context).apply {
            setTheme(ThemeChoice.LIGHT)
            lastForm = LastForm("P07", "left", 120, 480)
        }
        val next = AppSettings(context)
        assertEquals(ThemeChoice.LIGHT, next.theme.value)
        assertEquals(LastForm("P07", "left", 120, 480), next.lastForm)
    }

    @Test
    fun valuesThisVersionDoesNotKnowFallBackToTheDefault() {
        prefs().edit().putString("theme", "SEPIA").putString("camera_side", "above").putInt("frame_rate", 240)
            .putInt("sensor_rate_hz", 7).commit()
        val s = AppSettings(context)
        assertEquals(ThemeChoice.PHONE, s.theme.value)
        assertEquals(LastForm(), s.lastForm)
    }
}
