package com.autobridge.app

import android.app.KeyguardManager
import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.PowerManager
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.aa.BridgeHost
import com.autobridge.app.aa.VideoGeometry
import com.autobridge.app.dex.DesktopAccess
import com.autobridge.app.dex.DesktopFailure
import com.autobridge.app.dex.DesktopRecoveryPolicy
import com.autobridge.app.dex.DexState
import com.autobridge.app.link.TransportCaps

/**
 * Восстановление рабочего стола из [BridgeService] (ADR 0109, порция 7): после отказа источника при живой
 * USB-сессии поднимаем новый хост на том же ядре. Хост, сессия и создание хоста - лямбдами. Только главная нить.
 */
internal class DesktopRecovery(
    private val ctx: Context,
    private val main: Handler,
    private val alive: () -> Boolean,
    private val stopRequested: () -> Boolean,
    private val session: () -> CarLifeSession?,
    private val host: () -> BridgeHost?,
    private val setHost: (BridgeHost) -> Unit,
    private val createHost: (AaPrefs, VideoGeometry, Int, BridgeHost?, AaBridgeCore?) -> BridgeHost?,
) {
    private val policy = DesktopRecoveryPolicy()
    private data class Recovery(val attempt: DesktopRecoveryPolicy.Attempt, val session: CarLifeSession, val owner: BridgeHost,
        val reason: DesktopFailure)
    private var pending: Recovery? = null

    /** Новое физическое подключение: бюджет восстановления заново; восстановление его не обновляет. */
    fun newConnection() {
        cancel()
        policy.newConnection()
    }

    /** Всё состояние восстановления принадлежит сервису, а не Activity. */
    private fun canRecover(current: CarLifeSession): Boolean = runCatching {
        alive() && !stopRequested() && session() === current &&
            current.transportKind == TransportCaps.USB_AOA.kind && DesktopAccess.isReady(ctx) &&
            ctx.getSystemService(PowerManager::class.java).isInteractive &&
            !ctx.getSystemService(KeyguardManager::class.java).isDeviceLocked &&
            ctx.getSystemService(UsbManager::class.java).let { usb ->
                usb.accessoryList.orEmpty().any { usb.hasPermission(it) }
            }
    }.getOrDefault(false)

    /**
     * h1598: VDM-хост умер вместе с adbd и уже перезапускается. Его дисплей не зависит от экрана телефона и USB,
     * поэтому без проверок экрана, блокировки и аксессуара - иначе на vivo по Wi-Fi стол не вернётся никогда.
     */
    private fun canRecover(current: CarLifeSession, reason: DesktopFailure): Boolean = when (reason) {
        DesktopFailure.HELPER_UNAVAILABLE -> canRecover(current)
        DesktopFailure.VDM_HOST_RESTARTING -> runCatching {
            alive() && !stopRequested() && session() === current && DesktopAccess.isReady(ctx)
        }.getOrDefault(false)
        DesktopFailure.OTHER -> false
    }

    fun onSourceFailed(owner: BridgeHost, reason: DesktopFailure) {
        if (host() !== owner) {
            // переподключение могло уже заменить завершённый хост: закрываем только защёлку старого, её может ждать преемник
            owner.shutdown("завершение предыдущего источника")
            return
        }
        val current = session()
        val attempt = policy.begin(current != null && canRecover(current, reason),
            renew = reason == DesktopFailure.VDM_HOST_RESTARTING)
        if (attempt != null && current != null) {
            pending = Recovery(attempt, current, owner, reason)
            AppLog.i("DESKTOP recovery planned attempt=${attempt.number}/${DesktopRecoveryPolicy.DELAYS_MS.size}; server ready, keep CarLife transport", false)
        }
        // TerminalSource не даёт переиспользовать хост в grace ещё до этого колбэка
        owner.shutdown("источник рабочего стола завершился")
    }

    /** Хост закрыт (нить main): его ли ждало восстановление; нет - гасим ядро, да - через паузу поднимаем новый. */
    fun onHostTornDown(owner: BridgeHost) {
        val recovery = pending
        val recovering = recovery != null && recovery.owner === owner && policy.isCurrent(recovery.attempt)
        if (!recovering) owner.core.dispose()      // recover переиспользует ядро этого хоста
        if (recovery != null && recovering) {
            // колбэк подтверждает закрытие и привилегированного производителя, и энкодера с Surface
            DexState.error = null
            DexState.status = ctx.getString(R.string.desk_recovering, recovery.attempt.number)
            main.postDelayed({ recover(recovery) }, recovery.attempt.delayMs)
        }
    }

    private fun recover(recovery: Recovery) {
        // ядро хоста держали ради восстановления: не вышло - гасим его нити
        if (!tryRecover(recovery)) recovery.owner.core.dispose()
    }

    private fun tryRecover(recovery: Recovery): Boolean {
        if (pending !== recovery || !policy.consume(recovery.attempt)) return false
        pending = null
        if (host() != null || session() !== recovery.session || !recovery.owner.isTornDown) return false
        // после паузы проверяем заново: Стоп, отключение, отозванный доступ, смерть сервера или блокировка отменяют восстановление
        if (!canRecover(recovery.session, recovery.reason)) {
            DexState.error = ctx.getString(R.string.desk_recovery_stopped)
            AppLog.i("DESKTOP recovery cancelled: current session/access no longer eligible", false)
            return false
        }
        val core = recovery.owner.core
        if (!core.rearmDesktopSurfaceAfterStop()) {
            DexState.error = ctx.getString(R.string.desk_recovery_screen_busy)
            return false
        }
        val replacement = createHost(AaPrefs(ctx), core.videoMode, core.densityOverride, recovery.owner, core) ?: return false
        setHost(replacement)
        AppLog.i("DESKTOP recovery bind attempt=${recovery.attempt.number}/${DesktopRecoveryPolicy.DELAYS_MS.size}; fresh producer and encoder generation", false)
        replacement.onUsbSessionStarted()
        return true
    }

    fun cancel() {
        pending = null
        policy.cancel()
    }
}
