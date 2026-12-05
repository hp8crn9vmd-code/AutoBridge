package com.autobridge.app.carapp

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.autobridge.app.AppLog

/**
 * Navigators on the Car App Library: a service with action CarAppService and category NAVIGATION (queries in the manifest).
 * Vendors are not listed - any one works. A host or app refusal is remembered in [verdicts], then the navigator
 * is shown as a regular window.
 */
object CarAppCatalog {
    const val ACTION = "androidx.car.app.CarAppService"
    const val CATEGORY_NAVIGATION = "androidx.car.app.category.NAVIGATION"

    val verdicts = CarAppVerdicts()

    /** All Car App Library navigators by package, including those that refused. */
    fun navigators(ctx: Context): Map<String, CarAppTarget> {
        val pm = ctx.packageManager
        val found = try {
            pm.queryIntentServices(Intent(ACTION).addCategory(CATEGORY_NAVIGATION), PackageManager.GET_META_DATA)
        } catch (e: Exception) {
            AppLog.i("CARAPP поиск навигаторов не удался: ${e.javaClass.simpleName}: ${e.message}", false)
            emptyList()
        }
        val targets = found.mapNotNull { r ->
            val s = r.serviceInfo ?: return@mapNotNull null
            if (!s.exported || !s.enabled) return@mapNotNull null
            val version = runCatching { pm.getPackageInfo(s.packageName, 0).longVersionCode }.getOrDefault(0L)
            CarAppTarget(s.packageName, s.name, version, s.permission)
        }
        return CarAppPick.targets(targets, ctx.packageName)
    }

    /** Navigator [pkg] if it is on the Car App Library and has not refused us in this version; otherwise null (window). */
    fun usable(ctx: Context, pkg: String): CarAppTarget? {
        val t = navigators(ctx)[pkg] ?: return null
        if (verdicts.refusal(t) != null) return null
        val perm = t.permission
        if (perm != null && ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            AppLog.i("CARAPP $pkg: сервис требует $perm, хост не поднимаем", false)
            verdicts.refuse(t, CarAppRefusal.PERMISSION)
            return null
        }
        return t
    }
}
