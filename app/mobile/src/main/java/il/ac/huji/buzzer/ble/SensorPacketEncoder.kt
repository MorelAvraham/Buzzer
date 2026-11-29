package il.ac.huji.buzzer.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes sensor data packets in the draft format of firmware/README.md. The inverse of
 * [SensorPacketDecoder]. Used by the fake sleeve, and a reference for the firmware.
 */
object SensorPacketEncoder {
    fun encode(
        seq: Int,
        point: SensorPoint,
        t0Us: Long,
        dtUs: Int,
        accel: AccelRange,
        gyro: GyroRange,
        samples: List<RawSample>,
    ): ByteArray {
        require(samples.size in 1..SensorPacketDecoder.MAX_SAMPLES) { "1 to 19 samples per packet" }
        require(dtUs in 1..0xFFFF) { "dt_us must fit in u16" }
        val buf = ByteBuffer
            .allocate(SensorPacketDecoder.HEADER_SIZE + samples.size * SensorPacketDecoder.SAMPLE_SIZE)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.put(SensorPacketDecoder.SUPPORTED_VERSION.toByte())
        buf.put(point.code.toByte())
        buf.putShort((seq and 0xFFFF).toShort())
        buf.putInt((t0Us and 0xFFFF_FFFFL).toInt())
        buf.putShort(dtUs.toShort())
        buf.put(samples.size.toByte())
        buf.put((accel.code or (gyro.code shl 2)).toByte())
        for (s in samples) {
            buf.putShort(s.ax).putShort(s.ay).putShort(s.az).putShort(s.gx).putShort(s.gy).putShort(s.gz)
        }
        return buf.array()
    }

    /** How many samples fit in one notification with this ATT MTU. */
    fun maxSamplesForMtu(mtu: Int): Int =
        ((mtu - 3 - SensorPacketDecoder.HEADER_SIZE) / SensorPacketDecoder.SAMPLE_SIZE)
            .coerceIn(0, SensorPacketDecoder.MAX_SAMPLES)
}
