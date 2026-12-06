package com.autobridge.app.launcher

import android.content.Context

/** Launcher theme: dark or light palette (colors - "View › Colors"); "Auto" - by the car's headlight mode (CHANGE_MD_THEME from the HU). */
enum class ThemeChoice {
    DARK, LIGHT, AUTO;

    companion object {
        /** Old accent themes (GOLD, GOLD_DEEP, GOLD_LIGHT - gold on dark) become dark gold. */
        fun restore(name: String?): ThemeChoice = entries.firstOrNull { it.name == name } ?: DARK

        /**
         * Whether the palette is light. "Auto" is light only in the HU day mode (themeModes 0); night, HU "auto" and
         * "the HU has not sent anything yet" - dark.
         */
        fun light(choice: ThemeChoice, huTheme: Int?): Boolean = when (choice) {
            DARK -> false
            LIGHT -> true
            AUTO -> huTheme == 0
        }
    }
}

/** Side panel size: "Small", "Medium", "Normal"; "Cropped" - only on 480-high screens ([LauncherSpec.h480]). */
enum class RailSize {
    SMALL, MEDIUM, NORMAL, CUT;

    companion object {
        fun restore(name: String?): RailSize = entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

/** Shared "Style": side rail (solid with a gold navigation block or a full-height glass column; in portrait - a bottom glass bar), home tiles and wallpaper. */
enum class RailStyle {
    SOLID, GLASS;

    companion object {
        fun restore(name: String?): RailStyle = entries.firstOrNull { it.name == name } ?: SOLID
    }
}

/** Launcher settings - SharedPreferences, like the rest of the project (DexPrefs/AaSettings). */
class LauncherPrefs(private val context: Context) {
    companion object {
        const val DOCK_SIDE = "dock_side"
        const val VOICE_ONLY_TYPING = "voice_only_typing"
    }
    private val prefs = context.getSharedPreferences("headswap_launcher", Context.MODE_PRIVATE)

    var apps: List<AppRef>
        get() = AppList.decode(prefs.getString("apps", null))
        set(value) { prefs.edit().putString("apps", AppList.encode(value)).apply() }

    /** The app list was changed in the phone settings: called on the main thread. Keep the returned listener. */
    fun listenApps(onChange: (List<AppRef>) -> Unit, onSide: (DockSide) -> Unit = {}): android.content.SharedPreferences.OnSharedPreferenceChangeListener {
        val l = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "apps") onChange(apps)
            if (key == DOCK_SIDE) onSide(dockSide)
        }
        prefs.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    /**
     * Edge of the car screen the dock sits on (ADR 0118); physical, the same in every language. Replaces the old
     * «sidebar_right» flag, which no layout ever read: it is dropped, the dock stays at the bottom until chosen.
     */
    var dockSide: DockSide
        get() = DockSide.restore(prefs.getString(DOCK_SIDE, null))
        set(value) { prefs.edit().putString(DOCK_SIDE, value.name).remove("sidebar_right").apply() }

    /** "Two windows" in the dock: map and app side by side (ADR 0101). */
    /** Packages never pre-launched: they handed their screen to another app (ADR 0140). */
    var noPrewarm: Set<String>
        get() = prefs.getStringSet("no_prewarm", null)?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet("no_prewarm", value).apply() }
    /** Last resumable area ([ResumeLogic.encode]); null - home. ADR 0131. */
    var resumeArea: String?
        get() = prefs.getString("resume_area", null)
        set(value) { prefs.edit().putString("resume_area", value).apply() }
    /** Wall-clock time the launcher last left the car screen. ADR 0131. */
    var resumeAtMs: Long
        get() = prefs.getLong("resume_at_ms", 0L)
        set(value) { prefs.edit().putLong("resume_at_ms", value).apply() }

    var split: Boolean
        get() = prefs.getBoolean("split", false)
        set(value) { prefs.edit().putBoolean("split", value).apply() }

    var theme: ThemeChoice
        get() = ThemeChoice.restore(prefs.getString("theme", null))
        set(value) { prefs.edit().putString("theme", value.name).apply() }

    /** Custom colors "View › Colors": "accent,background hue,background saturation". */
    var nightColors: ColorSet
        get() = ColorSet.decode(prefs.getString("colors_night", null), ColorSet.NIGHT)
        set(value) { prefs.edit().putString("colors_night", value.encode()).apply() }

    var dayColors: ColorSet
        get() = ColorSet.decode(prefs.getString("colors_day", null), ColorSet.DAY)
        set(value) { prefs.edit().putString("colors_day", value.encode()).apply() }

    /** Garland on the status line: turned on by a festive preset "View › Colors › Presets", "As before" and "Reset" turn it off. */
    var garland: Boolean
        get() = prefs.getBoolean("garland", false)
        set(value) { prefs.edit().putBoolean("garland", value).apply() }

    /** Which festive preset was chosen by tap: tree / new_year / none ([ColorPreset.id]); independent of the sliders, the first wallpaper tile is replaced by it. */
    var festivePreset: String
        get() = prefs.getString("festive_preset", null) ?: ColorPreset.NONE_ID
        set(value) { prefs.edit().putString("festive_preset", value).apply() }

    var railSize: RailSize
        get() = RailSize.restore(prefs.getString("rail_size", null))
        set(value) { prefs.edit().putString("rail_size", value.name).apply() }

    /** "Style" ([RailStyle]): the rail (ignored in portrait) and the home bottom row. */
    var railStyle: RailStyle
        get() = RailStyle.restore(prefs.getString("rail_style", null))
        set(value) { prefs.edit().putString("rail_style", value.name).apply() }

    /** Desktop wallpaper in the "Glass" style ([WallpaperId.key]), blur and dim 0..100; ver grows when the custom photo changes (cache reset). */
    var wallpaper: WallpaperId
        get() = WallpaperId.restore(prefs.getString("wallpaper", null))
        set(value) { prefs.edit().putString("wallpaper", value.key).apply() }

    var wallpaperBlur: Int
        get() = WallpaperLogic.clamp(prefs.getInt("wallpaper_blur", WallpaperLogic.BLUR_DEFAULT))
        set(value) { prefs.edit().putInt("wallpaper_blur", WallpaperLogic.clamp(value)).apply() }

    var wallpaperDim: Int
        get() = WallpaperLogic.clamp(prefs.getInt("wallpaper_dim", WallpaperLogic.DIM_DEFAULT))
        set(value) { prefs.edit().putInt("wallpaper_dim", WallpaperLogic.clamp(value)).apply() }

    var wallpaperVer: Int
        get() = prefs.getInt("wallpaper_ver", 0)
        set(value) { prefs.edit().putInt("wallpaper_ver", value).apply() }

    /**
     * "Map on home" on the left, physically. A new key: the old right_hand moved the rail.
     * By default in Arabic (RTL) the map is on the left: the whole home is a mirror of LTR, the rail on the right, as in the mockup.
     */
    var mapLeft: Boolean
        get() = prefs.getBoolean("map_left", com.autobridge.app.AppLocale.wrap(context).resources
            .configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL)
        set(value) { prefs.edit().putBoolean("map_left", value).apply() }

    /** Rail "Button animations". */
    var animations: Boolean
        get() = prefs.getBoolean("animations", true)
        set(value) { prefs.edit().putBoolean("animations", value).apply() }

    /** "Phone charge" in the status line. */
    var showBattery: Boolean
        get() = prefs.getBoolean("show_battery", true)
        set(value) { prefs.edit().putBoolean("show_battery", value).apply() }

    /** "Hide numbers": the "Phone" card and the call bar without the caller's name and number (h1431); "Calls" is not affected. */
    var hideCaller: Boolean
        get() = prefs.getBoolean("hide_caller", false)
        set(value) { prefs.edit().putBoolean("hide_caller", value).apply() }

    /** 12 h clock "2:05" instead of 24 h ([ClockFormat]); until chosen - as in the phone settings. */
    var clock12h: Boolean
        get() = prefs.getBoolean("clock_12h", !android.text.format.DateFormat.is24HourFormat(context))
        set(value) { prefs.edit().putBoolean("clock_12h", value).apply() }

    /** Date in the status line "MM.DD" instead of "DD.MM" ([DateFormatChoice]). */
    var dateMdy: Boolean
        get() = prefs.getBoolean("date_mdy", false)
        set(value) { prefs.edit().putBoolean("date_mdy", value).apply() }

    /** "Start music automatically": plays right at session start, as in Android Auto. */
    var autoplay: Boolean
        get() = prefs.getBoolean("autoplay", true)
        set(value) { prefs.edit().putBoolean("autoplay", value).apply() }

    /** "Alice voice only": Alice on a hidden display and a pill at the bottom; off - the Alice panel on the left (ADR 0026). */
    var aliceVoiceOnly: Boolean
        get() = prefs.getBoolean("alice_voice_only", true)
        set(value) { prefs.edit().putBoolean("alice_voice_only", value).apply() }

    /**
     * Typing in app windows: false - the phone's own keyboard on the car screen (IME policy LOCAL), true - voice only,
     * no keyboard (HIDE, ADR 0096). Read when a window's display registers, so it applies to the next window (ADR 0128).
     */
    var voiceOnlyTyping: Boolean
        get() = prefs.getBoolean(VOICE_ONLY_TYPING, false)
        set(value) { prefs.edit().putBoolean(VOICE_ONLY_TYPING, value).apply() }

    /** Phone "Notifications" on the HU screen. */
    var notifications: Boolean
        get() = prefs.getBoolean("notifications", true)
        set(value) { prefs.edit().putBoolean("notifications", value).apply() }

    /** "Hide status line" (For developers): on some VW HUs it duplicates the car's own line. */
    var hideStatusBar: Boolean
        get() = prefs.getBoolean("hide_status_bar", false)
        set(value) { prefs.edit().putBoolean("hide_status_bar", value).apply() }

    /** First slot of the player chip: our own player on the phone; null - the first found. */
    var localPlayer: String?
        get() = prefs.getString("local_player", null)
        set(value) { prefs.edit().putString("local_player", value).apply() }

    /** Second slot: a pinned online player; null - "Last" (whatever was listened to last). */
    var onlinePlayer: String?
        get() = prefs.getString("online_player", null)
        set(value) { prefs.edit().putString("online_player", value).apply() }

    /** Large home tile (in four tiles - the navigation slot). Key from previous versions. */
    var cardView: CardView
        get() = CardView.restore(prefs.getString("card_view", null))
        set(value) { prefs.edit().putString("card_view", value.name).apply() }

    /** Small tile in the 2:1 and 1:2 layouts. */
    var smallView: CardView
        get() = CardView.restore(prefs.getString("small_view", null), CardView.MUSIC)
        set(value) { prefs.edit().putString("small_view", value.name).apply() }

    /** What "Layers" cycle through, in order ([LayerList]). */
    var layers: List<Layer>
        get() = LayerList.decode(prefs.getString("layer_list", null))
        set(value) { prefs.edit().putString("layer_list", LayerList.encode(value)).apply() }

    /** Package of the app in the app tile ([CardView.APP]); before "Layers" it was always YouTube. */
    var tileApp: String
        get() = prefs.getString("tile_app", null) ?: FullscreenApp.YOUTUBE
        set(value) { prefs.edit().putString("tile_app", value).apply() }

    /** Home "Layout": four tiles (default) or two. */
    var homeLayout: HomeLayout
        get() = HomeLayout.restore(prefs.getString("home_layout", null))
        set(value) { prefs.edit().putString("home_layout", value.name).apply() }

    /** Package of the selected navigator; null - default ([NavigatorPick]). */
    var navigator: String?
        get() = prefs.getString("navigator", null)
        set(value) { prefs.edit().putString("navigator", value).apply() }

    /** "Map scale" of navigator [pkg]: a step of [com.autobridge.app.carapp.CarConfigMath.STEPS]. */
    fun mapScale(pkg: String): Int = prefs.getInt("map_scale:$pkg", com.autobridge.app.carapp.CarConfigMath.AUTO_STEP)


    /** "Hints on the cluster" of navigator [pkg]: car part / shadow AA or a window like on the phone ([NavigatorPick.hintsDefault]). */
    fun navHints(pkg: String): Boolean = prefs.getBoolean("nav_hints:$pkg", NavigatorPick.hintsDefault(pkg))

    /** Package of the current music player. */
    var musicPlayer: String?
        get() = prefs.getString("music_player", null)
        set(value) { prefs.edit().putString("music_player", value).apply() }

    /** The last online player (second slot of the player chip): whatever was listened to or chosen last. */
    var lastOnlinePlayer: String?
        get() = prefs.getString("last_online_player", null)
        set(value) { prefs.edit().putString("last_online_player", value).apply() }

    /** The last own player (the first slot icon until it is pinned): whatever was listened to or chosen last. */
    var lastLocalPlayer: String?
        get() = prefs.getString("last_local_player", null)
        set(value) { prefs.edit().putString("last_local_player", value).apply() }

    /** Missed calls not newer than this moment have been viewed (tap on the "Phone" card). */
    var missedSeenMs: Long
        get() = prefs.getLong("missed_seen", 0L)
        set(value) { prefs.edit().putLong("missed_seen", value).apply() }
}
