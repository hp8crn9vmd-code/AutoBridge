package com.autobridge.app.dex

import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.Display
import android.view.Surface
import com.autobridge.app.AppLog

/**
 * Stage B (h782, h768, Android 17): the desktop display inside a VirtualDevice. On Android 17 a regular virtual
 * display lands in group 0 (the separate_timeouts flag is baked into the build and overrides OWN_DISPLAY_GROUP) and sleeps
 * together with the phone screen. A VirtualDevice display gets its own group. Only a real
 * uid 2000 on behalf of com.android.shell can create a VirtualDevice (an association for our package is not created on 17, vdm1), so it is held by
 * a separate shell process [VdmHostMain], which hands its binder here via [VdmHostProvider].
 */
internal object VdmDesktop {
    /** Android 17 (separate_timeouts) everywhere; on 16 by a manual toggle (h1091 Samsung, h1541 vivo), others take the old path with OWN_DISPLAY_GROUP. */
    const val MIN_SDK = VdmHostPolicy.MIN_SDK
    const val METHOD = "vdm_host"
    const val METHOD_REPORT = "vdm_report"
    const val EXTRA_HOST = "host"
    const val EXTRA_CLIENT = "client"
    const val EXTRA_STATUS = "status"
    const val EXTRA_ACCEPTED = "accepted"
    const val SHELL_UID = 2000
    const val START_FROM_BACKGROUND = "android.permission.START_ACTIVITIES_FROM_BACKGROUND"
    /** DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP / FLAG_ALWAYS_UNLOCKED / FLAG_DEVICE_DISPLAY_GROUP (@hide). */
    const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
    const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
    const val FLAG_DEVICE_DISPLAY_GROUP = 1 shl 15

    /**
     * Manual toggle "VirtualDevice host on Android 16". Set from prefs in Application.onCreate of every app process
     * (main, :delegated) and on switching; the other process sees the change after a restart (activation restarts it).
     */
    @Volatile var hostOnAndroid16 = false

    val supported: Boolean get() = VdmHostPolicy.supported(Build.VERSION.SDK_INT, hostOnAndroid16)

    /** Reads the toggle from prefs; on devices where it cannot be enabled the disk is not touched. */
    fun loadOptIn(context: android.content.Context) { hostOnAndroid16 = activationFlag(context) }

    /** The `--vdm` flag for activation: the shell process does not read prefs. */
    fun activationFlag(context: android.content.Context): Boolean =
        VdmHostPolicy.optInAvailable(Build.VERSION.SDK_INT) && DexPrefs(context).vdmHostOnAndroid16

    /**
     * USB debugging is off: without it Samsung stops adbd when the HU connects via cable, and the shell host with it
     * (h768, h821, SM-S942B; with the checkbox SM-S942B stays on). Activation and the home screen on 17 require it - only on Samsung
     * and vivo (h1454, h1598, the same host drop): Pixel 7 Pro (h966) with the checkbox on got "off", and activation did not
     * start at all.
     */
    fun usbDebugMissing(context: android.content.Context): Boolean = supported &&
        VdmHostRestart.restartsAdbdOnUsb(Build.MANUFACTURER) &&
        android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.ADB_ENABLED, 0) == 0

    /** Raw values for the activation log: on Pixel the check was wrong about whether 0 or null is seen there (h966). */
    fun debugSettingsRaw(context: android.content.Context): String {
        val cr = context.contentResolver
        fun raw(key: String) = runCatching { android.provider.Settings.Global.getString(cr, key) }.getOrElse { "err:" + it.javaClass.simpleName }
        return "adb_enabled=${raw(android.provider.Settings.Global.ADB_ENABLED)} adb_wifi_enabled=${raw("adb_wifi_enabled")} " +
            "maker=${Build.MANUFACTURER} sdk=${Build.VERSION.SDK_INT}"
    }

    /** Flags for a VirtualDevice display: the device's own group instead of OWN_DISPLAY_GROUP, the device lifts the lock. */
    fun hostFlags(flags: Int): Int = flags and (FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED).inv() or FLAG_DEVICE_DISPLAY_GROUP

    /** Display group from the hidden DisplayInfo (main process under --no-hidden-api-checks); null - not read. */
    fun groupId(display: Display): Int? = runCatching {
        val infoClass = Class.forName("android.view.DisplayInfo")
        val info = infoClass.getConstructor().newInstance()
        Display::class.java.getMethod("getDisplayInfo", infoClass).invoke(display, info)
        infoClass.getField("displayGroupId").getInt(info)
    }.getOrNull()
}

/**
 * Link from the main process to the shell host. One host per activation: it dies together with this process
 * (holds [client]), and the host's death simply returns the desktop to a regular display.
 */
internal object VdmHostLink {
    private val client = Binder()
    @Volatile private var host: IVdmHost? = null
    private val owned = HashMap<Int, Pair<IBinder, IBinder.DeathRecipient>>()
    /** Displays lost with the host's death (h1598, vivo kills adbd on every SCREEN_ON/OFF); until [release]/[releaseAll]. */
    private val lost = HashSet<Int>()
    /** Displays parked between car sessions (ADR 0144): [releaseAll] at deactivate keeps them; their owner's death still closes them. */
    private val parked = HashSet<Int>()

    /**
     * Error text for calls on a lost display. Binder keeps only the type and message, so
     * [DelegatedDexConnector] recognizes it by this text and sends the desktop to recovery ([DesktopFailure.HELPER_UNAVAILABLE]).
     */
    const val HOST_RESTARTING = "Хост виртуального устройства перезапускается"

    @Synchronized fun isLost(id: Int): Boolean = id in lost

    val connected: Boolean get() = host?.asBinder()?.isBinderAlive == true

    /** From [VdmHostProvider.call]; the caller is already verified as uid 2000. */
    fun accept(context: android.content.Context, extras: Bundle?): Bundle {
        val binder = extras?.getBinder(VdmDesktop.EXTRA_HOST)
        val status = extras?.getString(VdmDesktop.EXTRA_STATUS) ?: "?"
        if (binder == null || !DelegatedDesktopAccess.isReady(context)) return refused(status)
        appContext = context.applicationContext
        val next = IVdmHost.Stub.asInterface(binder)
        synchronized(this) {
            host = next
            runCatching { binder.linkToDeath({ onHostDied(next) }, 0) }
        }
        AppLog.i("VDM хост подключён: $status", false)
        VdmHostRestart.onHostConnected(appContext)
        return Bundle().apply { putBoolean(VdmDesktop.EXTRA_ACCEPTED, true); putBinder(VdmDesktop.EXTRA_CLIENT, client) }
    }

    private fun refused(status: String): Bundle {
        AppLog.i("VDM хост отклонён (активация не готова): $status", false)
        return Bundle().apply { putBoolean(VdmDesktop.EXTRA_ACCEPTED, false) }
    }

    private fun onHostDied(dead: IVdmHost) {
        synchronized(this) { if (host === dead) { host = null; lost.addAll(owned.keys); owned.clear() } }
        AppLog.i("VDM хост завершился; ${debugState()}", false)
        VdmHostRestart.onHostDied(appContext)
    }

    /**
     * Waits for the host while [VdmHostRestart] is running (up to [timeoutMs]); call outside monitors: [accept] takes this
     * object's monitor. true - the host is there.
     */
    fun awaitHost(timeoutMs: Long): Boolean {
        if (connected || !VdmDesktop.supported) return connected
        if (!VdmHostRestart.pending) return false
        val started = android.os.SystemClock.elapsedRealtime()
        while (VdmHostRestart.pending && android.os.SystemClock.elapsedRealtime() - started < timeoutMs) {
            if (connected) break
            Thread.sleep(100)
        }
        AppLog.i("VDM ждала хост ${android.os.SystemClock.elapsedRealtime() - started} мс: ${if (connected) "подключён" else "нет"}", false)
        return connected
    }

    @Volatile private var appContext: android.content.Context? = null

    /** Host report before death (vdm3, h768): signal, crash, adbd change. */
    fun report(extras: Bundle?) {
        AppLog.i("VDMHOST| отчёт: ${extras?.getString(VdmDesktop.EXTRA_STATUS)?.take(300)}; ${debugState()}", false)
    }

    /** USB / wireless debugging and screen: the host is a child of adbd, its fate may depend on debugging. */
    private fun debugState(): String {
        val ctx = appContext ?: return "состояние отладки неизвестно"
        fun global(name: String) = runCatching { android.provider.Settings.Global.getString(ctx.contentResolver, name) }.getOrNull()
        val interactive = runCatching { ctx.getSystemService(android.os.PowerManager::class.java).isInteractive }.getOrNull()
        return "adb_enabled=${global("adb_enabled")} adb_wifi_enabled=${global("adb_wifi_enabled")} экран=${if (interactive == true) "вкл" else "выкл"}"
    }

    /** VirtualDevice display id or -1 (no host / refusal - the reason is in the log, the desktop takes the regular path). */
    @Synchronized fun create(surface: Surface, name: String, width: Int, height: Int, density: Int, flags: Int, owner: IBinder): Int {
        if (!VdmDesktop.supported) return -1
        val h = host?.takeIf { it.asBinder().isBinderAlive } ?: run {
            AppLog.i("VDM хост не подключён: обычный дисплей (группа 0 на Android 17)", false); return -1
        }
        return try {
            val id = h.createDisplay(surface, name, width, height, density, VdmDesktop.hostFlags(flags))
            if (id <= 0) {
                AppLog.i("VDM дисплей не создан: ${runCatching { h.lastError() }.getOrNull()}, обычный путь", false); return -1
            }
            val death = IBinder.DeathRecipient { release(id) }
            owner.linkToDeath(death, 0)
            owned[id] = owner to death
            AppLog.i("VDM дисплей $id создан хостом: группа=${runCatching { h.displayGroup(id) }.getOrDefault(-1)}", false)
            id
        } catch (e: Exception) {
            AppLog.i("VDM дисплей не создан: ${e.javaClass.simpleName}: ${e.message}, обычный путь", false)
            -1
        }
    }

    @Synchronized fun resize(id: Int, width: Int, height: Int, density: Int) {
        check(id !in lost) { HOST_RESTARTING }
        check(owned.containsKey(id)) { "Экран уже закрыт" }
        checkNotNull(host) { "Хост виртуального устройства завершился" }.resizeDisplay(id, width, height, density)
    }

    /** ADR 0144: null parks the display (its tasks stay, nothing is drawn), a Surface re-attaches it. */
    @Synchronized fun setSurface(id: Int, surface: Surface?) {
        check(id !in lost) { HOST_RESTARTING }
        check(owned.containsKey(id)) { "Экран уже закрыт" }
        checkNotNull(host) { "Хост виртуального устройства завершился" }.setDisplaySurface(id, surface)
        if (surface == null) parked += id else parked -= id
        AppLog.i("VDM дисплей $id ${if (surface == null) "припаркован" else "снова на поверхности"}", false)
    }

    @Synchronized fun release(id: Int) {
        lost.remove(id)
        parked.remove(id)
        val (owner, death) = owned.remove(id) ?: return
        runCatching { owner.unlinkToDeath(death, 0) }
        runCatching { host?.releaseDisplay(id) }
        AppLog.i("VDM дисплей $id закрыт", false)
    }

    /** Host log into the app log; no host - say so (did not start or died). */
    fun logStatus() {
        val h = host?.takeIf { it.asBinder().isBinderAlive }
        if (h == null) { AppLog.i("VDMHOST| не подключён: хост не запустился или завершился", false); return }
        val text = runCatching { h.status() }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
        for (line in text.split("; ").take(40)) AppLog.i("VDMHOST| ${line.take(300)}", false)
    }

    /** Every display except parked ones (ADR 0144): those are closed by their owner, by expiry or by its death. */
    @Synchronized fun releaseAll() { for (id in owned.keys.toList()) if (id !in parked) release(id); lost.clear() }
}
