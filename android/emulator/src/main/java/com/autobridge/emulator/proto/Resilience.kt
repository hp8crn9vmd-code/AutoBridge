package com.autobridge.emulator.proto

/**
 * Reconnect pacing like a real head unit: a quick retry after one failure, longer pauses while the phone keeps failing,
 * back to quick once a session shows a picture. Not thread-safe: main thread only.
 */
class ReconnectBackoff {
    private var failures = 0

    fun nextDelayMs(): Long = DELAYS_MS[minOf(failures++, DELAYS_MS.size - 1)]

    /** A session reached a picture: the link works, the next drop gets the quick retry again. */
    fun reset() { failures = 0 }

    companion object {
        val DELAYS_MS = longArrayOf(1_500, 3_000, 6_000, 10_000)
    }
}

/**
 * The video decoder failing on a damaged frame is recovered locally (new decoder, wait for the next IDR) instead of
 * ending the whole session; only [MAX_FAILURES] failures inside [WINDOW_MS] mean the stream itself is broken.
 */
class DecoderRecovery(private val now: () -> Long) {
    private val failures = ArrayDeque<Long>()
    var resets = 0
        private set

    /** true = recover and go on; false = give up (the caller ends the session). */
    fun onFailure(): Boolean {
        val t = now()
        failures.addLast(t)
        while (failures.isNotEmpty() && t - failures.first() > WINDOW_MS) failures.removeFirst()
        if (failures.size > MAX_FAILURES) return false
        resets++
        return true
    }

    companion object {
        const val MAX_FAILURES = 5
        const val WINDOW_MS = 10_000L
    }
}
