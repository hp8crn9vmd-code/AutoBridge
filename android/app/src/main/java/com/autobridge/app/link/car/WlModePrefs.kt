package com.autobridge.app.link.car

import android.content.Context

/** The chosen wireless connection method ([WlMode]). A separate prefs file: [CarProfile.clear] does not erase it. */
class WlModePrefs(ctx: Context) {
    private val app = ctx.applicationContext
    private val sp = app.getSharedPreferences("wl_mode", Context.MODE_PRIVATE)

    val mode: WlMode get() = WlMode.entries.firstOrNull { it.name == sp.getString("mode", null) } ?: WlMode.NONE

    /** "Stop" by the person in BOX mode: auto-start by the box ACL stays silent ([WlPolicy.boxAutoStart]) until cleared by a manual start. */
    var boxMuted: Boolean
        get() = sp.getBoolean("boxMuted", false)
        set(v) { sp.edit().putBoolean("boxMuted", v).apply() }

    /** "Stop" by the person in the other modes: opening the app does not start the car wait until ACL_CONNECTED or a manual start. */
    var carMuted: Boolean
        get() = sp.getBoolean("carMuted", false)
        set(v) { sp.edit().putBoolean("carMuted", v).apply() }

    /** "Got it" on the car-internet card (CarNetCard.ONLINE_INFO): the mobile-data note is shown once. */
    var carNetInfoSeen: Boolean
        get() = sp.getBoolean("carNetInfoSeen", false)
        set(v) { sp.edit().putBoolean("carNetInfoSeen", v).apply() }

    /** The time (System.currentTimeMillis) of the last ACL event from the box. */
    var boxSeenMs: Long
        get() = sp.getLong("boxSeenMs", 0L)
        set(v) { sp.edit().putLong("boxSeenMs", v).apply() }

    /** The box is flashed with our firmware ([com.autobridge.app.link.box.BoxFlasher] or "Box already flashed"). Neither "Forget" nor a mode change resets it. */
    var boxFlashed: Boolean
        get() = sp.getBoolean("boxFlashed", false)
        set(v) { sp.edit().putBoolean("boxFlashed", v).apply() }

    /** The box Wi-Fi name at flashing; null - unknown (marked by hand). */
    var boxFlashedName: String?
        get() = sp.getString("boxFlashedName", null)
        set(v) { sp.edit().putString("boxFlashedName", v).apply() }

    /** "Remembered ⇒ flashed": flashing cannot be detected over the web, and a box remembered in BOX mode has already worked with AutoBridge. */
    fun flashed(): Boolean {
        if (!boxFlashed && mode == WlMode.BOX && CarProfile(app).isSet) boxFlashed = true
        return boxFlashed
    }

    /**
     * Change the mode. Switching between BOX and the others forgets the device from [CarProfile] ([CarPairing.forget]): the box MAC
     * must not count as a car and vice versa. A running service is left alone: stopping it is the caller's job (ACTION_STOP).
     */
    fun set(new: WlMode) {
        val old = mode
        if (old == new) return
        if (WlPolicy.forgetOnSwitch(old, new) && CarProfile(app).isSet) CarPairing.forget(app)
        sp.edit().putString("mode", new.name).apply()
    }
}
