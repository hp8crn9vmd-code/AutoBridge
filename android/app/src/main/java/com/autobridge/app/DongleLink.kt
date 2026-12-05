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
 * Режим «свисток» из [BridgeService] (ADR 0109, порция 6): слушатель :7250 и приём стика в сессию.
 * Состояние сервиса - лямбдами. Всё на главной нити, accept - на нити слушателя.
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
    /** Слушаем :7250, пока не Стоп; живёт и между сессиями, сервис в это время не гасим. Только главная нить. */
    private var listener: DongleListener? = null
    /** Режим свистка включён. */
    val on: Boolean get() = listener != null

    /**
     * Свисток: слушаем :7250 на всех интерфейсах (точку доступа раздаёт телефон, стик подключается к её шлюзу).
     * Слушатель живёт до Стопа и переживает сессии: после обрыва стик подключается заново.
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

    /** Режим свистка выключен (Стоп, сервис гасится). Принятый сокет остаётся сессии. Только главная нить. */
    fun stop(why: String) {
        val l = listener ?: return
        listener = null
        l.close()
        CarLifeState.dongle = false
        if (!hasSession()) CarLifeState.wireless = null
        WLog.ev(WLog.TCP, "dongle-stop", "why" to why)
    }

    /** Стик подключился (нить main). Занято или режим уже выключен: сокет закрываем. */
    private fun onSocket(from: DongleListener, sock: java.net.Socket, attempt: Int = 0) {
        val peer = sock.inetAddress?.hostAddress ?: "?"
        // Слушатель только что закрыл старый сокет свистка: даём старой сессии до 3 с закрыться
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
        } catch (e: java.io.IOException) {      // стик успел отвалиться между accept и этим местом
            AppLog.i("сервис: свисток $peer отвалился до старта сессии: ${e.message}")
            sock.close()
            return
        }
        CarLifeState.wireless = ctx.getString(R.string.dongle_state_connected, peer)
        startSession(transport)
    }

    /** Сессия закрылась (нить main): слушатель свистка живёт дальше, снова ждём стик. */
    fun onSessionClosed(reason: String) {
        if (listener != null && !stopRequested()) {
            // свисток: ServerSocket живёт дальше, стик подключится заново; сервис не гасим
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
