package com.autobridge.app.launcher

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.autobridge.app.AppLog
import com.autobridge.app.BridgeService
import com.autobridge.app.dex.DesktopPick
import com.autobridge.app.dex.DexPrefs

/** Stand without a car: launcher screen, settings section, theme and map side from adb (MainActivity --es cmd launcher). */
internal object LauncherDebug {
    fun apply(ctx: Context, intent: Intent) {
        LauncherModel.init(ctx)
        val model = LauncherModel
        Handler(Looper.getMainLooper()).post {
            intent.getStringExtra("theme")?.let { t -> ThemeChoice.entries.firstOrNull { it.name.equals(t, true) }?.let(model::chooseTheme) }
            intent.getStringExtra("map")?.let { model.chooseMapLeft(it == "left") }
            // home layout (QUAD, WIDE_LEFT, WIDE_RIGHT) and ⇄ - a stand run through the layouts without clicks
            intent.getStringExtra("layout")?.let { l -> HomeLayout.entries.firstOrNull { it.name.equals(l, true) }?.let { model.chooseHomeLayout(it) } }
            if (intent.getBooleanExtra("swap", false)) model.swapTiles()
            intent.getStringExtra("page")?.let { p -> SettingsPage.entries.firstOrNull { it.name.equals(p, true) }?.let { model.settingsPage = it } }
            // launcher on the HU "package/class" (DexPrefs); "own" - ours. Applied the same way as from settings:
            // showDesktop -> LauncherActivity.onNewIntent re-reads the choice
            intent.getStringExtra("desktop")?.let { d ->
                if (d == "own" || DesktopPick.isComponent(d)) {
                    DexPrefs(ctx).desktopComponent = d.takeUnless { it == "own" }
                    BridgeService.requestDesktopHome(ctx)
                }
            }
            when (intent.getStringExtra("area")) {
                "home" -> LauncherActions.home()
                "settings" -> model.go(Area.Settings)
                "apps" -> model.go(Area.AllApps)
                "nav" -> LauncherActions.openNavigator()
            }
            // notification shade for stand screenshots (--es shade open|close)
            when (intent.getStringExtra("shade")) {
                "open" -> NotificationsRepo.openShade()
                "close" -> NotificationsRepo.closeShade()
            }
            // override of the "Clock" tile time for the New Year countdown: --es now 2026-12-31T23:59:50 (reset: --es now off)
            intent.getStringExtra("now")?.let { n ->
                NewYearClock.shiftMs = if (n == "off") 0L else runCatching {
                    java.time.Duration.between(java.time.LocalDateTime.now(), java.time.LocalDateTime.parse(n)).toMillis()
                }.getOrDefault(0L)
            }
            // color preset for stand screenshots: --es preset default|tree|new_year (like tapping "Presets")
            intent.getStringExtra("preset")?.let { id -> ColorPreset.ALL.firstOrNull { it.id == id }?.let(model::applyPreset) }
            AppLog.i("LAUNCHER debug: экран=${model.area} раздел=${model.settingsPage} тема=${model.theme} карта слева=${model.mapLeft}", false)
        }
    }
}