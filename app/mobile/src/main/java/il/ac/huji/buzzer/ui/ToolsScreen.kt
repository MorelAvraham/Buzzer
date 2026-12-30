package il.ac.huji.buzzer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The colours of the app, and the screens for testing the phone and the link. Players need only the first. */
@Composable
fun ToolsScreen(settings: AppSettings, onOpen: (String) -> Unit) {
    val theme by settings.theme.collectAsStateWithLifecycle()
    ScreenFrame(title = "Tools") {
        Panel {
            PanelTitle("Colours")
            Choice("Auto follows the phone. Light is easier to read in the sun.", ThemeChoice.entries, theme, { settings.setTheme(it) }, { it.title })
        }
        Body("For the team: check a phone before a real session.")
        OpenRow("Video test", "Which frame rate does this phone really reach?", Icons.Video) { onOpen(Navigator.VIDEO_TEST) }
        OpenRow("Camera info", "Can this phone film at 120 fps, with exact frame times?", Icons.Camera) { onOpen(Navigator.CAMERA_INFO) }
        OpenRow(
            "Fake sleeve",
            "Use this phone as a sleeve with made-up data",
            Icons.Radio,
            badge = { SampleBadge() },
        ) { onOpen(Navigator.FAKE_SLEEVE) }
    }
}
