// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.dex

import android.content.Context
import com.autobridge.app.aa.CarPreset
import com.autobridge.app.aa.DesktopGeometryPolicy
import com.autobridge.app.aa.FpsSetting

/** AUTO = per car preset; LIMITED/FULL - manual choice, works on any car. */
enum class VideoRangeMode { AUTO, LIMITED, FULL }

/** Desktop preferences are separate from the AA / bridge settings. */
class DexPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("headswap_dex", Context.MODE_PRIVATE)
    private val aaPrefs = context.getSharedPreferences("aa", Context.MODE_PRIVATE)
    /**
     * Desktop audio over USB/Wi-Fi (ADR 0025): the same "Audio through AutoBridge" toggle as in AA mode
     * (usbAudio key in prefs "aa"). Off - audio over Bluetooth. The old key desktop_usb_playback_audio is not read.
     */
    var usbPlaybackAudio: Boolean
        get() = aaPrefs.getBoolean("usbAudio", true)
        set(value) { aaPrefs.edit().putBoolean("usbAudio", value).apply() }
    /** Only Android Desktop is available here; any other stored value falls back to it. */
    var desktopMode: Int
        get() = prefs.getInt("desktop_mode", DesktopModePolicy.ANDROID_DESKTOP).let {
            if (it == DesktopModePolicy.ANDROID_DESKTOP) it else DesktopModePolicy.ANDROID_DESKTOP
        }
        set(value) {
            DesktopModePolicy.requireMode(value)
            prefs.edit().putInt("desktop_mode", value).apply()
        }
    /** Zero selects proportional DPI (DesktopGeometryPolicy.density: the keyboard is not split in half). */
    var desktopDensity: Int
        get() = prefs.getInt("desktop_density", 0).let {
            if (it == 0) 0 else it.coerceIn(DesktopGeometryPolicy.MIN_DENSITY, DesktopGeometryPolicy.MAX_DENSITY)
        }
        set(value) { if (value != 0) DesktopGeometryPolicy.requireDensity(value); prefs.edit().putInt("desktop_density", value).apply() }
    /**
     * A third-party launcher in a window above our panel. AutoBridge has no third-party launchers (Smart Launcher removed): always null -
     * our own desktop; an old choice from previous versions has no effect, writing erases it.
     */
    @Suppress("UNUSED_PARAMETER")
    var desktopComponent: String?
        get() = null
        set(value) { prefs.edit().remove("desktop_component").apply() }
    /** "Hide AutoBridge from Recents" (issue #285): HyperOS kills the process when its card is swiped away, and activation with it. */
    var hideFromRecents: Boolean
        get() = prefs.getBoolean("hide_from_recents", false)
        set(value) { prefs.edit().putBoolean("hide_from_recents", value).apply() }
    /** "Restore activation" (issue #285, ADR 0073): silent reactivation on open and the pinned port 5555. */
    var autoReactivate: Boolean
        get() = prefs.getBoolean("auto_reactivate", false)
        set(value) { prefs.edit().putBoolean("auto_reactivate", value).apply() }
    /** "VirtualDevice host on Android 16" (For developers, h1091, h1541): any phone on 16, off by default. */
    var vdmHostOnAndroid16: Boolean
        get() = prefs.getBoolean("vdm_host_android16", false)
        set(value) { prefs.edit().putBoolean("vdm_host_android16", value).apply() }
    /** Direct desktop has an independent 30 fps default; the AA preferences are unchanged. */
    var desktopFps: FpsSetting
        get() = prefs.getString("desktop_fps", null).let { name -> FpsSetting.entries.firstOrNull { it.name == name } ?: FpsSetting.FPS30 }
        set(value) { prefs.edit().putString("desktop_fps", value.name).apply() }

    /**
     * Final H.264 color range. AUTO follows the selected car preset: the CR-V 2026 head unit
     * alternates between two composition paths that treat full-range streams differently
     * (~1.7 Hz brightness pulsing), so only those presets switch to limited range.
     * A manual LIMITED/FULL choice still applies to any car.
     */
    var videoRangeMode: VideoRangeMode
        get() = VideoRangeMode.entries.firstOrNull { it.name == prefs.getString("video_range_mode", null) }
            ?: VideoRangeMode.AUTO
        set(value) { prefs.edit().putString("video_range_mode", value.name).apply() }

    fun effectiveLimitedRange(car: CarPreset?): Boolean = when (videoRangeMode) {
        VideoRangeMode.AUTO -> car?.settings?.limitedRange == true
        VideoRangeMode.LIMITED -> true
        VideoRangeMode.FULL -> false
    }
}

object DexState {
    @Volatile var status: String = "Рабочий стол не запущен"
    @Volatile var error: String? = null
    @Volatile var running: Boolean = false
    @Volatile var displayId: Int = -1
    /** The bridge service is currently running in AutoBridge Desktop mode: the notification shows the desktop status, not AA. */
    @Volatile var desktopSession: Boolean = false
}
