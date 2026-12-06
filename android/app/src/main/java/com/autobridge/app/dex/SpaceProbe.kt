package com.autobridge.app.dex

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Process
import android.os.UserManager

/**
 * Phase B of the independent space (docs/research/independent-space.md): which other profiles of this phone AutoBridge
 * can see (work profile from Shelter/Island, Private Space, a vendor's dual apps). A second copy of an app in such a profile
 * is the only way to keep a car copy alive while the same app is open on the phone. Read-only, public APIs, no permission.
 */
internal object SpaceProbe {
    class Profile(val id: Int, val type: String, val launchable: Int?)

    fun profiles(ctx: Context): List<Profile> {
        val um = ctx.getSystemService(UserManager::class.java) ?: return emptyList()
        val la = ctx.getSystemService(LauncherApps::class.java)
        val me = Process.myUserHandle()
        return runCatching { um.userProfiles }.getOrDefault(emptyList()).filter { it != me }.map { h ->
            val type = if (Build.VERSION.SDK_INT >= 35) {
                runCatching { la?.getLauncherUserInfo(h)?.userType }.getOrNull()?.let(::shortType) ?: "?"
            } else "?"
            val apps = runCatching { la?.getActivityList(null, h)?.size }.getOrNull()
            Profile(h.hashCode(), type, apps)
        }
    }

    /** android.os.usertype.profile.MANAGED -> managed. */
    fun shortType(userType: String): String = userType.substringAfterLast('.').lowercase()

    /** One line for device.txt; Russian like the rest of it (ADR 0016). */
    fun line(ctx: Context): String {
        val ps = runCatching { profiles(ctx) }.getOrDefault(emptyList())
        if (ps.isEmpty()) return "Профили: нет (только основной)"
        return "Профили: " + ps.joinToString("; ") { "id=${it.id} тип=${it.type} приложений=${it.launchable ?: "?"}" }
    }
}
