package il.ac.huji.buzzer.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleeveStatusTest {
    /** The same report as in the firmware test, firmware/sleeve/test/test_logic.c. */
    private val handMadeReport = byteArrayOf(
        0x21, 0x01, 0, 3, 0, 3, 0x05, 0xF0.toByte(), 0x00, 0x02, 0x00, 0x00, 0x00,
        0xFF.toByte(), 0xFF.toByte(), 1, 0, 0xFF.toByte(),
    )

    @Test
    fun readsTheReportOfTheFirmware() {
        val s = SleeveStatus.decode(handMadeReport)!!
        assertEquals("0.3.0", s.firmware)
        assertEquals(3, s.points)
        assertEquals(setOf(SensorPoint.HAND, SensorPoint.UPPER_ARM), s.sensors)
        assertEquals(listOf(SensorPoint.FOREARM), s.missing)
        assertEquals(240, s.rateHz)
        assertEquals(listOf(2, 0, 65535), s.dropped)
        assertEquals(listOf(1, 0, 255), s.overruns)
        assertEquals(65537, s.droppedTotal)
        assertEquals(256, s.overrunTotal)
    }

    @Test
    fun writesTheSameBytes() {
        assertArrayEquals(handMadeReport, SleeveStatus.decode(handMadeReport)!!.encode())
    }

    @Test
    fun aHandOnlyBuildDoesNotMissTheArm() {
        val s = SleeveStatus("0.3.0", 1, setOf(SensorPoint.HAND), 0, listOf(0, 0, 0), listOf(0, 0, 0))
        assertEquals(emptyList<SensorPoint>(), s.missing)
        assertEquals(listOf(SensorPoint.HAND), s.copy(sensors = emptySet()).missing)
    }

    @Test
    fun otherMessagesAreNotAReport() {
        assertNull(SleeveStatus.decode(ByteArray(9).also { it[0] = 0x20 })) // a ping reply
        assertNull(SleeveStatus.decode(handMadeReport.copyOf(17)))
        assertNull(SleeveStatus.decode(handMadeReport.copyOf().also { it[1] = 2 })) // a format from the future
        assertNull(SleeveStatus.decode(ByteArray(0)))
    }
}
