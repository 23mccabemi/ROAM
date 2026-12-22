package com.michael.roam.radio

/**
 * Decides how to look for a radio that's gone. Direct tries are quick but end by themselves. A patient one is handed to
 * the Bluetooth chip, which keeps listening while the phone sleeps, so nearly all the waiting happens there and not on
 * timers, which stop when the phone does.
 */
internal class Retry {
    private var failures = 0
    private var brief = 0
    private var badKeys = 0

    /** Direct first, then patient, then one direct in between for phones where the patient kind never fires. */
    val patient: Boolean get() = failures % 2 == 1

    /** Once can be bad reception. Twice without a working connection between means the pairing is no good. */
    val pairingBroken: Boolean get() = badKeys >= 2

    fun worked() = reset()

    fun reset() { failures = 0; brief = 0; badKeys = 0 }

    fun failed(tookMs: Long, keyMismatch: Boolean) {
        failures++
        if (tookMs < BRIEF_MS) brief++ else brief = 0
        if (keyMismatch) badKeys++
    }

    /** Pause before the next try. Long ones are only for a radio that answers and then fails at once, over and over. */
    fun waitMs(restarting: Boolean): Long = when {
        restarting -> 3_000L
        pairingBroken -> SLOW_MS
        brief == 0 -> 1_000L
        else -> (2_000L shl (brief - 1).coerceAtMost(5)).coerceAtMost(60_000L)
    }

    companion object {
        const val SLOW_MS = 3 * 60_000L
        private const val BRIEF_MS = 10_000L
    }
}
