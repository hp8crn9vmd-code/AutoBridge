package com.autobridge.app.dex

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Software volume for audio over USB. AudioMix loopback / REMOTE_SUBMIX capture takes PCM before the stream volume,
 * so the phone's STREAM_MUSIC is not heard on the HU: the volume gesture (ADR 0038) moved the scale, but the sound did not change.
 * The gain is computed from the STREAM_MUSIC index and applied to PCM before sending to CarLife.
 */
internal object DesktopVolumeGain {
    /** Range from the minimal non-zero step to the maximum, dB. */
    const val RANGE_DB = 40f

    /** Volume index -> multiplier 0..1: 0 - silence, maximum - unchanged, linear in dB in between. */
    fun forIndex(index: Int, max: Int): Float {
        if (max <= 0 || index >= max) return 1f
        if (index <= 0) return 0f
        val v = index.toFloat() / max
        return 10f.pow(-RANGE_DB * (1f - v) / 20f)
    }

    /** 16-bit little-endian PCM in place. */
    fun apply(pcm: ByteArray, gain: Float) {
        if (gain >= 1f) return
        val q = (gain * 65536f).roundToInt() // 16.16 fixed point
        var i = 0
        while (i + 1 < pcm.size) {
            val s = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
            val out = ((s.toLong() * q) shr 16).toInt()
            pcm[i] = out.toByte()
            pcm[i + 1] = (out shr 8).toByte()
            i += 2
        }
    }
}
