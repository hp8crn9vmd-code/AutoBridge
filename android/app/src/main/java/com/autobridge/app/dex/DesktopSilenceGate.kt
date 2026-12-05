package com.autobridge.app.dex

/**
 * Desktop audio capture runs continuously, even when the phone is silent. Silence is not sent to the HU (h913):
 * the first MEDIA_DATA yields MEDIA INIT + MODULE_STATUS MUSIC=1, and VW BT 3816 switches from the radio
 * to the CarLife source on connect. The MEDIA channel is opened on the first audible buffer and closed (MEDIA PAUSE + MUSIC=0)
 * after [holdMs] of silence; pauses between tracks are shorter and do not drop the channel.
 */
internal class DesktopSilenceGate(private val holdMs: Long = HOLD_MS) {
    enum class Step { DROP, START, SEND, STOP }

    var active = false
        private set
    private var lastSoundMs = 0L

    fun step(audible: Boolean, nowMs: Long): Step {
        if (audible) {
            lastSoundMs = nowMs
            if (active) return Step.SEND
            active = true
            return Step.START
        }
        if (!active) return Step.DROP
        if (nowMs - lastSoundMs >= holdMs) {
            active = false
            return Step.STOP
        }
        return Step.SEND
    }

    companion object {
        const val HOLD_MS = 5_000L
        /** Audibility threshold, about -66 dBFS: zeros and dither count as silence. */
        const val AUDIBLE_LEVEL = 16

        /** Whether 16-bit little-endian PCM has at least one sample louder than [AUDIBLE_LEVEL]. */
        fun audible(pcm: ByteArray): Boolean {
            var i = 0
            while (i + 1 < pcm.size) {
                val s = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
                if (s > AUDIBLE_LEVEL || s < -AUDIBLE_LEVEL) return true
                i += 2
            }
            return false
        }
    }
}
