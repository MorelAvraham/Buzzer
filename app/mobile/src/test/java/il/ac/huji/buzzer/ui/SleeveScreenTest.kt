package il.ac.huji.buzzer.ui

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import il.ac.huji.buzzer.ble.SleeveConnection
import il.ac.huji.buzzer.ui.theme.BuzzerTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

/** The Sleeve screen in the states that only show up when something is off. */
@RunWith(RobolectricTestRunner::class)
class SleeveScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val address = "02:00:00:00:00:01"
    private lateinit var c: SleeveConnection
    private val bluetooth = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    private val aButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun idle(ms: Long = 0) {
        shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
        rule.waitForIdle()
    }

    private fun show() = rule.setContent { BuzzerTheme { SleeveScreen(c) } }

    @Before
    fun start() {
        shadowOf(app).grantPermissions(*bluetooth)
        shadowOf(adapter).setEnabled(true)
        c = SleeveConnection(app)
    }

    @Test
    fun whenAndroidNoLongerAsksTheScreenSendsThePersonToTheSettings() {
        shadowOf(app).denyPermissions(*bluetooth)
        // Android after "Don't allow" twice: it answers at once, without showing its question.
        val refuses = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, (input as Array<String>).associateWith { false } as O)
                }
            }
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides refuses) { BuzzerTheme { SleeveScreen(c) } }
        }
        rule.onNode(hasText("Allow Bluetooth") and aButton).performClick()
        rule.onNodeWithText("Bluetooth is not allowed").assertExists()
        rule.onNodeWithText("Open the app settings").performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals("package:${app.packageName}", opened.dataString)
    }

    @Test
    fun bluetoothTurnedOffIsShownAtOnce() {
        show()
        rule.onNodeWithText("Find the sleeve").assertExists()
        shadowOf(adapter).setEnabled(false)
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF))
        idle()
        rule.onNodeWithText("Bluetooth is off").assertExists()
        rule.onNodeWithText("Turn on Bluetooth").performClick()
        assertEquals(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, shadowOf(app).nextStartedActivity.action)
    }

    @Test
    fun aSearchThatFindsNothingOffersToLookAgain() {
        show()
        rule.onNodeWithText("Find the sleeve").performClick()
        rule.onNodeWithText("Looking for the sleeve").assertExists()
        idle(SleeveConnection.SCAN_MS)
        rule.onNodeWithText("No sleeve found").assertExists()
        rule.onNodeWithText("Look again").assertExists()
    }

    @Test
    fun theSleeveThatWasFoundStaysOnTheScreenAfterTheSearch() {
        show()
        rule.onNodeWithText("Find the sleeve").performClick()
        shadowOf(adapter.getRemoteDevice(address)).setName("Buzzer sleeve")
        shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
            .onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(adapter.getRemoteDevice(address), null, -58, 0L))
        idle()
        rule.onNodeWithText("Found so far").assertExists()
        idle(SleeveConnection.SCAN_MS)
        rule.onNodeWithText("Found one sleeve").assertExists()
        rule.onNodeWithText(address).assertExists()
        rule.onNodeWithText("Connect").performClick()
        idle()
        rule.onNodeWithText("Keep the sleeve near the phone.").assertExists()
        rule.onNodeWithText("Cancel").assertExists()
    }

    @Test
    fun aDropShowsThatTheAppIsTryingAgain() {
        c.connect(address)
        c.linkReady()
        show()
        rule.onNodeWithText("The sleeve is ready").assertExists()
        c.linkLost(null, 8)
        idle()
        // Once as the state at the top, once as the title of the explanation.
        assertEquals(2, rule.onAllNodes(hasText("Connecting again")).fetchSemanticsNodes().size)
        rule.onNodeWithText("Try 2 of 4. Keep the sleeve switched on and near the phone.").assertExists()
        rule.onNodeWithText("The sleeve is out of range or switched off. Connecting again.").assertExists()
        idle(SleeveConnection.retryDelayMs(1))
        c.linkReady()
        idle()
        rule.onNodeWithText("The sleeve is ready").assertExists()
    }

    @Test
    fun givingUpSaysWhyAndOffersASearch() {
        c.connect(address)
        repeat(SleeveConnection.MAX_RETRIES) {
            c.linkLost(null, SleeveConnection.CONNECT_TIMED_OUT)
            idle(SleeveConnection.retryDelayMs(it + 1))
        }
        c.linkLost(null, SleeveConnection.CONNECT_TIMED_OUT)
        show()
        rule.onNode(hasText("The sleeve did not answer.", substring = true)).assertExists()
        rule.onNodeWithText("Find the sleeve").assertExists()
    }

    @Test
    fun leavingTheScreenStopsLiveDataThatNobodyRecords() {
        c.connect(address)
        c.linkReady()
        val open = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { BuzzerTheme { if (open.value) SleeveScreen(c) } }
        rule.onNodeWithText("Show live data").performClick()
        assertEquals(true, c.state.value.streaming)
        open.value = false
        rule.waitForIdle()
        assertEquals(false, c.state.value.streaming)
    }
}
