package com.autobridge.app.dex

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import com.autobridge.app.AppLog
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * vdm4 (h768, h821, Samsung): the shell host lives in the adbd cgroup, and Samsung restarts adbd on USB mode change
 * (HU connection) and sometimes on screen-off. Init kills the whole group with KILL, shell cannot leave it
 * (cgroup.procs belong to system, verified on AVD A17). So the host is restarted via our own wireless
 * debugging ([PhoneAdb]) if activation was from the phone and Wi-Fi debugging is on.
 */
internal object VdmHostRestart {
    /** How long [VdmHostLink.awaitHost] holds screen creation while the host comes up. */
    const val WAIT_MS = 12_000L
    private const val PENDING_MS = 30_000L
    private const val DISCOVERY_WAIT_MS = 12_000L
    private const val CONNECT_WAIT_MS = 10_000L
    private const val WINDOW_MS = 10 * 60_000L
    /** Only failed restarts are counted: a successful one happens on every USB reconnect (adbd restarts). */
    private const val MAX_FAILED_IN_WINDOW = 3
    private val RETRY_DELAYS_MS = longArrayOf(1_000, 3_000, 6_000)
    /**
     * h768 (A55 without Wi-Fi in the car): the wireless debugging port is new after an adbd restart, and mDNS is empty without Wi-Fi.
     * While there is Wi-Fi, [pinViaAdbd] asks adbd for tcpip:5555 (like `adb tcpip`); adbd sets service.adb.tcp.port and
     * then listens on that port on loopback too - we reach it without Wi-Fi. The property lives until the phone reboots.
     */
    const val FIXED_TCP_PORT = PhoneActivationPolicy.FIXED_TCP_PORT
    /**
     * Pinned port on Samsung (h768) and vivo (h1454, h1598: vivo restarts adbd on every screen on and off
     * and turns off Wi-Fi debugging, the host dies and cannot come back without 5555); Pixel does not restart adbd on USB mode change.
     */
    private val pinPort = restartsAdbdOnUsb(Build.MANUFACTURER)

    /** Manufacturers whose shell host is lost without a pinned port and USB debugging. */
    fun restartsAdbdOnUsb(maker: String?): Boolean =
        maker.equals("samsung", ignoreCase = true) || isVivo(maker)

    /** vivo (h1598): the host dies on every screen-off - the desktop is recreated on the restarted host (ADR 0083). */
    fun isVivo(maker: String?): Boolean = maker.equals("vivo", ignoreCase = true)
    /** On other brands - only by the "Restore activation" toggle (ADR 0073). */
    private fun pins(ctx: Context) = pinPort || DexPrefs(ctx).autoReactivate
    /** The activation launcher lives in the adbd cgroup: tcpip before it exits (READY + 6 s) would kill activation. */
    private const val PIN_AFTER_READY_MS = 15_000L

    /**
     * issue #285: after activation from the phone pin 5555 while there is Wi-Fi, so that silent reactivation reaches
     * adbd over loopback even without Wi-Fi. Only by the toggle; adbd restarts, the VDM host comes back by itself.
     */
    fun pinAfterActivation(context: Context) {
        val ctx = context.applicationContext
        if (!DexPrefs(ctx).autoReactivate) return
        if (!PhoneActivationState(ctx).paired || !PhoneAdb.hasIdentity(ctx)) return
        thread(name = "phone-pin", isDaemon = true) {
            Thread.sleep(PIN_AFTER_READY_MS)
            runCatching { pinViaAdbd(ctx) }.onFailure { log("tcpip после активации: ${it.javaClass.simpleName}") }
        }
    }

    private val busy = AtomicBoolean(false)
    @Volatile private var pendingUntil = 0L
    private val failed = ArrayDeque<Long>()

    /** A restart is in progress: new screens should wait rather than go straight to group 0. */
    val pending: Boolean get() = busy.get() && SystemClock.elapsedRealtime() < pendingUntil

    fun onHostDied(context: Context?) {
        val ctx = context?.applicationContext ?: return log("перезапуск хоста: нет контекста")
        blocker(ctx)?.let { return log("перезапуск хоста не делаю: $it") }
        val now = SystemClock.elapsedRealtime()
        synchronized(failed) {
            while (failed.isNotEmpty() && now - failed.first() > WINDOW_MS) failed.removeFirst()
            if (failed.size >= MAX_FAILED_IN_WINDOW) return log("перезапуск хоста не делаю: ${failed.size} неудачных за 10 мин")
        }
        if (!busy.compareAndSet(false, true)) return
        pendingUntil = now + PENDING_MS
        thread(name = "vdm-restart", isDaemon = true) {
            val ok = try { restart(ctx) } finally { busy.set(false); pendingUntil = 0 }
            // After busy=false: tcpip restarts adbd, the host dies once more and must come back the regular way.
            if (ok) pinViaAdbd(ctx)
        }
    }

    /**
     * h913 (S22 Ultra, A16, no Wi-Fi in the car): Samsung turns off wireless debugging as soon as the phone leaves
     * Wi-Fi, and the first restart over Wi-Fi, after which [pinViaAdbd] pins 5555, never happens.
     * So the port is pinned right at the first host connection, while the Wi-Fi from activation is still there.
     */
    fun onHostConnected(context: Context?) {
        val ctx = context?.applicationContext ?: return
        if (!pinPort || tcpipTried.get() || tcpPortProperty() == FIXED_TCP_PORT.toString()) return
        if (busy.get()) return // a successful restart will call pinViaAdbd itself
        if (!PhoneActivationState(ctx).paired || !PhoneAdb.hasIdentity(ctx)) return
        val wifiDebug = Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0)
        if (wifiDebug != 1) return log("tcpip при подключении: отладка по Wi-Fi уже выключена (adb_wifi=$wifiDebug)")
        thread(name = "vdm-pin", isDaemon = true) {
            runCatching { pinViaAdbd(ctx) }.onFailure { log("tcpip при подключении: ${it.javaClass.simpleName}") }
        }
    }

    /** null - restart allowed; otherwise the reason for the log. */
    private fun blocker(ctx: Context): String? = when {
        !VdmDesktop.supported -> "VDM-хост выключен (Android ниже 17, на 16 — тумблер в «Для разработчиков»)"
        !DelegatedDesktopAccess.isReady(ctx) -> "активация закончилась"
        !PhoneActivationState(ctx).paired || !PhoneAdb.hasIdentity(ctx) -> "активация не с телефона (нет пары adb)"
        Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0) != 1 &&
            !(pins(ctx) && tcpPortProperty() == FIXED_TCP_PORT.toString()) -> "отладка по Wi-Fi выключена, порт $FIXED_TCP_PORT не закреплён"
        else -> null
    }

    private fun restart(ctx: Context): Boolean {
        val started = SystemClock.elapsedRealtime()
        for ((attempt, delay) in RETRY_DELAYS_MS.withIndex()) {
            Thread.sleep(delay) // adbd comes back after the group is killed
            blocker(ctx)?.let { log("перезапуск хоста прерван: $it"); return false }
            if (VdmHostLink.connected) return true
            val outcome = runCatching { launch(ctx) }
            outcome.exceptionOrNull()?.let { e ->
                val reason = (e as? AdbAccessException)?.reason?.name ?: "${e.javaClass.simpleName}: ${e.message}"
                log("перезапуск хоста, попытка ${attempt + 1}: $reason")
            }
            if (outcome.isSuccess && waitConnected()) {
                log("хост перезапущен за ${SystemClock.elapsedRealtime() - started} мс (попытка ${attempt + 1})")
                return true
            }
        }
        synchronized(failed) { failed.addLast(SystemClock.elapsedRealtime()) }
        log("перезапуск хоста не удался: новые экраны пойдут обычным путём")
        return false
    }

    private val tcpipTried = AtomicBoolean(false)

    /**
     * h768test2: setprop service.adb.tcp.port from shell on Samsung A17 is forbidden, so we ask adbd itself -
     * the `tcpip:5555` service, like `adb tcpip 5555`. adbd sets the property and restarts (the host dies and comes back
     * over Wi-Fi). Done only with Wi-Fi and once per process, so as not to loop if the property does not hold.
     */
    private fun pinViaAdbd(ctx: Context) {
        if (!pins(ctx)) return
        if (tcpPortProperty() == FIXED_TCP_PORT.toString()) return
        if (!PhoneAdb.wifiAvailable(ctx)) return
        if (!tcpipTried.compareAndSet(false, true)) return
        val port = PhoneActivationState(ctx).connectPort
        if (port !in 1..65535) return log("tcpip: нет порта")
        val reply = runCatching {
            PhoneAdb.session(ctx, LocalAddressPolicy.LOOPBACK, port) { adb ->
                adb.open("tcpip:$FIXED_TCP_PORT").use { stream ->
                    runCatching { stream.source.readUtf8Line() }.getOrNull()?.trim().orEmpty()
                }
            }
        }
        log("tcpip:$FIXED_TCP_PORT через порт $port: ${reply.getOrNull()?.ifEmpty { "без ответа" }
            ?: reply.exceptionOrNull()?.let { (it as? AdbAccessException)?.reason?.name ?: it.javaClass.simpleName }}")
        Thread.sleep(3_000)
        log("tcpip: tcp.port=${tcpPortProperty() ?: "нет"}")
    }

    /**
     * Port: first the activation port (if adbd did not restart, it is alive), then the pinned 5555, then the adbd
     * property, then mDNS.
     * vdm4 on h821 and SM-S942B: the property was not read, mDNS found nothing in 12 s - everything is logged.
     */
    private fun launch(ctx: Context) {
        val saved = PhoneActivationState(ctx).connectPort
        if (saved in 1..65535) {
            try { return start(ctx, AdbEndpoint(LocalAddressPolicy.LOOPBACK, saved)) }
            catch (e: AdbAccessException) { log("порт активации $saved: ${e.reason}") }
        }
        if (pins(ctx) && saved != FIXED_TCP_PORT) {
            try { return start(ctx, AdbEndpoint(LocalAddressPolicy.LOOPBACK, FIXED_TCP_PORT)) }
            catch (e: AdbAccessException) { log("закреплённый порт $FIXED_TCP_PORT: ${e.reason} (tcp.port=${tcpPortProperty() ?: "нет"})") }
        }
        val property = propertyEndpoint()
        log("порт из свойства: ${property?.port ?: "нет"}; wifi=${PhoneAdb.wifiAvailable(ctx)} adb_wifi=${Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0)}")
        val endpoint = property?.takeIf { it.port != saved } ?: discover(ctx)
            ?: throw IllegalStateException("порт отладки по Wi-Fi не найден")
        start(ctx, endpoint)
        PhoneActivationState(ctx).connectPort = endpoint.port
    }

    private fun start(ctx: Context, endpoint: AdbEndpoint) {
        val hosts = listOf(LocalAddressPolicy.LOOPBACK, endpoint.host).distinct()
        var last: Exception? = null
        for (host in hosts) {
            try {
                PhoneAdb.session(ctx, host, endpoint.port) { adb ->
                    val uid = adb.shell("id -u")
                    if (uid.exitCode != 0 || !PhoneActivationPolicy.isShellUid(uid.output))
                        throw AdbAccessException(AdbStage.SHELL, AdbReason.SHELL_REJECTED)
                    adb.shell(VdmHostPolicy.startCommand(ctx.applicationInfo.sourceDir, ctx.packageName, Process.myPid()))
                }
                log("хост запущен заново через ${if (host == LocalAddressPolicy.LOOPBACK) "loopback" else "адрес телефона"}:${endpoint.port}")
                return
            } catch (e: AdbAccessException) {
                last = e
                val retry = e.reason == AdbReason.REFUSED || e.reason == AdbReason.TIMEOUT || e.reason == AdbReason.NETWORK_UNREACHABLE
                if (!retry) throw e
            }
        }
        throw last ?: IllegalStateException("нет адреса")
    }

    /** service.adb.tls.port: the main process without hidden API checks; SELinux may refuse - then mDNS. */
    private fun propertyEndpoint(): AdbEndpoint? =
        tlsPort().takeIf { it in 1..65535 }?.let { AdbEndpoint(LocalAddressPolicy.LOOPBACK, it) }

    /** Current wireless debugging port or 0. */
    fun tlsPort(): Int = runCatching {
        val get = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
        (get.invoke(null, "service.adb.tls.port") as? String)?.trim()?.toIntOrNull()
    }.getOrNull() ?: 0

    /** adbd already listens on 5555 (`adb tcpip 5555` from a computer or the tablet over USB, or our own pin). */
    fun fixedPortOpen(): Boolean = tcpPortProperty() == FIXED_TCP_PORT.toString()

    private fun tcpPortProperty(): String? = runCatching {
        val get = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
        (get.invoke(null, "service.adb.tcp.port") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun discover(ctx: Context): AdbEndpoint? {
        val found = AtomicReference<AdbEndpoint?>(null)
        var discovery: AdbDiscovery? = null // only on main
        val main = Handler(Looper.getMainLooper())
        main.post { discovery = runCatching { AdbDiscovery(ctx) { _, c -> if (c != null) found.set(c) }.also { it.start() } }.getOrNull() }
        try {
            val until = SystemClock.elapsedRealtime() + DISCOVERY_WAIT_MS
            while (found.get() == null && SystemClock.elapsedRealtime() < until) Thread.sleep(200)
        } finally {
            main.post { discovery?.close() }
        }
        log("mDNS: ${found.get()?.let { "порт ${it.port}" } ?: "порт connect не найден за $DISCOVERY_WAIT_MS мс"}")
        return found.get()
    }

    private fun waitConnected(): Boolean {
        val until = SystemClock.elapsedRealtime() + CONNECT_WAIT_MS
        while (SystemClock.elapsedRealtime() < until) {
            if (VdmHostLink.connected) return true
            Thread.sleep(200)
        }
        return false
    }

    private fun log(text: String) = AppLog.i("VDM $text", false)
}
