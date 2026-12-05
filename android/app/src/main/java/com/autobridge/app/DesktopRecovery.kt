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
 * Desktop recovery from [BridgeService] (ADR 0109, portion 7): after the source fails while the USB session is alive,
 * bring up a new host on the same core. The host, session and host creation via lambdas. Main thread only.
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

    /** A new physical connection: the recovery budget starts over; recovery itself does not refresh it. */
    fun newConnection() {
        cancel()
        policy.newConnection()
    }

    /** All recovery state belongs to the service, not the Activity. */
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
     * h1598: the VDM host died together with adbd and is already restarting. Its display does not depend on the phone screen or USB,
     * so no screen, lock or accessory checks - otherwise on vivo over Wi-Fi the desktop would never come back.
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
            // a reconnect may already have replaced the finished host: close only the old one's latch, a successor may be waiting on it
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
        // TerminalSource prevents reusing a host in grace even before this callback
        owner.shutdown("источник рабочего стола завершился")
    }

    /** The host closed (main thread): whether recovery was waiting for it; no - stop the core, yes - bring up a new one after a pause. */
    fun onHostTornDown(owner: BridgeHost) {
        val recovery = pending
        val recovering = recovery != null && recovery.owner === owner && policy.isCurrent(recovery.attempt)
        if (!recovering) owner.core.dispose()      // recover reuses this host's core
        if (recovery != null && recovering) {
            // the callback confirms closing both the privileged producer and the encoder with its Surface
            DexState.error = null
            DexState.status = ctx.getString(R.string.desk_recovering, recovery.attempt.number)
            main.postDelayed({ recover(recovery) }, recovery.attempt.delayMs)
        }
    }

    private fun recover(recovery: Recovery) {
        // the host core was kept for recovery: it did not work out, stop its threads
        if (!tryRecover(recovery)) recovery.owner.core.dispose()
    }

    private fun tryRecover(recovery: Recovery): Boolean {
        if (pending !== recovery || !policy.consume(recovery.attempt)) return false
        pending = null
        if (host() != null || session() !== recovery.session || !recovery.owner.isTornDown) return false
        // re-check after the pause: Stop, disconnect, revoked access, server death or the lock screen cancel recovery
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
