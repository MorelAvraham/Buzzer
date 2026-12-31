package il.ac.huji.buzzer.fake

import il.ac.huji.buzzer.ble.AccelRange
import il.ac.huji.buzzer.ble.GyroRange
import il.ac.huji.buzzer.ble.RawSample
import il.ac.huji.buzzer.ble.SensorPacketEncoder
import il.ac.huji.buzzer.ble.SensorPoint
import il.ac.huji.buzzer.ble.SleeveStatus
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The parts of the fake sleeve that do not need Android, so they can be tested on a laptop.
 * Nothing here is a measurement. The motion is made up so the app has something to record.
 */

/**
 * A made-up board clock in microseconds, 32 bits, like the real board.
 * It starts near the wrap and runs a little fast, so the app's wrap handling and clock rate
 * correction are used for real.
 */
class FakeBoardClock(
    private val offsetUs: Long = 4_200_000_000L, // wraps about 95 s after phone time 0
    private val driftPpm: Double = 50.0,
) {
    /** Board time for a phone clock time [phoneUs], before the 32-bit wrap. */
    fun unwrappedUs(phoneUs: Long): Long = (phoneUs * (1 + driftPpm * 1e-6)).toLong() + offsetUs

    fun boardUs(phoneUs: Long): Long = unwrappedUs(phoneUs) and 0xFFFF_FFFFL
}

/** Made-up hand motion: still, with a wrist snap every [shotEveryS] seconds. Every sixth snap is faster, to try the comparison. */
class FakeMotion(
    private val shotEveryS: Double = 4.0,
    private val snapPeakDps: Double = 800.0,
    private val fastSnapPeakDps: Double = 1_200.0,
) {
    val accel = AccelRange.G8
    val gyro = GyroRange.DPS2000

    /** One sample at board time [tUs] (unwrapped). */
    fun sample(tUs: Long): RawSample {
        val t = tUs / 1e6
        val phase = t % shotEveryS - shotEveryS / 2 // the snap is in the middle of each period
        val pulse = exp(-0.5 * (phase / 0.04) * (phase / 0.04))
        val wobble = 0.05 * sin(2 * Math.PI * 1.3 * t)
        val peak = if ((t / shotEveryS).toLong() % 6 == 5L) fastSnapPeakDps else snapPeakDps
        val gz = peak * pulse + 5 * wobble
        val gx = 0.2 * peak * pulse
        val axG = 1.5 * pulse + wobble
        val azG = 1.0 + 0.5 * pulse
        return RawSample(
            ax = toRaw(axG * 1000 / ACCEL_MG_PER_LSB),
            ay = toRaw(wobble * 1000 / ACCEL_MG_PER_LSB),
            az = toRaw(azG * 1000 / ACCEL_MG_PER_LSB),
            gx = toRaw(gx * 1000 / GYRO_MDPS_PER_LSB),
            gy = toRaw(wobble * 1000 / GYRO_MDPS_PER_LSB),
            gz = toRaw(gz * 1000 / GYRO_MDPS_PER_LSB),
        )
    }

    private fun toRaw(v: Double): Short = v.roundToInt().coerceIn(-32768, 32767).toShort()

    private companion object {
        const val ACCEL_MG_PER_LSB = 0.244 // ±8 g
        const val GYRO_MDPS_PER_LSB = 70.0 // ±2000 dps
    }
}

/**
 * Turns time into sensor packets, like the FIFO of the real sensor: a packet goes out when a full
 * batch of samples is ready. The batch is about 50 ms of data, at most what fits in one notification.
 */
class FakeStream(
    val rateHz: Int,
    private val startBoardUs: Long,
    private val motion: FakeMotion = FakeMotion(),
    private val point: SensorPoint = SensorPoint.HAND,
) {
    val dtUs: Int = (1_000_000.0 / rateHz).roundToInt()
    private var nextIndex = 0L
    var seq = 0
        private set

    fun batchSize(maxSamples: Int): Int = (rateHz / 20).coerceIn(1, maxSamples)

    /** Packets for all full batches due at unwrapped board time [boardNowUs]. */
    fun due(boardNowUs: Long, maxSamples: Int): List<ByteArray> {
        require(maxSamples >= 1) { "the MTU is too small for one sample" }
        val batch = batchSize(maxSamples)
        val packets = ArrayList<ByteArray>()
        while (true) {
            val t0 = startBoardUs + nextIndex * dtUs
            val lastOfBatch = t0 + (batch - 1).toLong() * dtUs
            if (lastOfBatch > boardNowUs) break
            val samples = List(batch) { motion.sample(t0 + it.toLong() * dtUs) }
            packets.add(SensorPacketEncoder.encode(seq, point, t0, dtUs, motion.accel, motion.gyro, samples))
            seq = (seq + 1) and 0xFFFF
            nextIndex += batch
        }
        return packets
    }
}

/**
 * The report of the fake sleeve about itself: a hand sensor that always answers. Its firmware is 0.0.0,
 * which no real board has, so a recording shows that it came from a phone.
 */
fun fakeStatus(streamingHz: Int?, packetsDropped: Long): SleeveStatus = SleeveStatus(
    firmware = FAKE_FIRMWARE,
    points = 1,
    sensors = setOf(SensorPoint.HAND),
    rateHz = streamingHz ?: 0,
    dropped = listOf(packetsDropped.coerceIn(0, 0xFFFF).toInt(), 0, 0),
    overruns = listOf(0, 0, 0),
)

const val FAKE_FIRMWARE = "0.0.0"

/** Commands the phone writes to the Control characteristic (firmware/README.md). */
sealed interface FakeCommand {
    data class Start(val rateHz: Int) : FakeCommand
    data object Stop : FakeCommand
    data class Vibrate(val point: Int, val durationMs: Int, val strength: Int) : FakeCommand
    data class Ping(val phoneMsEcho: Long) : FakeCommand
    data class Unknown(val bytes: ByteArray) : FakeCommand

    companion object {
        fun parse(bytes: ByteArray): FakeCommand {
            if (bytes.isEmpty()) return Unknown(bytes)
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return when (bytes[0].toInt()) {
                0x01 -> if (bytes.size == 3) Start(buf.getShort(1).toInt() and 0xFFFF) else Unknown(bytes)
                0x02 -> if (bytes.size == 1) Stop else Unknown(bytes)
                0x10 -> if (bytes.size == 5) {
                    Vibrate(bytes[1].toInt() and 0xFF, buf.getShort(2).toInt() and 0xFFFF, bytes[4].toInt() and 0xFF)
                } else {
                    Unknown(bytes)
                }
                0x20 -> if (bytes.size == 5) Ping(buf.getInt(1).toLong() and 0xFFFF_FFFFL) else Unknown(bytes)
                else -> Unknown(bytes)
            }
        }

        /** The reply to a ping, on Status: 0x20, the phone time from the request, the board time. */
        fun pingReply(phoneMsEcho: Long, boardUs: Long): ByteArray =
            ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
                .put(0x20)
                .putInt(phoneMsEcho.toInt())
                .putInt((boardUs and 0xFFFF_FFFFL).toInt())
                .array()
    }
}
