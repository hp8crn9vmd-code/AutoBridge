package com.autobridge.app.aa

/**
 * Phone heat polling for the session (plan stage 3, ADR 0104): moved from CarLifeSession unchanged.
 * Status on every call (once a second), the headroom forecast no more often than [HEADROOM_POLL_MS] (more often PowerManager returns NaN).
 * Pure logic: time comes as a parameter, the caller writes the log.
 */
class ThermalMonitor(private val source: ThermalSource, val throttle: ThermalThrottle = ThermalThrottle()) {
    /** [oldStatus] - the previous status if it changed (otherwise null); [level] - the new offload step or null. */
    class Poll(val oldStatus: Int?, val level: ThermalLevel?)

    /** PowerManager.THERMAL_STATUS_* of the last poll. */
    var status = 0
        private set
    var headroom = Float.NaN
        private set
    private var headroomAt = NEVER

    fun poll(nowMs: Long): Poll {
        val s = source.status()
        if (headroomAt == NEVER || nowMs - headroomAt >= HEADROOM_POLL_MS) {
            headroomAt = nowMs
            headroom = source.headroom()
        }
        val old = if (s != status) status.also { status = s } else null
        return Poll(old, throttle.update(nowMs, s, headroom))
    }

    fun headroomText(): String = if (headroom.isNaN()) "н/д" else "%.2f".format(headroom)

    companion object {
        /** getThermalHeadroom returns NaN when called more than once a second, the 10 s forecast is enough once every 10 s. */
        const val HEADROOM_POLL_MS = 10_000L
        private const val NEVER = Long.MIN_VALUE

        /** PowerManager.THERMAL_STATUS_* in order. */
        private val NAMES = listOf("NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")

        fun name(status: Int): String = NAMES.getOrElse(status) { "$status" }
    }
}
