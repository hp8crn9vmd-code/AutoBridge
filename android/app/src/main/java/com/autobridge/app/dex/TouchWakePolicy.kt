package com.autobridge.app.dex

/**
 * h1151: on Android 13–15 injectInputEvent is dropped while the phone sleeps, and a uinput touchscreen is not available everywhere
 * (A13: shell lacks ASSOCIATE_INPUT_DEVICE_TO_DISPLAY, no activation host). Then the first desktop touch
 * wakes the phone with KEYCODE_WAKEUP (the system lets wake keys through even in sleep), the gesture waits for wake-up and goes as before.
 * h1052: Samsung (S21U, A15) lets input through in sleep, and waking on every touch is annoying - Samsung is not woken.
 * The inject result cannot tell them apart: InputDispatcher reports input dropped by policy as SUCCEEDED.
 * On A16+ interactivity is per display, no need to wake.
 */
internal object TouchWakePolicy {
    const val MAX_SDK = 35
    /** How long to wait for wake-up while holding the gesture. */
    const val WAIT_MS = 800L
    /** After isInteractive Android still propagates the new state to input (Notifier -> InputManager.setInteractive). */
    const val SETTLE_MS = 60L

    /** Firmware that lets inject through to a separate screen while the phone sleeps. */
    fun passesInputAsleep(manufacturer: String?): Boolean = manufacturer.equals("samsung", ignoreCase = true)

    fun shouldWake(sdk: Int, isDown: Boolean, interactive: Boolean?, manufacturer: String?): Boolean =
        sdk <= MAX_SDK && isDown && interactive == false && !passesInputAsleep(manufacturer)
}
