package il.ac.huji.buzzer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import il.ac.huji.buzzer.ui.AppSettings
import il.ac.huji.buzzer.ui.BottomBar
import il.ac.huji.buzzer.ui.CameraInfoScreen
import il.ac.huji.buzzer.ui.FakeSleeveScreen
import il.ac.huji.buzzer.ui.FakeSleeveViewModel
import il.ac.huji.buzzer.ui.HomeScreen
import il.ac.huji.buzzer.ui.Navigator
import il.ac.huji.buzzer.ui.RecordScreen
import il.ac.huji.buzzer.ui.RecordViewModel
import il.ac.huji.buzzer.ui.SessionScreen
import il.ac.huji.buzzer.ui.SessionsScreen
import il.ac.huji.buzzer.ui.ShotScreen
import il.ac.huji.buzzer.ui.SleeveScreen
import il.ac.huji.buzzer.ui.SleeveViewModel
import il.ac.huji.buzzer.ui.Tab
import il.ac.huji.buzzer.ui.ThemeChoice
import il.ac.huji.buzzer.ui.ToolsScreen
import il.ac.huji.buzzer.ui.VideoTestScreen
import il.ac.huji.buzzer.ui.rememberNavigator
import il.ac.huji.buzzer.ui.theme.BuzzerTheme
import il.ac.huji.buzzer.ui.theme.Court

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val settings = AppSettings(this)
        setContent {
            val theme by settings.theme.collectAsStateWithLifecycle()
            val dark = when (theme) {
                ThemeChoice.PHONE -> isSystemInDarkTheme()
                ThemeChoice.DARK -> true
                ThemeChoice.LIGHT -> false
            }
            BuzzerTheme(dark) {
                BuzzerApp(settings)
            }
        }
    }
}

@Composable
fun BuzzerApp(
    settings: AppSettings,
    sleeve: SleeveViewModel = viewModel(),
    record: RecordViewModel = viewModel(),
    fake: FakeSleeveViewModel = viewModel(),
) {
    val nav = rememberNavigator()
    val saved = rememberSaveableStateHolder()
    // During a recording the bottom bar is hidden, so one wrong tap cannot end the session.
    val recordState by record.state.collectAsStateWithLifecycle()
    val recording = recordState.running
    BackHandler(enabled = nav.canGoBack && !recording) { nav.back() }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Court.colors.floor,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = { if (!recording) BottomBar(nav.tab, onSelect = { nav.open(it) }) },
    ) { padding ->
        AnimatedContent(
            targetState = nav.current,
            transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(90)) },
            modifier = Modifier.padding(padding).imePadding(),
            label = "screen",
        ) { screen ->
            // Keeps what was typed when the person goes to connect the sleeve and comes back.
            saved.SaveableStateProvider(screen) {
                when {
                    screen == Tab.SLEEVE.name -> SleeveScreen(sleeve.connection)
                    screen == Tab.RECORD.name -> RecordScreen(
                        record,
                        sleeve.connection,
                        settings,
                        onOpenSleeve = { nav.open(Tab.SLEEVE) },
                        onOpenSession = { nav.open(Navigator.session(it)) },
                    )
                    screen == Tab.SESSIONS.name -> SessionsScreen(
                        onOpen = { nav.open(Navigator.session(it)) },
                        onRecord = { nav.open(Tab.RECORD) },
                    )
                    screen == Tab.TOOLS.name -> ToolsScreen(settings, onOpen = { nav.open(it) })
                    screen == Navigator.VIDEO_TEST -> VideoTestScreen(onBack = nav::back)
                    screen == Navigator.CAMERA_INFO -> CameraInfoScreen(onBack = nav::back)
                    screen == Navigator.FAKE_SLEEVE -> FakeSleeveScreen(fake, onBack = nav::back)
                    screen.startsWith(Navigator.SESSION) -> SessionScreen(
                        name = screen.removePrefix(Navigator.SESSION),
                        onShot = { session, shot -> nav.open(Navigator.shot(session, shot)) },
                        onBack = nav::back,
                    )
                    Navigator.parseShot(screen) != null -> {
                        val (session, shot) = Navigator.parseShot(screen)!!
                        ShotScreen(session, shot, onBack = nav::back)
                    }
                    // Also for a name this version does not know, for example from an older saved state.
                    else -> HomeScreen(
                        sleeve.connection,
                        onRecord = { nav.open(Tab.RECORD) },
                        onSleeve = { nav.open(Tab.SLEEVE) },
                        onSession = { nav.open(Navigator.session(it)) },
                    )
                }
            }
        }
    }
}
