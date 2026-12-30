package il.ac.huji.buzzer.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A stream that stops, including one that never started sending. */
class StreamWatchTest {
    @Test
    fun packetsThatStopAreAStall() {
        assertFalse(
            StreamWatch.isSilent(
                connected = true, streaming = true,
                lastPacketMs = 10_000.0, streamingSinceMs = 9_000.0,
                nowMs = 10_000.0 + StreamWatch.SILENT_AFTER_MS,
            ),
        )
        assertTrue(
            StreamWatch.isSilent(
                connected = true, streaming = true,
                lastPacketMs = 10_000.0, streamingSinceMs = 9_000.0,
                nowMs = 10_001.0 + StreamWatch.SILENT_AFTER_MS,
            ),
        )
    }

    @Test
    fun streamingWithNoPacketAtAllIsAStallAfterTheWait() {
        assertFalse(
            StreamWatch.isSilent(
                connected = true, streaming = true,
                lastPacketMs = null, streamingSinceMs = 5_000.0,
                nowMs = 5_000.0 + StreamWatch.SILENT_AFTER_MS,
            ),
        )
        assertTrue(
            StreamWatch.isSilent(
                connected = true, streaming = true,
                lastPacketMs = null, streamingSinceMs = 5_000.0,
                nowMs = 5_001.0 + StreamWatch.SILENT_AFTER_MS,
            ),
        )
    }

    @Test
    fun noStallWhenNothingWasAskedOrTheLinkIsDown() {
        assertFalse(
            StreamWatch.isSilent(
                connected = true, streaming = false,
                lastPacketMs = 1.0, streamingSinceMs = 1.0, nowMs = 99_000.0,
            ),
        )
        assertFalse(
            StreamWatch.isSilent(
                connected = false, streaming = true,
                lastPacketMs = 1.0, streamingSinceMs = 1.0, nowMs = 99_000.0,
            ),
        )
    }
}
