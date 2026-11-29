package il.ac.huji.buzzer.ui

import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import il.ac.huji.buzzer.fake.FakeSleeveServer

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
fun FakeSleeveScreen(vm: FakeSleeveViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by vm.server.state.collectAsStateWithLifecycle()
    var granted by remember { mutableStateOf(FakeSleeveServer.hasPermissions(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = FakeSleeveServer.hasPermissions(context)
    }
    KeepScreenOn(state.advertising)

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Fake sleeve", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Use this on a second phone. It acts as the sleeve over Bluetooth and sends made-up hand " +
                "sensor data: a still hand with a wrist snap every 4 seconds. Then, on the first phone, " +
                "open Sleeve, scan and connect.",
        )
        if (!granted) {
            Button(onClick = { ask.launch(FakeSleeveServer.requiredPermissions()) }) { Text("Allow Bluetooth") }
            return@Column
        }
        if (state.advertising) {
            OutlinedButton(onClick = { vm.server.stop() }) { Text("Stop the fake sleeve") }
        } else {
            Button(onClick = { vm.server.start() }) { Text("Start the fake sleeve") }
        }
        state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(
            listOf(
                "Advertising: ${if (state.advertising) "yes" else "no"}",
                "Connected: ${state.connected ?: "no"}",
                "MTU: ${state.mtu}",
                "Notifications on: ${if (state.notifying) "yes" else "no"}",
                "Streaming: ${state.streamingHz?.let { "$it Hz" } ?: "no"}",
                "Packets sent: ${state.packetsSent}",
                "Packets dropped: ${state.packetsDropped}",
                "Pings answered: ${state.pingsAnswered}",
                "Last command: ${state.lastCommand ?: "-"}",
            ).joinToString("\n"),
            fontFamily = FontFamily.Monospace,
        )
        Text(
            "The fake board clock wraps about 95 s after the phone starts and runs 50 ppm fast, " +
                "so the app's clock handling is tested too.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
