package com.autobridge.app.aa

import com.autobridge.app.R

/**
 * The "Music sample rate" setting: Auto (48 kHz, 32 kHz for the Hyundai CN7 HU) or fixed for any HU.
 * The bridge fixes the rate at MEDIA INIT, so a change takes effect from the next INIT (connection or a new track).
 */
enum class MusicRate(val titleRes: Int, val hz: Int?) {
    AUTO(R.string.mrate_auto, null),
    HZ48(R.string.mrate_48, 48000),
    HZ44(R.string.mrate_44, 44100),
    HZ32(R.string.mrate_32, 32000),
    HZ24(R.string.mrate_24, 24000),
    HZ22(R.string.mrate_22, 22050);

    companion object {
        val DEFAULT = AUTO

        /** By name from prefs; unknown/empty = default. */
        fun parse(key: String?): MusicRate = values().firstOrNull { it.name == key } ?: DEFAULT
    }
}
