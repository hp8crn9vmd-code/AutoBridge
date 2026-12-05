package com.autobridge.app.aa

import com.autobridge.app.R

/**
 * The "Double touch from the HU" setting (developer section): whether to drop a repeated DOWN at the same point without UP.
 * Honda (h725, h864) sends DOWN, DOWN, UP with a 1–70 ms gap. Auto = any HU, but only a repeat no later than
 * [AUTO_WINDOW_MS]: on an HU that loses UP, the next tap at the same point comes later and passes.
 * Always = no window, Off = leave alone. The session reads the value on every event.
 */
enum class DupDownFilter(val titleRes: Int) {
    AUTO(R.string.dup_down_auto),
    ON(R.string.dup_down_on),
    OFF(R.string.dup_down_off);

    companion object {
        val DEFAULT = AUTO
        const val AUTO_WINDOW_MS = 150L

        /** By name from prefs; unknown/empty = default. */
        fun parse(key: String?): DupDownFilter = values().firstOrNull { it.name == key } ?: DEFAULT

        /** Whether to drop the DOWN: [sameHeld] - the previous DOWN of the same point is not released yet, [sinceDownMs] - how long ago. */
        fun drop(mode: DupDownFilter, sameHeld: Boolean, sinceDownMs: Long): Boolean = sameHeld && when (mode) {
            ON -> true
            OFF -> false
            AUTO -> sinceDownMs in 0..AUTO_WINDOW_MS
        }
    }
}
