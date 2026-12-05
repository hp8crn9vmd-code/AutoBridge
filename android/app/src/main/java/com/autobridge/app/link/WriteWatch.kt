package com.autobridge.app.link

/**
 * Write health of one writer (stage 4, ADR 0089): the link weakens before it breaks.
 * Before an EIO/timeout a write usually starts hanging for long: that shows here while the socket/USB is still alive.
 * A pure class: the caller supplies the time.
 */
class WriteWatch {
    private var startedAt = 0L
    private var busy = false
    private var maxMs = 0L

    @Synchronized fun begin(now: Long) {
        startedAt = now
        busy = true
    }

    @Synchronized fun end(now: Long) {
        if (!busy) return
        busy = false
        maxMs = maxOf(maxMs, now - startedAt)
    }

    /** How many ms the current write has been hanging; 0 - the writer is not writing now. */
    @Synchronized fun stallMs(now: Long): Long = if (busy) maxOf(0L, now - startedAt) else 0L

    /** The longest write since the last call (including the current one if it still hangs); resets the window. */
    @Synchronized fun takeMaxMs(now: Long): Long {
        val m = maxOf(maxMs, stallMs(now))
        maxMs = 0
        return m
    }
}
