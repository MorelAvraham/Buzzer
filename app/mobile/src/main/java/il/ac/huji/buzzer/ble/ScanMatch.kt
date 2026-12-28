package il.ac.huji.buzzer.ble

import java.util.UUID

/**
 * Picks the sleeve out of a scan. The board advertises the Buzzer service and puts the name
 * "Buzzer sleeve" in the scan response. Some phones deliver one without the other, so either is enough.
 */
object ScanMatch {
    const val DEVICE_NAME = "Buzzer sleeve"

    fun matches(name: String?, serviceUuids: List<UUID>?): Boolean {
        if (serviceUuids?.any { it == BuzzerGatt.SERVICE } == true) return true
        val n = name?.trim() ?: return false
        return n.equals(DEVICE_NAME, ignoreCase = true)
    }
}
