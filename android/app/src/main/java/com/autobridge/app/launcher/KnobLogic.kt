package com.autobridge.app.launcher

/** What the launcher does on the HU knob and buttons. Pure logic, no Android. */
enum class Knob { NEXT, PREVIOUS, UP, DOWN, LEFT, RIGHT, OK, HOME, NAVI, MUSIC }

object KnobLogic {
    /** Android keycode -> action; null - the launcher does not take the key (BACK goes into the window via inject, volume - to the HU). */
    fun forKey(keycode: Int): Knob? = when (keycode) {
        19 -> Knob.UP
        20 -> Knob.DOWN
        21 -> Knob.LEFT
        22 -> Knob.RIGHT
        23, 66, 160 -> Knob.OK // DPAD_CENTER, ENTER, NUMPAD_ENTER
        3 -> Knob.HOME
        65538 -> Knob.NAVI // AA NAVIGATION from AaBridge.HARD_KEY_TO_ANDROID
        209 -> Knob.MUSIC
        else -> null
    }

    fun forRotary(delta: Int): Knob? = when {
        delta > 0 -> Knob.NEXT
        delta < 0 -> Knob.PREVIOUS
        else -> null
    }

    /**
     * A key for a third-party app in a full-area window: rotation - down/up arrows (phone apps
     * do not know the knob), tilts - arrows, OK - DPAD_CENTER. null - the action stays with the launcher (HOME/NAVI/MUSIC).
     */
    fun windowKey(k: Knob): Int? = when (k) {
        Knob.NEXT, Knob.DOWN -> 20
        Knob.PREVIOUS, Knob.UP -> 19
        Knob.LEFT -> 21
        Knob.RIGHT -> 22
        Knob.OK -> 23
        else -> null
    }

    /** Double "Home" window, ms: enough for two presses in a row, but not catching two separate returns home. */
    const val DOUBLE_HOME_MS = 700L

    /**
     * A second "Home" in a row - exit to the HU menu (ADR 0048). The HU sends one code per press without a release, a hold cannot be
     * told apart; [previousMs] = 0 - there was no previous press or it has already counted as a double.
     */
    fun doubleHome(previousMs: Long, nowMs: Long): Boolean = previousMs > 0 && nowMs - previousMs in 0..DOUBLE_HOME_MS

    /** Focus movement: the first one after a touch only shows the frame without moving it (as in AA). */
    fun moves(k: Knob) = k in setOf(Knob.NEXT, Knob.PREVIOUS, Knob.UP, Knob.DOWN, Knob.LEFT, Knob.RIGHT)
}
