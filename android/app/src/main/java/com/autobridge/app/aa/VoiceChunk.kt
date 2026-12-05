package com.autobridge.app.aa

import com.autobridge.app.R

/**
 * Experimental "Voice packet size" setting (developer section): into what chunks the bridge cuts speech PCM
 * (assistant reply on VR, navigation prompts on TTS) before CarLife. Auto = 1024 B on VW CNS2 Delphi (h425),
 * on other HUs as Android Auto delivers it (up to CarlifeAudio.MAX_CHUNK). Sizes are multiples of 2 (mono PCM16).
 * The bridge reads the value on every speech packet, a change takes effect immediately.
 */
enum class VoiceChunk(val titleRes: Int, val bytes: Int?) {
    AUTO(R.string.vchunk_auto, null),
    B2048(R.string.vchunk_2048, 2048),
    B1024(R.string.vchunk_1024, 1024),
    B512(R.string.vchunk_512, 512);

    companion object {
        val DEFAULT = AUTO

        /** By name from prefs; unknown/empty = default. */
        fun parse(key: String?): VoiceChunk = values().firstOrNull { it.name == key } ?: DEFAULT
    }
}
