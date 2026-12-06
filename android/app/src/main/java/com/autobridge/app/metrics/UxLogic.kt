package com.autobridge.app.metrics

/** Pure helpers of the user-experience measurements (ADR 0138): no Android types, so they are unit-tested. */
object UxLogic {
    /** A launcher frame longer than this is jank (about three missed frames at 60 Hz). */
    const val JANK_MS = 50L
    /** A frame longer than this is a freeze: the screen visibly stopped. */
    const val FREEZE_MS = 700L

    /** Counts launcher frame durations between samples; [take] returns and clears them. Thread-safe. */
    class Frames {
        private var frames = 0L
        private var jank = 0
        private var freezes = 0
        private var maxMs = 0L

        @Synchronized fun add(ms: Long) {
            frames++
            if (ms >= JANK_MS) jank++
            if (ms >= FREEZE_MS) freezes++
            if (ms > maxMs) maxMs = ms
        }

        data class Sample(val frames: Long, val jank: Int, val freezes: Int, val maxMs: Long)

        @Synchronized fun take(): Sample = Sample(frames, jank, freezes, maxMs).also { frames = 0; jank = 0; freezes = 0; maxMs = 0 }
    }

    /** ApplicationExitInfo.REASON_* as a short name; null for exits that say nothing about AutoBridge (the user, an update). */
    fun exitName(reason: Int): String? = when (reason) {
        4 -> "crash"          // REASON_CRASH
        5 -> "crash-native"   // REASON_CRASH_NATIVE
        6 -> "anr"            // REASON_ANR
        3 -> "low-memory"     // REASON_LOW_MEMORY
        2 -> "signaled"       // REASON_SIGNALED
        7 -> "init-failure"   // REASON_INITIALIZATION_FAILURE
        9 -> "excessive-resource" // REASON_EXCESSIVE_RESOURCE_USAGE
        12 -> "freezer"       // REASON_FREEZER
        13 -> "package-state" // REASON_PACKAGE_STATE_CHANGE
        else -> null          // exit-self, user requested/stopped, permission change, dependency died, other, unknown
    }

    /**
     * BatteryManager.BATTERY_PROPERTY_CURRENT_NOW to mA, positive while discharging. Vendors report µA or mA and either
     * sign: values over 20 000 in size are µA; the sign follows charging (charging -> negative).
     */
    fun currentMa(raw: Int, charging: Boolean): Double? {
        if (raw == 0 || raw == Int.MIN_VALUE) return null
        val ma = if (kotlin.math.abs(raw) > 20_000) raw / 1000.0 else raw.toDouble()
        val size = kotlin.math.abs(ma)
        return if (charging) -size else size
    }

    /** ComponentCallbacks2.TRIM_MEMORY_* as a short name. */
    fun trimName(level: Int): String = when (level) {
        5 -> "running-moderate"
        10 -> "running-low"
        15 -> "running-critical"
        20 -> "ui-hidden"
        40 -> "background"
        60 -> "moderate"
        80 -> "complete"
        else -> "level-$level"
    }
}
