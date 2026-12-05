package com.autobridge.app.aa

/**
 * Bridge mode: what the HU gets over CarLife. ANDROID_AUTO - bridge to the Android Auto HU server (disabled in AutoBridge),
 * DESKTOP - our own desktop on the phone's virtual display (needs activation from a PC, Android 13+).
 * The mode is taken at connection (host and session), not read on the fly.
 */
enum class BridgeMode(val key: String) {
    ANDROID_AUTO("aa"),
    DESKTOP("desktop");

    companion object {
        /**
         * AutoBridge: Android Auto is disabled, the only mode is our own desktop (DESKTOP).
         * The AA code stays for now (the desktop uses shared parts of AaBridgeCore) and is removed in stages.
         */
        const val AA_ENABLED = false

        /** AutoBridge: the default mode is our own desktop (AA disabled, see AA_ENABLED). */
        val DEFAULT = DESKTOP

        /** Trusted displays and activation permissions exist since Android 13; below that DESKTOP mode is unavailable. */
        const val DESKTOP_MIN_SDK = 33

        /** By key from prefs; unknown/empty = default. */
        fun parse(key: String?): BridgeMode = values().firstOrNull { it.key == key } ?: DEFAULT

        fun desktopSupported(sdk: Int) = sdk >= DESKTOP_MIN_SDK

        /** The mode actually applied: DESKTOP on Android below 13 is treated as Android Auto. */
        fun effective(stored: BridgeMode, sdk: Int): BridgeMode =
            if (stored == DESKTOP && !desktopSupported(sdk)) ANDROID_AUTO else stored

        /** A live host (grace after a USB break) suits a new session only of the same mode. */
        fun hostReusable(hostMode: BridgeMode, wanted: BridgeMode) = hostMode == wanted
    }
}
