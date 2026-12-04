package com.autobridge.app.dex

import android.content.Context
import com.autobridge.app.AppLog
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.aa.FpsSetting
import com.autobridge.app.aa.ScreenMemory
import com.autobridge.app.aa.ScreenProfiles
import com.autobridge.app.aa.ScreenSettings

/**
 * Память экранов в prefs "screen_profiles" (ADR 0090): частота, плотность и цветовой диапазон рабочего стола
 * свои у каждого экрана ГУ. Общие настройки DexPrefs = настройки последнего экрана.
 */
class PrefsScreenMemory(context: Context) : ScreenMemory {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("screen_profiles", Context.MODE_PRIVATE)
    private val profiles = ScreenProfiles(object : ScreenProfiles.Kv {
        override fun get(key: String): String? = prefs.getString(key, null)
        override fun put(key: String, value: String?) {
            prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
        }
    })

    override fun enter(key: String, label: String): ScreenSettings? = try {
        val dex = DexPrefs(app)
        val current = mapOf(FPS to dex.desktopFps.name, DENSITY to dex.desktopDensity.toString(), RANGE to dex.videoRangeMode.name)
        val e = profiles.enter(key, label, current)
        val fps = FpsSetting.entries.firstOrNull { it.name == e.settings[FPS] } ?: dex.desktopFps
        val density = e.settings[DENSITY]?.toIntOrNull()?.takeIf { it == 0 || it in DENSITY_RANGE } ?: dex.desktopDensity
        val range = VideoRangeMode.entries.firstOrNull { it.name == e.settings[RANGE] } ?: dex.videoRangeMode
        if (e.changed) {
            // экран настроек показывает настройки текущего экрана ГУ
            dex.desktopFps = fps
            dex.desktopDensity = density
            dex.videoRangeMode = range
        }
        AppLog.i("ЭКРАН: $label ($key) ${if (e.restored) "знаком, его настройки" else "настройки текущие"}: fps=${fps.name} dpi=${if (density == 0) "авто" else density} диапазон=${range.name}")
        ScreenSettings(fps, density, dex.effectiveLimitedRange(AaPrefs(app).carPreset), e.restored)
    } catch (t: Throwable) {
        AppLog.e("память экранов", t)
        null
    }

    companion object {
        private const val FPS = "desktop_fps"
        private const val DENSITY = "desktop_density"
        private const val RANGE = "video_range_mode"
        private val DENSITY_RANGE =
            com.autobridge.app.aa.DesktopGeometryPolicy.MIN_DENSITY..com.autobridge.app.aa.DesktopGeometryPolicy.MAX_DENSITY
    }
}
