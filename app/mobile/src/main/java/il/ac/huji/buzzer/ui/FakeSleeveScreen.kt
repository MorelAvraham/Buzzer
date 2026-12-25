package il.ac.huji.buzzer.ui

import android.app.Application
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import il.ac.huji.buzzer.fake.FakeSleeveServer
import il.ac.huji.buzzer.ui.theme.Court

/** Keeps the fake sleeve running while the person moves between screens. */
class FakeSleeveViewModel(app: Application) : AndroidViewModel(app) {
    val server = FakeSleeveServer(app)

    override fun onCleared() = server.close()
}

/**
 * Turns this phone into a fake sleeve, so the app can be tested end to end with two phones
 * before the real sleeve exists. The data is made up: a still hand with a wrist snap every 4 s.
 */
@Composable
fun FakeSleeveScreen(vm: FakeSleeveViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by vm.server.state.collectAsStateWithLifecycle()
    val permission = rememberPermission(FakeSleeveServer.requiredPermissions())
    val granted = permission.granted
    KeepScreenOn(state.advertising)
    val (text, tone) = when {
        !state.advertising -> "off" to Tone.QUIET
        state.streamingHz != null -> "sending" to Tone.GOOD
        state.connected != null -> "connected" to Tone.GOOD
        else -> "waiting for a phone" to Tone.WARN
    }

    ScreenFrame(
        title = "Fake sleeve",
        onBack = onBack,
        actions = { if (granted) StatusLabel(text.replaceFirstChar(Char::uppercase), tone, Modifier.padding(end = 12.dp)) },
        bottom = {
            when {
                !granted && permission.blocked -> MainButton("Open the app settings", permission.openSettings, icon = Icons.Tools)
                !granted -> MainButton("Allow Bluetooth", permission.ask, icon = Icons.Bluetooth)
                state.advertising -> MainButton("Stop the fake sleeve", { vm.server.stop() }, color = Court.colors.chalk, onColor = Court.colors.floor)
                else -> MainButton("Start the fake sleeve", { vm.server.start() }, icon = Icons.Radio)
            }
        },
    ) {
        Notice("This phone plays the sleeve. All the data it sends is made up: a still hand with a wrist snap every 4 seconds.", Tone.WARN)
        if (!granted && permission.blocked) {
            Notice("Android no longer asks for Bluetooth. Open the app settings, choose Permissions, and allow Nearby devices.", Tone.BAD)
        }
        state.message?.let { Notice(it, Tone.BAD) }
        if (!state.advertising) {
            Panel {
                PanelTitle("How to use it")
                Body("1. Start the fake sleeve on this phone.")
                Body("2. On the first phone, open Sleeve and find it.")
                Body("3. Connect, then look at the live data or record a session.")
            }
        } else {
            Panel {
                StatRow {
                    Stat("Packets sent", count(state.packetsSent), Modifier.weight(1f), big = true)
                    Stat("Dropped", count(state.packetsDropped), Modifier.weight(1f), big = true)
                }
            }
            Panel {
                PanelTitle("Connection details")
                DetailRow("Connected to", state.connected ?: "nobody yet")
                DetailRow("Packet size (MTU)", "${state.mtu} bytes")
                DetailRow("Listening for data", if (state.notifying) "yes" else "no")
                DetailRow("Samples per second", state.streamingHz?.toString() ?: "not sending")
                DetailRow("Clock checks answered", count(state.pingsAnswered))
                DetailRow("Last command", state.lastCommand ?: "-")
            }
        }
        Body("The fake board clock starts again after about 95 seconds and runs 50 parts per million fast, so the clock handling of the app is tested too.")
    }
}
