package com.autobridge.app.dex

/**
 * Knob and HU buttons in desktop mode. Our launcher lives in the app process and takes them directly,
 * without injecting into the display (ADR 0024): knob rotation has no Android equivalent without meta keys, and NAVI/MUSIC/HOME
 * mean launcher actions, not keys. No receiver (third-party launcher, activity not on screen) - the old path.
 */
object DesktopKeys {
    interface Sink {
        /** Knob rotation: delta > 0 clockwise. false - not taken, the caller decides. Any thread. */
        fun rotate(delta: Int): Boolean
        /** Android keycode from the bridge (AaBridge.HARD_KEY_TO_ANDROID). false - not taken. Any thread. */
        fun key(keycode: Int): Boolean
        /** Voice button: Alice panel in the launcher. false - not taken (third-party launcher, activity not on screen). Any thread. */
        fun voice(): Boolean
    }

    @Volatile var sink: Sink? = null

    /** The launcher's left rail for swiping on the HU screen ([com.autobridge.app.aa.RailSwipe], ADR 0062). */
    interface Rail {
        /** true - rail hidden, false - visible, null - nothing to hide (third-party launcher, activity not on screen, portrait). Any thread. */
        fun hidden(): Boolean?
        /** Hide or restore the rail. Any thread. */
        fun setHidden(hide: Boolean)
    }

    @Volatile var rail: Rail? = null

    /**
     * Key press into the desktop display by the activation process (shell on Xiaomi lacks INJECT_EVENTS). Needed for Gemini:
     * KEYCODE_VOICE_ASSIST opens the default assistant natively, like a long power press. null - no session.
     */
    @Volatile var injectKey: ((Int) -> Unit)? = null

    /**
     * "−"/"+" volume buttons of the portrait launcher's bottom rail: the same STREAM_MUSIC step as the two-finger gesture
     * ([DesktopMediaControl.adjustVolume]). steps: +1 louder, -1 quieter. null - no session. Any thread.
     */
    @Volatile var adjustVolume: ((Int) -> Unit)? = null

    /** Alice panel opened (true) / closed: the bridge sends MODULE_STATUS VR to the HU. null - no session. Any thread. */
    @Volatile var voiceStatus: ((Boolean) -> Unit)? = null
}
