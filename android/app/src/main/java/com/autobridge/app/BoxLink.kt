package com.autobridge.app

import android.content.Context
import android.os.Handler
import com.autobridge.app.link.CarTransport
import com.autobridge.app.link.StreamTransport
import com.autobridge.app.link.TransportCaps
import com.autobridge.app.link.box.BoxConnector
import com.autobridge.app.link.box.BoxNoLinkException
import com.autobridge.app.link.car.BOX_MAX_FAILS
import com.autobridge.app.link.car.CarProfile
import com.autobridge.app.link.car.WlMode
import com.autobridge.app.link.car.WlModePrefs
import com.autobridge.app.link.car.WlPolicy
import com.autobridge.app.link.car.WlStage
import com.autobridge.app.link.diag.WLog

/**
 * Box mode from [BridgeService] (ADR 0109, portion 5): connecting to the box, reconnecting after drops and failures.
 * Service state through lambdas. Everything on the main thread except the handshake on the box-connect thread.
 */
internal class BoxLink(
    private val ctx: Context,
    private val main: Handler,
    private val stopRequested: () -> Boolean,
    private val clearStop: () -> Unit,
    private val hasSession: () -> Boolean,
    private val cancelAutoOff: () -> Unit,
    private val failStart: () -> Unit,
    private val startSession: (CarTransport) -> Unit,
) {
    /** Box mode: the phone plays wireless AA and connects to the box (BT handshake + Wi-Fi + :6733). Exists while a connect or its session runs. */
    private var box: BoxConnector? = null
    /**
     * The box is on (ACTION_BOX or the box ACL): in BOX mode we reconnect by ourselves after drops and failures. Stop and
     * [BOX_MAX_FAILS] failures in a row clear it until the next ACL_CONNECTED or ACTION_BOX. Main thread only.
     */
    var wanted = false
    /** Box connect failures in a row; reset by a session start, ACTION_BOX and ACTION_BOX_AUTO. Main thread only. */
    private var fails = 0
    private val rearmTick = Runnable { rearm() }
    /** The box keeps the service alive, like the dongle. */
    val on: Boolean get() = box != null || wanted
    /** A box connect or session is running. */
    val connecting: Boolean get() = box != null

    /** Box mode: the BT handshake and Wi-Fi on a background thread, then the :6733 socket goes to the session. */
    fun start() {
        if (box != null) {
            AppLog.i("сервис: режим бокса: уже иду, повторный старт игнорирую")
            return
        }
        main.removeCallbacks(rearmTick)
        clearStop()
        // The MAC from the profile is the box only in BOX mode; otherwise it is the car, so search the box by name as before
        val mode = WlModePrefs(ctx).mode
        val c = BoxConnector(ctx, mac = if (mode == WlMode.BOX) CarProfile(ctx).btMac else null)
        box = c
        // NO_LINK is kept through retries until the link appears: the screen does not blink "waiting" every 10 s
        if (CarLifeState.wlStage != WlStage.NO_LINK) CarLifeState.wlStage = WlStage.WAIT
        CarLifeState.wireless = ctx.getString(R.string.box_connecting)
        CarLifeState.status = CarLifeState.wireless!!
        WLog.begin(TransportCaps.USB_TCP.kind, "mode" to "box", "wl" to mode.name)
        AppLog.i("сервис: режим бокса — рукопожатие с боксом")
        Thread({
            try {
                val sock = c.connect()
                main.post { onSocket(c, sock) }
            } catch (e: Exception) {
                AppLog.i("режим бокса: не вышло: ${e.message}")
                main.post {
                    if (box !== c) return@post      // stopped (Stop, finish): do not overwrite the status
                    box = null
                    c.release()
                    fails++
                    // NO_LINK - the handshake gave an address but there is no link; a failed handshake - wait again
                    CarLifeState.wlStage = if (e is BoxNoLinkException) WlStage.NO_LINK else WlStage.WAIT
                    CarLifeState.wireless = ctx.getString(R.string.box_failed, e.message ?: "?")
                    CarLifeState.status = CarLifeState.wireless!!
                    if (!hasSession()) scheduleRearm(afterSession = false)
                }
            }
        }, "box-connect").start()
    }

    /** The box's ACL_CONNECTED (BOX mode): connect at once. A running session is left alone; we reconnect by ourselves after it. */
    fun onAuto() {
        cancelAutoOff()
        wanted = true
        fails = 0
        if (hasSession() || box != null) {
            WLog.ev(WLog.TRIGGER, "box-auto-mark", "why" to if (hasSession()) "session" else "connecting")
            return
        }
        WLog.ev(WLog.TRIGGER, "box-auto-start")
        start()
    }

    /**
     * After a box session ends or a connect fails: BOX mode and the box not stopped by the person - reconnect
     * after a pause ([WlPolicy.boxRearmMs]), Bluetooth is not checked. After [BOX_MAX_FAILS] failures in a row the box is off until
     * the next ACL_CONNECTED or a manual start; the service is stopped if nothing else is there.
     */
    fun scheduleRearm(afterSession: Boolean) {
        main.removeCallbacks(rearmTick)
        val ms = if (stopRequested()) null else WlPolicy.boxRearmMs(WlModePrefs(ctx).mode, wanted, afterSession, fails)
        WLog.ev(WLog.TRIGGER, "box-rearm", "ms" to ms, "fails" to fails, "after" to if (afterSession) "session" else "fail")
        if (ms != null) {
            if (CarLifeState.wlStage != WlStage.NO_LINK) CarLifeState.wlStage = WlStage.WAIT
            main.postDelayed(rearmTick, ms)
            return
        }
        wanted = false
        val noLink = CarLifeState.wlStage == WlStage.NO_LINK      // the last failure was on Wi-Fi: keep the "no box Wi-Fi" card
        failStart()      // finish() resets the stage to OFF
        CarLifeState.wlStage = if (noLink) WlStage.NO_LINK else WlStage.OFF
    }

    private fun rearm() {
        if (stopRequested() || hasSession() || box != null) return
        if (!wanted || WlModePrefs(ctx).mode != WlMode.BOX) {      // the mode was changed while we waited out the pause
            wanted = false
            failStart()
            return
        }
        start()
    }

    /** The socket to the box data server is ready (main thread). Busy/off - close it. */
    private fun onSocket(from: BoxConnector, sock: java.net.Socket) {
        if (box !== from || stopRequested() || hasSession()) {
            try { sock.close() } catch (_: Exception) {}
            from.release()
            if (box === from) box = null
            return
        }
        val peer = sock.inetAddress?.hostAddress ?: "бокс"
        val transport = try {
            StreamTransport(sock.getInputStream(), sock.getOutputStream(), TransportCaps.USB_TCP, "Бокс $peer", closeFd = { sock.close() })
        } catch (e: java.io.IOException) {
            AppLog.i("режим бокса: сокет отвалился до старта: ${e.message}")
            try { sock.close() } catch (_: Exception) {}
            box = null; from.release()
            fails++
            scheduleRearm(afterSession = false)
            return
        }
        CarLifeState.wireless = ctx.getString(R.string.box_connected, peer)
        CarLifeState.wlStage = WlStage.LINK      // UP - when the head unit speaks (CarLifeSession, HU_PROTOCOL_VERSION)
        fails = 0
        startSession(transport)
        if (!hasSession()) {
            // the session did not start (desktop not activated, the bridge did not come up): a retry would hit the same, turn the box off
            stop("нет сессии")
            wanted = false
            CarLifeState.wlStage = WlStage.OFF
            failStart()
        }
    }

    /** A box connect or session ended (Stop, session end, destruction). Release the box network; [wanted] is left alone. */
    fun stop(why: String) {
        val c = box ?: return
        box = null
        c.cancel()
        c.release()
        WLog.ev(WLog.TCP, "box-stop", "why" to why)
    }

    /** An explicit start or the box ACL: clear "stopped by the person" and the failure count. */
    fun arm() {
        wanted = true
        fails = 0
    }

    /** Reconnecting is no longer needed (Stop, finish, destruction); a connect in progress is left alone. */
    fun cancelRearm() {
        wanted = false
        main.removeCallbacks(rearmTick)
    }
}
