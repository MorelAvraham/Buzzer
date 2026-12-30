package il.ac.huji.buzzer.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ScanMatchTest {
    @Test
    fun theAdvertisedServiceIsEnough() {
        assertTrue(ScanMatch.matches(name = null, serviceUuids = listOf(BuzzerGatt.SERVICE)))
    }

    @Test
    fun theBoardNameIsEnoughWhenTheUuidIsMissing() {
        assertTrue(ScanMatch.matches(name = "Buzzer sleeve", serviceUuids = emptyList()))
        assertTrue(ScanMatch.matches(name = "buzzer sleeve", serviceUuids = null))
    }

    @Test
    fun otherDevicesAreIgnored() {
        assertFalse(ScanMatch.matches(name = "Headphones", serviceUuids = listOf(UUID.randomUUID())))
        assertFalse(ScanMatch.matches(name = null, serviceUuids = null))
        assertFalse(ScanMatch.matches(name = "Buzzer", serviceUuids = emptyList()))
    }
}
