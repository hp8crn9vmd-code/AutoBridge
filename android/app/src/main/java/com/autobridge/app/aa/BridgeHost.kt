package com.autobridge.app.aa

import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Lifecycle of the bridge's AA side (implemented by AaConnector). */
interface AaLifecycle {
    fun start()

    /** Close AA properly (ByeBye, flush, EOF, close); onDone is called from a separate thread when everything is closed. */
    fun stop(onDone: () -> Unit)
}

/** A one-shot source may fail before its host receives the asynchronous failure callback. */
interface TerminalSource {
    val isTerminated: Boolean
}

/** Optional source capability. A true result accepts an asynchronous request, not a hardware ACK. */
interface DesktopPowerControl {
    fun setPhoneScreenOff(off: Boolean): Boolean
}

/** Navigation belongs only to a currently attached desktop session. */
interface DesktopNavigation {
    fun showDesktop(): Boolean
}

/**
 * The bridge's AA side lives for the SERVICE's lifetime, not one CarLife USB session. A physical USB break (EIO)
 * closes the CarLife session, but the AA session stays "warm" for graceMs: if USB comes back, the new
 * CarLife session picks up the live AA (core.attach + START -> keyframe), if not or Stop is pressed,
 * AA is closed properly. The one-shot server 5277 must not get a new connection while
 * the previous one is alive: one connector per host, and a new host waits until the previous one closes (previous).
 */
class BridgeHost(
    val core: AaBridgeCore,
    private val connector: AaLifecycle,
    private val scheduler: ScheduledExecutorService,
    private val log: (String, Boolean) -> Unit,
    private val graceMs: Long = GRACE_MS,
    private val previous: BridgeHost? = null,
    private val onTornDown: () -> Unit = {},
    private val previousStopTimeoutMs: Long = 15_000,
) {
    private var started = false
    private var tearingDown = false
    private var grace: ScheduledFuture<*>? = null
    private val tornDownLatch = CountDownLatch(1)

    /** AA fully closed (ByeBye, EOF, close). */
    val isTornDown: Boolean get() = tornDownLatch.count == 0L

    /** The host is closing or closed: a new CarLife session must be attached to a new host. */
    @get:Synchronized
    val isDead: Boolean get() = tearingDown || (connector as? TerminalSource)?.isTerminated == true

    @get:Synchronized
    val isInGrace: Boolean get() = grace != null

    fun awaitTornDown(timeoutMs: Long): Boolean = tornDownLatch.await(timeoutMs, TimeUnit.MILLISECONDS)

    /** Never create a source or apply a screen command to a retired / detached USB session. */
    @Synchronized
    fun setPhoneScreenOff(off: Boolean): Boolean {
        if (!started || isDead || grace != null) return false
        return (connector as? DesktopPowerControl)?.setPhoneScreenOff(off) ?: false
    }

    @Synchronized
    fun showDesktop(): Boolean {
        if (!started || isDead || grace != null) return false
        return (connector as? DesktopNavigation)?.showDesktop() ?: false
    }

    /** New CarLife session: cancel grace, on the first one start AA. false = the host is already closing. */
    @Synchronized
    fun onUsbSessionStarted(): Boolean {
        if (isDead) return false
        grace?.let {
            it.cancel(false)
            grace = null
            log("BRIDGE USB вернулся в grace-окно: AA-сессия жива, переиспользую", true)
        }
        if (!started) {
            started = true
            val prev = previous
            if (prev != null && !prev.isTornDown) {
                // server 5277 is one-shot: a new connection only after the previous one is fully closed
                log("BRIDGE жду полного закрытия предыдущей AA-сессии перед новым подключением", true)
                Thread({
                    val closed = prev.awaitTornDown(previousStopTimeoutMs)
                    synchronized(this) {
                        if (!tearingDown) {
                            if (closed && !isDead) connector.start()
                            else tearDown("предыдущий источник не подтвердил закрытие; новый запуск отменён")
                        }
                    }
                }, "aa-host-start").start()
            } else {
                connector.start()
            }
        }
        return true
    }

    /** CarLife session closed. immediate (Stop button / bridge off) - close AA right away, otherwise hold for graceMs. */
    @Synchronized
    fun onUsbSessionClosed(immediate: Boolean) {
        if (tearingDown) return
        if (immediate) {
            tearDown("остановлено пользователем")
            return
        }
        grace?.cancel(false)
        log("BRIDGE USB закрыт: держу AA тёплой ${graceMs} мс", true)
        AaState.status = "мост: USB потерян, AA жива ${graceMs / 1000} с"
        grace = scheduler.schedule({ onGraceExpired() }, graceMs, TimeUnit.MILLISECONDS)
    }

    private fun onGraceExpired() {
        synchronized(this) {
            if (tearingDown || grace == null) return
            grace = null
            tearDown("USB не вернулся за ${graceMs} мс")
        }
    }

    /** Close AA now (Stop, service destroyed, mode change). */
    @Synchronized
    fun shutdown(why: String) {
        if (tearingDown) return
        tearDown(why)
    }

    private fun tearDown(why: String) {
        tearingDown = true
        grace?.cancel(false)
        grace = null
        log("BRIDGE закрываю AA ($why): ByeBye, flush, EOF, close", true)
        if (!started) {
            tornDownLatch.countDown()
            onTornDown()
            return
        }
        connector.stop {
            tornDownLatch.countDown()
            onTornDown()
        }
    }

    companion object {
        /** How long to keep the AA session alive after USB loss. */
        const val GRACE_MS = 8_000L
    }
}
