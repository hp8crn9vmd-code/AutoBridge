package com.autobridge.app.link.car

/**
 * Drops a repeated car link report: ACL_CONNECTED and CDM presence ([CarPresenceService]) both fire for the same trip.
 * A report with the same state ([accept] `up`) within [windowMs] of the last accepted one is a duplicate; a change of
 * state is always accepted. Pure logic, time from the caller (elapsedRealtime).
 */
class LinkDedup(private val windowMs: Long = 10_000L) {
    private var lastUp: Boolean? = null
    private var lastMs = 0L

    @Synchronized
    fun accept(up: Boolean, nowMs: Long): Boolean {
        if (lastUp == up && nowMs - lastMs in 0 until windowMs) return false
        lastUp = up
        lastMs = nowMs
        return true
    }
}
