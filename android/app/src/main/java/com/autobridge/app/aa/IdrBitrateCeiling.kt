package com.autobridge.app.aa

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Encoder bitrate by keyframe size (Hyundai Tucson, Mobis CCNC, h242): on a moving map IDRs from
 * c2.qti.avc.encoder (VBR, 3.84 Mbit/s) grew every second 200 -> 712 KB, and after ~600 KB the HU went into a loop of
 * "repeat VIDEO_ENCODER_START -> EIO". An IDR larger than [limitBytes] - bitrate ×[downFactor] (not below [minBps]), and so on for
 * every such IDR; [calmCount] IDRs in a row smaller than [calmBytes] - back ×[upFactor] (not above [maxBps]).
 * Pure logic: does not touch the codec. Called from encoder threads (transcoder and placeholder), hence synchronized.
 */
class IdrBitrateCeiling(
    private val maxBps: Int,
    private val minBps: Int = MIN_BPS,
    private val limitBytes: Int = LIMIT_BYTES,
    private val calmBytes: Int = CALM_BYTES,
    private val calmCount: Int = CALM_COUNT,
    private val downFactor: Double = DOWN_FACTOR,
    private val upFactor: Double = UP_FACTOR,
) {
    /** Current target bitrate, bit/s. */
    @Volatile var current = maxBps
        private set

    private var calm = 0

    /** IDR above the limit while the bitrate is already at the floor: how many in a row (for one log line, not every frame). */
    var stuckAtFloor = 0
        private set

    /** The next IDR of [size] bytes. Returns the new bitrate if it changed, otherwise null. */
    @Synchronized
    fun onKeyFrame(size: Int): Int? {
        if (size > limitBytes) {
            calm = 0
            val target = max(minBps, (current * downFactor).roundToInt())
            if (target >= current) {
                stuckAtFloor++
                return null
            }
            stuckAtFloor = 0
            current = target
            return target
        }
        stuckAtFloor = 0
        if (size >= calmBytes) {
            calm = 0
            return null
        }
        if (++calm < calmCount) return null
        calm = 0
        if (current >= maxBps) return null
        val target = min(maxBps, max(current + 1, (current * upFactor).roundToInt()))
        current = target
        return target
    }

    companion object {
        const val LIMIT_BYTES = 300 * 1024
        const val CALM_BYTES = 150 * 1024
        const val CALM_COUNT = 5
        const val MIN_BPS = 1_000_000
        const val DOWN_FACTOR = 0.7
        const val UP_FACTOR = 1.15
    }
}
