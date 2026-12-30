package il.ac.huji.buzzer.ble

/**
 * Notices when the sleeve should be sending and nothing arrives.
 *
 * The link can stay up while the board has stopped, and a stream that never produced a first
 * packet looks the same as a healthy wait unless the start time is kept.
 */
object StreamWatch {
    /** Data that stops for longer than this is shown as a problem, even if the link is still up. */
    const val SILENT_AFTER_MS = 2_000.0

    fun isSilent(
        connected: Boolean,
        streaming: Boolean,
        lastPacketMs: Double?,
        streamingSinceMs: Double?,
        nowMs: Double,
        silentAfterMs: Double = SILENT_AFTER_MS,
    ): Boolean {
        if (!connected || !streaming) return false
        val mark = lastPacketMs ?: streamingSinceMs ?: return false
        return nowMs - mark > silentAfterMs
    }
}
