package com.autobridge.app.aa

import com.autobridge.app.R

/**
 * Experimental "Silence before prompt" setting (developer section): how many milliseconds of zeros the bridge
 * sends to CarLife right after TTS_INIT so the HU can open audio before speech starts. Auto = 400 ms on VW
 * (20082120/20082122/20082134, h222), none on other HUs; prompts on the VR channel - 400 ms on all HUs (ADR 0078).
 * An explicit value applies to any HU and both channels, "None" = off. The bridge reads the value on every INIT.
 */
enum class TtsPreroll(val titleRes: Int, val ms: Int?) {
    AUTO(R.string.tpreroll_auto, null),
    MS0(R.string.tpreroll_0, 0),
    MS100(R.string.tpreroll_100, 100),
    MS200(R.string.tpreroll_200, 200),
    MS400(R.string.tpreroll_400, 400);

    companion object {
        val DEFAULT = AUTO

        /** By name from prefs; unknown/empty = default. */
        fun parse(key: String?): TtsPreroll = values().firstOrNull { it.name == key } ?: DEFAULT
    }
}
