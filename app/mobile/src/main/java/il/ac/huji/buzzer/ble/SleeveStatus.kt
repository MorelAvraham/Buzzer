package il.ac.huji.buzzer.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What the board says about itself on Status once a second (firmware/README.md): its firmware, which
 * sensors answer, and what it lost before the data reached Bluetooth. The sensor packets show none of this.
 */
data class SleeveStatus(
    val firmware: String,
    /** How many sensor points this firmware was built for: 1 for the hand only, 3 for the full sleeve. */
    val points: Int,
    /** The points whose sensor answers right now. */
    val sensors: Set<SensorPoint>,
    /** The rate of the stream, 0 while the board sends no data. */
    val rateHz: Int,
    /** Packets the board could not send since the stream started, by point code. Stops at 65535. */
    val dropped: List<Int>,
    /** How often a sensor threw samples away because the board read it too late, by point code. Stops at 255. */
    val overruns: List<Int>,
) {
    /** The points the firmware expects but whose sensor does not answer. */
    val missing: List<SensorPoint>
        get() = SensorPoint.entries.filter { it.code < points && it !in sensors }

    val droppedTotal: Int get() = dropped.sum()
    val overrunTotal: Int get() = overruns.sum()

    /** For the fake sleeve and the tests. */
    fun encode(): ByteArray {
        val version = firmware.split('.').map { it.toIntOrNull()?.coerceIn(0, 255) ?: 0 } + listOf(0, 0, 0)
        val buf = ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(OPCODE).put(FORMAT.toByte())
        for (i in 0..2) buf.put(version[i].toByte())
        buf.put(points.toByte())
        buf.put(sensors.fold(0) { mask, p -> mask or (1 shl p.code) }.toByte())
        buf.putShort(rateHz.toShort())
        for (i in 0 until POINTS) buf.putShort((dropped.getOrNull(i) ?: 0).coerceIn(0, 0xFFFF).toShort())
        for (i in 0 until POINTS) buf.put((overruns.getOrNull(i) ?: 0).coerceIn(0, 0xFF).toByte())
        return buf.array()
    }

    companion object {
        const val OPCODE: Byte = 0x21
        const val FORMAT = 1
        const val SIZE = 18
        private const val POINTS = 3

        /** Returns null if [bytes] is not a status report in a format this app knows. */
        fun decode(bytes: ByteArray): SleeveStatus? {
            if (bytes.size != SIZE || bytes[0] != OPCODE || bytes[1].toInt() != FORMAT) return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun u8(at: Int) = buf.get(at).toInt() and 0xFF
            fun u16(at: Int) = buf.getShort(at).toInt() and 0xFFFF
            val mask = u8(6)
            return SleeveStatus(
                firmware = "${u8(2)}.${u8(3)}.${u8(4)}",
                points = u8(5),
                sensors = SensorPoint.entries.filter { mask and (1 shl it.code) != 0 }.toSet(),
                rateHz = u16(7),
                dropped = List(POINTS) { u16(9 + 2 * it) },
                overruns = List(POINTS) { u8(15 + it) },
            )
        }
    }
}
