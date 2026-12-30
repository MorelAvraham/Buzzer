package il.ac.huji.buzzer.ble

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.location.LocationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * What the link does when things go wrong: a sleeve that does not answer, a link that drops, Bluetooth
 * that is turned off. Robolectric has no radio, so the tests say "the link is up" and "the link is down"
 * themselves, at the two places where the Android callbacks arrive.
 */
@RunWith(RobolectricTestRunner::class)
class SleeveLinkTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val address = "02:00:00:00:00:01"
    private lateinit var c: SleeveConnection

    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private val s get() = c.state.value

    private fun bluetooth(on: Boolean) {
        shadowOf(adapter).setEnabled(on)
        val state = if (on) BluetoothAdapter.STATE_ON else BluetoothAdapter.STATE_OFF
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, state))
        idle()
    }

    @Before
    fun allow() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        // Before Android 13, androidx guards the listener for the Bluetooth switch with a permission of the app
        // itself. A phone gives it to the app when it is installed. Robolectric has to be told.
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        shadowOf(adapter).setEnabled(true)
        c = SleeveConnection(app)
    }

    @Test
    fun aSleeveThatDoesNotAnswerIsTriedAFewTimesAndThenGivenUp() {
        c.connect(address)
        assertEquals(Link.CONNECTING, s.link)
        assertEquals(0, s.attempt)
        for (retry in 1..SleeveConnection.MAX_RETRIES) {
            c.linkLost(null, SleeveConnection.GATT_ERROR)
            assertEquals(Link.CONNECTING, s.link)
            assertEquals(retry, s.attempt)
            idle(SleeveConnection.retryDelayMs(retry))
        }
        c.linkLost(null, SleeveConnection.GATT_ERROR)
        assertEquals(Link.DISCONNECTED, s.link)
        assertEquals(0, s.attempt)
        assertTrue(s.message!!.contains("tried 4 times"))
        // It was never connected, so nothing dropped.
        assertEquals(0, s.drops)
        // And it stays down: no timer is left that opens it again.
        idle(60_000)
        assertEquals(Link.DISCONNECTED, s.link)
    }

    @Test
    fun aTryThatTakesTooLongCountsAsFailed() {
        c.connect(address)
        idle(SleeveConnection.CONNECT_TIMEOUT_MS - 1)
        assertEquals(0, s.attempt)
        idle(1)
        assertEquals(Link.CONNECTING, s.link)
        assertEquals(1, s.attempt)
    }

    @Test
    fun aLinkThatDropsComesBackAndGoesOnSending() {
        c.connect(address)
        c.linkReady()
        assertEquals(Link.CONNECTED, s.link)
        c.startStreaming(240)
        assertTrue(s.streaming)
        c.onNotification(BuzzerGatt.SENSOR_DATA, TestPackets.encode(seq = 40, n = 10), 1_000.0)

        c.linkLost(null, 8)
        assertEquals(Link.CONNECTING, s.link)
        assertEquals(1, s.attempt)
        assertEquals(1, s.drops)
        assertFalse(s.streaming)
        assertEquals("The sleeve is out of range or switched off. Connecting again.", s.message)

        idle(SleeveConnection.retryDelayMs(1))
        c.linkReady()
        assertEquals(Link.CONNECTED, s.link)
        assertEquals(0, s.attempt)
        assertNull(s.message)
        // The recording asked for data before the drop, so it gets data again without asking.
        assertTrue(s.streaming)

        // The sleeve may count its packets from zero again. That is not a few thousand lost packets.
        c.onNotification(BuzzerGatt.SENSOR_DATA, TestPackets.encode(seq = 0, n = 10), 3_000.0)
        assertEquals(2, s.received)
        assertEquals(0, s.lost)
        assertEquals(0, s.outOfOrder)
    }

    @Test
    fun afterAGoodLinkTheTriesStartFromOneAgain() {
        c.connect(address)
        c.linkLost(null, SleeveConnection.GATT_ERROR)
        idle(SleeveConnection.retryDelayMs(1))
        c.linkLost(null, SleeveConnection.GATT_ERROR)
        assertEquals(2, s.attempt)
        idle(SleeveConnection.retryDelayMs(2))
        c.linkReady()
        c.linkLost(null, 8)
        assertEquals(1, s.attempt)
    }

    @Test
    fun aRecordingKeepsTryingAfterTheUsualLimit() {
        c.sessionHold = true
        c.connect(address)
        c.linkReady()
        c.startStreaming(240)
        repeat(SleeveConnection.MAX_RETRIES + 2) {
            c.linkLost(null, 8)
            assertEquals(Link.CONNECTING, s.link)
            idle(c.let { SleeveConnection.retryDelayMs(s.attempt.coerceAtLeast(1)) })
        }
        assertEquals(Link.CONNECTING, s.link)
        c.linkReady()
        assertEquals(Link.CONNECTED, s.link)
        assertTrue(s.streaming)
    }

    /** Android has only a few places for links. One that is never closed stays taken until the app is closed. */
    @Test
    fun theOldLinkIsClosedAlsoWhenANewOneIsOpenedRightAway() {
        c.connect(address)
        c.linkReady()
        c.disconnect()
        c.connect(address)
        idle(SleeveConnection.CLOSE_WAIT_MS)
        val links = shadowOf(adapter.getRemoteDevice(address)).bluetoothGatts
        assertEquals(listOf(true, false), links.map { shadowOf(it).isClosed })
    }

    @Test
    fun disconnectingOnPurposeIsFinal() {
        c.connect(address)
        c.linkReady()
        c.startStreaming(240)
        c.disconnect()
        assertEquals(Link.DISCONNECTED, s.link)
        assertNull(s.message)
        assertFalse(s.streaming)
        c.linkLost(null, 0)
        idle(60_000)
        assertEquals(Link.DISCONNECTED, s.link)
        assertEquals(0, s.drops)
        // A new link does not start sending by itself.
        c.connect(address)
        c.linkReady()
        assertFalse(s.streaming)
    }

    @Test
    fun cancellingATryStopsTheNextOnes() {
        c.connect(address)
        c.linkLost(null, SleeveConnection.GATT_ERROR)
        assertEquals(1, s.attempt)
        c.disconnect()
        idle(60_000)
        assertEquals(Link.DISCONNECTED, s.link)
        assertEquals(0, s.attempt)
    }

    @Test
    fun dataIsOnlyAskedForOverALink() {
        c.startStreaming(240)
        assertFalse(s.streaming)
        c.connect(address)
        c.startStreaming(240)
        assertFalse(s.streaming)
    }

    @Test
    fun turningBluetoothOffAndOnBringsTheSleeveBack() {
        c.connect(address)
        c.linkReady()
        bluetooth(false)
        assertFalse(s.bluetoothOn)
        assertEquals(Link.DISCONNECTED, s.link)
        assertEquals(1, s.drops)
        assertEquals("Bluetooth was turned off.", s.message)
        // Nothing is tried while Bluetooth is off.
        idle(60_000)
        assertEquals(Link.DISCONNECTED, s.link)

        bluetooth(true)
        assertTrue(s.bluetoothOn)
        assertNull(s.message)
        assertEquals(Link.CONNECTING, s.link)
        c.linkReady()
        assertEquals(Link.CONNECTED, s.link)
    }

    @Test
    fun bluetoothOffWithoutASleeveOnlyChangesTheSwitch() {
        bluetooth(false)
        assertFalse(s.bluetoothOn)
        assertEquals(Link.IDLE, s.link)
        assertNull(s.message)
        c.startScan()
        assertEquals(Link.IDLE, s.link)
        bluetooth(true)
        assertEquals(Link.IDLE, s.link)
    }

    @Test
    fun theSwitchIsReadAgainWhenThePersonComesBack() {
        // No broadcast here: the app may have missed it.
        shadowOf(adapter).setEnabled(false)
        c.refresh()
        assertFalse(s.bluetoothOn)
        shadowOf(adapter).setEnabled(true)
        c.refresh()
        assertTrue(s.bluetoothOn)
    }

    @Test
    fun aSearchIgnoresDevicesThatAreNotTheSleeve() {
        c.startScan()
        val other = "02:00:00:00:00:99"
        shadowOf(adapter.getRemoteDevice(other)).setName("Headphones")
        shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
            .onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(adapter.getRemoteDevice(other), null, -40, 0L))
        idle()
        assertEquals(emptyList<FoundDevice>(), s.devices)
    }

    @Test
    fun aSearchThatFindsNothingSaysSo() {
        c.startScan()
        assertEquals(Link.SCANNING, s.link)
        idle(SleeveConnection.SCAN_MS)
        assertEquals(Link.IDLE, s.link)
        assertTrue(s.scanEmpty)
        c.startScan()
        assertFalse(s.scanEmpty)
        // Stopped by hand is not "found nothing".
        c.stopScan()
        assertFalse(s.scanEmpty)
    }

    @Test
    fun whatWasFoundStaysAfterTheSearch() {
        c.startScan()
        val callback = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
        shadowOf(adapter.getRemoteDevice(address)).setName("Buzzer sleeve")
        val found = ScanResult(adapter.getRemoteDevice(address), null, -58, 0L)
        callback.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, found)
        callback.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, found)
        idle(SleeveConnection.SCAN_MS)
        assertEquals(Link.IDLE, s.link)
        assertFalse(s.scanEmpty)
        assertEquals(listOf(FoundDevice(address, "Buzzer sleeve", -58)), s.devices)
    }

    @Test
    fun aSearchThatFailsSaysWhatToDo() {
        c.startScan()
        shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single().onScanFailed(2)
        assertEquals(Link.IDLE, s.link)
        assertTrue(s.message!!.contains("Turn Bluetooth off and on"))
        // The next search starts clean.
        c.startScan()
        assertNull(s.message)
    }

    @Test
    fun aSecondSearchDoesNotStartOnTopOfTheFirst() {
        c.startScan()
        c.startScan()
        assertEquals(1, shadowOf(adapter.bluetoothLeScanner).scanCallbacks.size)
        c.connect(address)
        c.startScan()
        assertEquals(Link.CONNECTING, s.link)
    }

    @Test
    fun withoutPermissionNothingStarts() {
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        c.startScan()
        c.connect(address)
        assertEquals(Link.IDLE, s.link)
        assertEquals("The app is not allowed to use Bluetooth.", s.message)
    }

    @Test
    fun theWordsForWhatWentWrong() {
        assertEquals("The sleeve is out of range or switched off.", SleeveConnection.disconnectText(8))
        assertEquals("The sleeve did not answer.", SleeveConnection.disconnectText(SleeveConnection.CONNECT_TIMED_OUT))
        assertEquals("The sleeve disconnected (Bluetooth code 257).", SleeveConnection.disconnectText(257))
        assertTrue(SleeveConnection.scanErrorText(6).startsWith("Too many searches"))
        assertTrue(SleeveConnection.scanErrorText(99).contains("code 99"))
        assertEquals(listOf(1_000L, 2_000L, 4_000L), (1..3).map { SleeveConnection.retryDelayMs(it) })
    }

    @Test
    @Config(sdk = [30])
    fun onAndroid11ASearchNeedsLocation() {
        val location = app.getSystemService(LocationManager::class.java)
        shadowOf(location).setLocationEnabled(false)
        assertTrue(SleeveConnection.locationIsOff(app))
        shadowOf(location).setLocationEnabled(true)
        assertFalse(SleeveConnection.locationIsOff(app))
    }

    @Test
    fun onNewerAndroidLocationDoesNotMatter() {
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        assertFalse(SleeveConnection.locationIsOff(app))
    }
}
