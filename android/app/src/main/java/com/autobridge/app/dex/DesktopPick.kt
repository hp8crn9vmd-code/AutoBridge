package com.autobridge.app.dex

import android.content.Context
import android.content.Intent
import com.autobridge.app.AppLog
import com.autobridge.app.desktop.DesktopAppCatalog
import com.autobridge.app.launcher.AppRef

/** A third-party launcher instead of ours full screen on the HU: what to offer in phone settings and how to parse the saved choice. */
internal object DesktopPick {
    /**
     * Launchers to choose from: an exported LAUNCHER entry (catalog, our package is already filtered out) that itself is under
     * HOME ([homeKeys] - "package/class"). HOME stubs with a separate LAUNCHER entry (Settings' FallbackHome) are not launchers.
     */
    fun options(catalog: List<DesktopAppCatalog.Entry>, homeKeys: Set<String>): List<DesktopAppCatalog.Entry> =
        catalog.filter { it.key in homeKeys }.distinctBy { it.packageName }

    /** A "package/class" string with both parts. */
    fun isComponent(value: String?): Boolean = value != null && value.indexOf('/').let { it > 0 && it < value.length - 1 }

    /** The selected "package/class" component while its package is among the options (the activity may have changed); otherwise null - AutoBridge. */
    fun selected(component: String?, options: List<DesktopAppCatalog.Entry>): DesktopAppCatalog.Entry? {
        val pkg = AppRef.parse(component ?: return null)?.pkg ?: return null
        return options.firstOrNull { it.packageName == pkg }
    }

    /** Installed launchers except our package (the smoke build has a suffix); PackageManager queries, not from the main thread. */
    fun installed(context: Context): List<DesktopAppCatalog.Entry> {
        val pm = context.packageManager
        val found = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).mapNotNull { info ->
                val a = info.activityInfo ?: return@mapNotNull null
                DesktopAppCatalog.Entry(a.packageName, a.name,
                    runCatching { info.loadLabel(pm).toString() }.getOrDefault(a.packageName),
                    enabled = a.applicationInfo.enabled, exported = a.exported) // a.enabled - from the manifest, see LauncherModel
            }
        }.getOrElse { AppLog.i("DESKTOP лаунчеры: LAUNCHER ${it.javaClass.simpleName}", false); emptyList() }
        val homes = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .mapNotNullTo(HashSet()) { info -> info.activityInfo?.let { "${it.packageName}/${it.name}" } }
        }.getOrElse { AppLog.i("DESKTOP лаунчеры: HOME ${it.javaClass.simpleName}", false); emptySet() }
        return options(DesktopAppCatalog.select(found, context.packageName), homes)
    }
}
