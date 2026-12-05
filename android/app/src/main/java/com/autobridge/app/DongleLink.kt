package com.autobridge.app

import android.content.Context
import android.os.Handler
import com.autobridge.app.link.CarTransport
import com.autobridge.app.link.DongleListener
import com.autobridge.app.link.StreamTransport
import com.autobridge.app.link.TransportCaps
import com.autobridge.app.link.diag.NetProbe
import com.autobridge.app.link.diag.WLog

/**
 * Dongle mode from [BridgeService] (ADR 0109, portion 6): the :7250 listener and taking the stick into a session.
 * Service state via lambdas. Everything on the main thread, accept on the listener thread.
 */
internal class DongleLink(
    private val ctx: Context,
    private val main: Handler,
    private val stopRequested: () -> Boolean,
    private val clearStop: () -> Unit,
    private val hasSession: () -> Boolean,
    private val failStart: () -> Unit,
    private val startSession: (CarTransport) -> Unit,
) {
    /** Listen on :7250 until Stop; it lives between sessions too, and the service is not stopped meanwhile. Main thread only. */
    private var listener: DongleListener? = null
    /** Dongle mode is on. */
    val on: Boolean get() = listener != null

    /**
     * Dongle: listen on :7250 on all interfaces (the phone runs the hotspot, the stick connects to its gateway).
     * The listener lives until Stop and survives sessions: after a drop the stick connects again.
     */
    fun start() {
        if (listener != null) {
            AppLog.i("сервис: свисток: уже жду, повторный старт игнорирую")
            return
        }
        clearStop()
        val l = try {
            lateinit var self: DongleListener
            self = DongleListener { sock -> main.post { onSocket(self, sock) } }
            self.open()
        } catch (e: Exception) {
            AppLog.e("свисток: порт ${DongleListener.PORT} не открылся", e)
            CarLifeState.status = ctx.getString(R.string.dongle_state_bind_failed, DongleListener.PORT)
            CarLifeState.wireless = CarLifeState.status
            failStart()
            return
        }
        listener = l
        CarLifeState.dongle = true
        CarLifeState.wireless = ctx.getString(R.string.dongle_state_waiting, DongleListener.PORT)
        CarLifeState.status = CarLifeState.wireless!!
        WLog.begin(TransportCaps.USB_TCP.kind, "port" to DongleListener.PORT, "ACCESS_LOCAL_NETWORK" to NetProbe.localNetworkGranted(ctx))
        AppLog.i("сервис: свисток, слушаю :${DongleListener.PORT}")
    }

    /** Dongle mode is off (Stop, the service is stopping). The accepted socket stays with the session. Main thread only. */
    fun stop(why: String) {
        val l = listener ?: return
        listener = null
        l.close()
        CarLifeState.dongle = false
        if (!hasSession()) CarLifeState.wireless = null
        WLog.ev(WLog.TCP, "dongle-stop", "why" to why)
    }

    /** The stick connected (main thread). Busy or the mode is already off: close the socket. */
    private fun onSocket(from: DongleListener, sock: java.net.Socket, attempt: Int = 0) {
        val peer = sock.inetAddress?.hostAddress ?: "?"
        // The listener has just closed the old dongle socket: give the old session up to 3 s to close
        if (hasSession() && listener === from && !stopRequested() && attempt < DONGLE_REPLACE_TRIES) {
            main.postDelayed({ onSocket(from, sock, attempt + 1) }, DONGLE_REPLACE_STEP_MS)
            return
        }
        if (listener !== from || stopRequested() || hasSession()) {
            AppLog.i("сервис: свисток $peer отклонён (сессия ${if (hasSession()) "идёт" else "не нужна"}, режим ${if (listener === from) "включён" else "выключен"})")
            WLog.ev(WLog.TCP, "dongle-reject", "peer" to peer, "why" to if (hasSession()) "session" else "off")
            try {
                sock.close()
            } catch (_: Exception) {
            }
            return
        }
        val transport = try {
            StreamTransport(sock.getInputStream(), sock.getOutputStream(), TransportCaps.USB_TCP, "Свисток $peer", closeFd = { sock.close() })
        } catch (e: java.io.IOException) {      // the stick dropped off between accept and this point
            AppLog.i("сервис: свисток $peer отвалился до старта сессии: ${e.message}")
            sock.close()
            return
        }
        CarLifeState.wireless = ctx.getString(R.string.dongle_state_connected, peer)
        startSession(transport)
    }

    /** The session closed (main thread): the dongle listener lives on, we wait for the stick again. */
    fun onSessionClosed(reason: String) {
        if (listener != null && !stopRequested()) {
            // dongle: the ServerSocket lives on, the stick will connect again; the service is not stopped
            CarLifeState.wireless = ctx.getString(R.string.dongle_state_waiting, DongleListener.PORT)
            CarLifeState.status = CarLifeState.wireless!!
            WLog.ev(WLog.TCP, "dongle-rearm", "after" to reason)
        }
    }

    private companion object {
        const val DONGLE_REPLACE_TRIES = 15
        const val DONGLE_REPLACE_STEP_MS = 200L
    }
}
