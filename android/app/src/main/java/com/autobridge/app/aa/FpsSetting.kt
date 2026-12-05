package com.autobridge.app.aa

import com.autobridge.app.R

/**
 * The "Frame rate" setting: Auto (as the HU asks in VIDEO_ENCODER_INIT) or fixed; default Auto.
 * Read once per connection (SessionConfig), has no effect in passthrough.
 */
enum class FpsSetting(val titleRes: Int, val subRes: Int, val fixed: Int?) {
    AUTO(R.string.fps_auto_title, R.string.fps_auto_sub, null),
    FPS15(R.string.fps_15_title, R.string.fps_15_sub, 15),
    FPS30(R.string.fps_30_title, R.string.fps_30_sub, 30),
    FPS60(R.string.fps_60_title, R.string.fps_60_sub, 60);

    companion object {
        val DEFAULT = AUTO

        /** By name from prefs; unknown/empty = default. */
        fun parse(key: String?): FpsSetting = values().firstOrNull { it.name == key } ?: DEFAULT
    }
}

/**
 * Frame gate before the encoder: decides by timestamps whether to pass a frame. An encoder with Surface input encodes
 * every swap, so KEY_FRAME_RATE does not limit the rate - only this gate cuts it.
 * By default a target >= 30 (or <= 0) passes everything; the desktop's direct Surface sets limitHighFps=true.
 * For AA: AA input is never faster than 30, and a timestamp tolerance at 30/30 would lose frames
 * to input jitter. Below 30 - a slot grid: a slot every period, a frame is taken from half a period before the slot onward.
 * Called from one thread (GL relay); targetFps may be changed from any.
 */
class FrameGate(initialFps: Int, private val limitHighFps: Boolean = false) {
    @Volatile var targetFps: Int = initialFps
    private var nextNs = NONE

    /** true = pass the frame, false = skip. */
    fun shouldEmit(nowNs: Long): Boolean {
        val fps = targetFps
        if (fps <= 0 || (!limitHighFps && fps >= PASS_ALL_FPS)) {
            nextNs = NONE           // when switching to a lower target the grid starts over
            return true
        }
        val period = 1_000_000_000L / fps
        if (nextNs == NONE) {
            nextNs = nowNs + period
            return true
        }
        // High-refresh desktop input needs a narrow rounding tolerance, not AA's
        // half-period jitter allowance (which can emit adjacent fast frames).
        val tolerance = if (limitHighFps) minOf(1_000_000L, period / 2) else period / 2
        if (nowNs < nextNs - tolerance) return false
        nextNs += period
        if (nowNs - nextNs > period) nextNs = nowNs + period     // fell behind by more than a period (input slower than the target): grid starts over
        return true
    }

    /** Target rate period in ns (0 = unlimited). */
    fun periodNs(): Long = targetFps.let { if (it <= 0) 0L else 1_000_000_000L / it }

    /** New AA session: the first frame is passed right away. */
    fun reset() {
        nextNs = NONE
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
        const val PASS_ALL_FPS = 30
    }
}
