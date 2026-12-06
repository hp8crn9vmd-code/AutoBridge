// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.dex

import android.os.SystemClock

/** Main-looper retry budget for one CarLife connection, independent of Activity recreation. */
internal class DesktopRecoveryPolicy {
    @ConsistentCopyVisibility
    data class Attempt internal constructor(val token: Long, val number: Int, val delayMs: Long)
    private var serial = 0L
    private var attempts = 0
    private var pending: Attempt? = null
    private var lastAttemptAt = 0L

    /** Only a new transport session resets the budget; a recovered frame does not. */
    fun newConnection() {
        cancel()
        attempts = 0
    }

    /**
     * With [renew], a desktop that lived [LIVED_MS] after the last attempt gets a fresh budget
     * (h1598: vivo kills the VDM host on every screen toggle). Other failures keep [DELAYS_MS].size attempts per connection
     * (ADR 0102: 1 s, 3 s, then 8 s for a slow host restart).
     */
    fun begin(eligible: Boolean, nowMs: Long = SystemClock.elapsedRealtime(), renew: Boolean = false): Attempt? {
        if (!eligible || pending != null) return null
        if (renew && attempts > 0 && nowMs - lastAttemptAt >= LIVED_MS) attempts = 0
        if (attempts >= DELAYS_MS.size) return null
        attempts++
        lastAttemptAt = nowMs
        return Attempt(++serial, attempts, DELAYS_MS[attempts - 1]).also { pending = it }
    }

    fun isCurrent(attempt: Attempt): Boolean = pending === attempt

    fun consume(attempt: Attempt): Boolean {
        if (!isCurrent(attempt)) return false
        pending = null
        return true
    }

    /** Stop/detach cancels a queued callback without manufacturing another retry budget. */
    fun cancel() { pending = null; serial++ }

    internal companion object {
        const val LIVED_MS = 30_000L
        val DELAYS_MS = longArrayOf(1_000L, 3_000L, 8_000L)
    }
}
