package com.autobridge.app.aa

/** Phone heat source (on the device - PhoneThermal over PowerManager; in JVM tests - a stub). */
interface ThermalSource {
    /** PowerManager.THERMAL_STATUS_* (0 = NONE). */
    fun status(): Int

    /** getThermalHeadroom forecast for 10 s (1.0 = SEVERE), NaN = unavailable. */
    fun headroom(): Float

    object NONE : ThermalSource {
        override fun status() = 0
        override fun headroom() = Float.NaN
    }
}

/**
 * Transcoding offload step by phone heat. [fpsCap] - encoder rate cap (null = unlimited),
 * [bitrateFraction] - fraction of the mode's bitrate cap.
 */
enum class ThermalLevel(val fpsCap: Int?, val bitrateFraction: Double) {
    NORMAL(null, 1.0),
    WARM(20, 0.75),
    HOT(15, 0.5),
}

/**
 * Transcoding offload by heat (complaints: the phone overheats on a trip). Input - PowerManager status
 * (getCurrentThermalStatus: 0 NONE .. 6 SHUTDOWN) and the getThermalHeadroom forecast (1.0 = SEVERE, NaN = unknown).
 * MODERATE or forecast >= [WARM_HEADROOM] - [ThermalLevel.WARM], SEVERE and above - [ThermalLevel.HOT].
 * Down (more offload) - immediately; back - one step at a time and only if lower for [RELAX_MS] in a row,
 * so the rate does not jump back and forth at a status boundary. Pure logic: time comes as a parameter. [update] - from one thread.
 */
class ThermalThrottle(private val relaxMs: Long = RELAX_MS) {
    /** Read from any thread ([capFps] from FRAME_RATE_CHANGE handling and transcoder creation). */
    @Volatile var level = ThermalLevel.NORMAL
        private set

    /** The strongest step during the session and the time at/above NORMAL - for the summary. */
    var maxLevel = ThermalLevel.NORMAL
        private set
    var throttledMs = 0L
        private set

    private var lowerSinceMs = NEVER
    private var lastMs = NEVER

    /** Step from a single measurement, no hysteresis. */
    fun levelFor(status: Int, headroom: Float): ThermalLevel = when {
        status >= STATUS_SEVERE -> ThermalLevel.HOT
        status == STATUS_MODERATE -> ThermalLevel.WARM
        !headroom.isNaN() && headroom >= WARM_HEADROOM -> ThermalLevel.WARM
        else -> ThermalLevel.NORMAL
    }

    /** The next measurement. Returns the new step if it changed, otherwise null. */
    fun update(nowMs: Long, status: Int, headroom: Float): ThermalLevel? {
        if (lastMs != NEVER && level != ThermalLevel.NORMAL) throttledMs += maxOf(nowMs - lastMs, 0L)
        lastMs = nowMs
        val want = levelFor(status, headroom)
        if (want > level) {
            level = want
            lowerSinceMs = NEVER
            if (want > maxLevel) maxLevel = want
            return want
        }
        if (want == level) {
            lowerSinceMs = NEVER
            return null
        }
        if (lowerSinceMs == NEVER) lowerSinceMs = nowMs
        if (nowMs - lowerSinceMs < relaxMs) return null
        level = ThermalLevel.values()[level.ordinal - 1]
        lowerSinceMs = if (want < level) nowMs else NEVER      // one more step before want: wait relaxMs again
        return level
    }

    /** Rate accounting for heat: no higher than the step's cap. */
    fun capFps(fps: Int): Int = level.fpsCap?.let { minOf(fps, it) } ?: fps

    /** Bitrate cap accounting for heat. */
    fun capBitrate(ceilingBps: Int): Int = (ceilingBps * level.bitrateFraction).toInt()

    companion object {
        /** PowerManager.THERMAL_STATUS_* values. */
        const val STATUS_MODERATE = 2
        const val STATUS_SEVERE = 3

        /** 10 s forecast: this close to the SEVERE threshold - we already offload, without waiting for MODERATE. */
        const val WARM_HEADROOM = 0.85f
        const val RELAX_MS = 60_000L
        private const val NEVER = Long.MIN_VALUE
    }
}
