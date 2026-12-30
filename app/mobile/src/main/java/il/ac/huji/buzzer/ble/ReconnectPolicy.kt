package il.ac.huji.buzzer.ble

/**
 * When to try the sleeve again after a drop, and how long to wait.
 *
 * A first connection gives up after [maxRetries] extra tries. A recording keeps trying, because
 * the session state stays on the phone and the player should not lose the rest of the set.
 */
class ReconnectPolicy(
    val maxRetries: Int = 3,
    val maxDelayMs: Long = 8_000L,
    /** Extra wait after Android's catch-all GATT 133, which often needs the stack to settle. */
    val gatt133ExtraMs: Long = 600L,
) {
    fun shouldRetry(retriesSoFar: Int, sessionHold: Boolean): Boolean =
        sessionHold || retriesSoFar < maxRetries

    /** Wait before try [retry] (1, 2, 3, …). Doubles from 1 s and stops at [maxDelayMs]. */
    fun delayMs(retry: Int, status: Int = 0): Long {
        val shift = (retry - 1).coerceIn(0, 16)
        val base = (1_000L shl shift).coerceAtMost(maxDelayMs)
        return if (status == GATT_133) base + gatt133ExtraMs else base
    }

    companion object {
        const val GATT_133 = 133
    }
}
