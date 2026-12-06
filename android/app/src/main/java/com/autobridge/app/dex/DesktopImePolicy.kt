// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.dex

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder

/**
 * Keyboard on the HU screen. For a secondary trusted display Android sets the IME policy
 * FALLBACK_DISPLAY by default, and the keyboard pops up on the phone. Switch our displays to LOCAL via the hidden
 * IWindowManager (the main process is started with `am instrument --no-hidden-api-checks`, the INTERNAL_SYSTEM_WINDOW permission
 * from activation). Display 0 is never touched.
 */
@SuppressLint("PrivateApi", "BlockedPrivateApi")
internal object DisplayIme {
    const val PERMISSION = "android.permission.INTERNAL_SYSTEM_WINDOW"
    const val LOCAL = 0 // WindowManager.DISPLAY_IME_POLICY_LOCAL
    /** WindowManager.DISPLAY_IME_POLICY_HIDE (API 31): no keyboard at all - app windows, voice input (ADR 0096). */
    const val HIDE = 2
    private val wmType by lazy { Class.forName("android.view.IWindowManager") }
    private val windowManager by lazy {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "window")
        checkNotNull(Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder))
    }
    private val getPolicy by lazy { wmType.getMethod("getDisplayImePolicy", Int::class.javaPrimitiveType) }
    private val setPolicy by lazy { wmType.getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType) }

    private val api by lazy {
        try { windowManager; getPolicy; setPolicy; true }
        catch (_: Exception) { false }
        catch (_: LinkageError) { false }
    }

    fun available(context: Context): Boolean =
        context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED && api

    /** Android may silently not apply the policy, so it is read back after set. */
    fun enable(id: Int, policy: Int = LOCAL) {
        require(id > 0) { "Клавиатуру основного экрана не трогаем" }
        if (getPolicy.invoke(windowManager, id) != policy) {
            setPolicy.invoke(windowManager, id, policy)
            check(getPolicy.invoke(windowManager, id) == policy) { "Android не применил политику клавиатуры $policy к дисплею $id" }
        }
    }

    /**
     * The desktop and app windows: the keyboard on the HU (LOCAL). App windows with "voice only" typing (ADR 0096, 0128):
     * no keyboard (HIDE, Android 12+).
     */
    fun policyFor(child: Boolean, voiceOnly: Boolean, sdk: Int = android.os.Build.VERSION.SDK_INT): Int =
        if (child && voiceOnly && sdk >= 31) HIDE else LOCAL
}

/**
 * Displays that could not yet be set to LOCAL: retried on the activation pulse (5 s), doubling up to a minute.
 * Key - id and registration token, so a retry does not hit another display with the same id after a reconnect.
 */
internal class DelegatedImeRoutes {
    private class Route(val entry: DelegatedInputRegistry.Entry) {
        var retryAt = 0L
        var delay = FIRST_RETRY_MS
    }
    private val pending = LinkedHashMap<Int, Route>()

    @Synchronized fun add(entry: DelegatedInputRegistry.Entry) { pending[entry.id] = Route(entry) }
    @Synchronized fun retain(live: Set<Int>) { pending.keys.retainAll(live) }
    @Synchronized fun clear() = pending.clear()

    /** [apply] returns true if LOCAL is confirmed. No more than one failed attempt per pulse. */
    @Synchronized fun refresh(now: Long, apply: (DelegatedInputRegistry.Entry) -> Boolean) {
        val due = pending.values.filter { it.retryAt <= now }.sortedBy { it.retryAt }
        for (route in due) {
            if (apply(route.entry)) pending.remove(route.entry.id)
            else {
                route.retryAt = now + route.delay
                route.delay = (route.delay * 2).coerceAtMost(MAX_RETRY_MS)
                break
            }
        }
    }

    private companion object {
        const val FIRST_RETRY_MS = 5_000L
        const val MAX_RETRY_MS = 60_000L
    }
}
