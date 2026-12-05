package com.autobridge.app.aa

import com.autobridge.app.R

/**
 * The "Navigator prompts" setting ("Audio and microphone", h1318, ADR 0071), three modes.
 * VR = AA speech on channel 5 without NAVI=1, like a Baidu assistant reply: music stops both for the navigator and for Alice.
 * TTS = channel 4, MODULE_STATUS NAVI=1: the HU ducks music under the navigator and stops it for Alice.
 * MIX = on the desktop the navigator voice goes together with music in MEDIA, without a separate nav mix (as before 4.3.4);
 * in AA projection it behaves like TTS. The bridge reads the value on every speech packet, MIX on the desktop - when audio capture starts.
 */
enum class NavChannel(val titleRes: Int, val subRes: Int) {
    VR(R.string.navch_vr, R.string.navch_vr_sub),
    TTS(R.string.navch_tts, R.string.navch_tts_sub),
    MIX(R.string.navch_mix, R.string.navch_mix_sub);

    /** Whether to open a separate navigator voice mix on the desktop (DesktopAudioLoopback.withNav). */
    val separateNavMix: Boolean get() = this != MIX

    companion object {
        /** TTS: on HSAE (h1455) and CN7 (h1452) a VR stream pauses or breaks the music, ADR 0066. VR and MIX - manually. */
        val DEFAULT = TTS

        /** By name from prefs; unknown/empty = default. */
        fun parse(key: String?): NavChannel = values().firstOrNull { it.name == key } ?: DEFAULT
    }
}
