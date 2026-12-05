package com.autobridge.app.dex

/**
 * h1318: launcher navigator voice from a separate AudioMix (48 kHz stereo PCM16 LE) -> mono 16 kHz PCM16 LE,
 * like the SPEECH channel (CarLife VR_INIT 16000/1/16). Stereo is averaged, 48 -> 16 kHz - 3:1 decimation after
 * a triangular LPF [1 2 3 3 2 1]/12 (a zero at 16 kHz kills speech mirror frequencies, DC gain 1).
 * Window state and decimation phase carry over between calls: buffer boundaries produce no seam.
 */
internal class NavPcmDownmix {
    private val window = IntArray(TAPS.size)
    private var phase = 0

    /** [stereo] - a whole number of stereo frames (multiple of 4 bytes); output is 2 bytes per every 3 frames, the phase remainder accumulates. */
    fun process(stereo: ByteArray, length: Int = stereo.size): ByteArray {
        require(length in 0..stereo.size && length % 4 == 0) { "нужны целые стерео-кадры PCM16" }
        val frames = length / 4
        val out = ByteArray(((phase + frames) / DECIMATION) * 2)
        var o = 0
        for (f in 0 until frames) {
            val l = sample(stereo, f * 4)
            val r = sample(stereo, f * 4 + 2)
            System.arraycopy(window, 1, window, 0, window.size - 1)
            window[window.size - 1] = (l + r) shr 1
            if (++phase < DECIMATION) continue
            phase = 0
            var acc = 0
            for (i in TAPS.indices) acc += window[i] * TAPS[i]
            val v = (acc / TAP_SUM).coerceIn(-32768, 32767)
            out[o++] = v.toByte()
            out[o++] = (v shr 8).toByte()
        }
        return out
    }

    private fun sample(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xFF) or (b[i + 1].toInt() shl 8)

    private companion object {
        const val DECIMATION = 3
        val TAPS = intArrayOf(1, 2, 3, 3, 2, 1)
        const val TAP_SUM = 12
    }
}
