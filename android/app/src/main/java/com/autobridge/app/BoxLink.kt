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
 * Режим бокса из [BridgeService] (ADR 0109, порция 5): подключение к боксу, переподключение после обрыва и неудач.
 * Состояние сервиса - лямбдами. Всё на главной нити, кроме рукопожатия на нити box-connect.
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
    /** Режим бокса: телефон играет беспроводной AA, коннектится к боксу (BT-рукопожатие + Wi-Fi + :6733). Есть, пока идёт подключение или его сессия. */
    private var box: BoxConnector? = null
    /**
     * Бокс включён (ACTION_BOX или ACL бокса): в режиме BOX после обрыва и неудачи переподключаемся сами. Стоп и
     * [BOX_MAX_FAILS] неудач подряд снимают до следующего ACL_CONNECTED или ACTION_BOX. Только главная нить.
     */
    var wanted = false
    /** Неудачи подключения к боксу подряд; обнуляется стартом сессии, ACTION_BOX и ACTION_BOX_AUTO. Только главная нить. */
    private var fails = 0
    private val rearmTick = Runnable { rearm() }
    /** Бокс держит сервис живым, как свисток. */
    val on: Boolean get() = box != null || wanted
    /** Идёт подключение или сессия бокса. */
    val connecting: Boolean get() = box != null

    /** Режим бокса: на фоновой нити делаем BT-рукопожатие и Wi-Fi, затем сокет :6733 отдаём в сессию. */
    fun start() {
        if (box != null) {
            AppLog.i("сервис: режим бокса: уже иду, повторный старт игнорирую")
            return
        }
        main.removeCallbacks(rearmTick)
        clearStop()
        // MAC из профиля - бокс только в режиме BOX; иначе там машина, ищем бокс по имени, как раньше
        val mode = WlModePrefs(ctx).mode
        val c = BoxConnector(ctx, mac = if (mode == WlMode.BOX) CarProfile(ctx).btMac else null)
        box = c
        // NO_LINK держим через повторы, пока звено не появится: экран не мигает «жду» каждые 10 с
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
                    if (box !== c) return@post      // остановлен (Стоп, finish): статус не перетираем
                    box = null
                    c.release()
                    fails++
                    // NO_LINK - рукопожатие дало адрес, а связи нет; сорвавшееся рукопожатие - снова ждём
                    CarLifeState.wlStage = if (e is BoxNoLinkException) WlStage.NO_LINK else WlStage.WAIT
                    CarLifeState.wireless = ctx.getString(R.string.box_failed, e.message ?: "?")
                    CarLifeState.status = CarLifeState.wireless!!
                    if (!hasSession()) scheduleRearm(afterSession = false)
                }
            }
        }, "box-connect").start()
    }

    /** ACL_CONNECTED бокса (режим BOX): подключаемся сразу. Идущую сессию не трогаем, после неё переподключимся сами. */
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
     * После конца сессии бокса или неудачи подключения: режим BOX и бокс не остановлен человеком - переподключаемся
     * через паузу ([WlPolicy.boxRearmMs]), Bluetooth не смотрим. После [BOX_MAX_FAILS] неудач подряд бокс выключен до
     * следующего ACL_CONNECTED или ручного старта, сервис гасим, если больше ничего нет.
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
        val noLink = CarLifeState.wlStage == WlStage.NO_LINK      // последняя неудача на Wi-Fi: карточку «нет Wi-Fi бокса» оставляем
        failStart()      // finish() сбрасывает этап в OFF
        CarLifeState.wlStage = if (noLink) WlStage.NO_LINK else WlStage.OFF
    }

    private fun rearm() {
        if (stopRequested() || hasSession() || box != null) return
        if (!wanted || WlModePrefs(ctx).mode != WlMode.BOX) {      // режим сменили, пока ждали паузу
            wanted = false
            failStart()
            return
        }
        start()
    }

    /** Сокет к серверу данных бокса готов (нить main). Занято/выключено — закрываем. */
    private fun onSocket(from: BoxConnector, sock: java.net.Socket) {
        if (box !== from || stopRequested()() || hasSession()) {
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
        CarLifeState.wlStage = WlStage.LINK      // UP - когда ГУ заговорит (CarLifeSession, HU_PROTOCOL_VERSION)
        fails = 0
        startSession(transport)
        if (!hasSession()) {
            // сессия не стартовала (рабочий стол не активирован, мост не поднялся): повтор упрётся в то же, бокс выключаем
            stop("нет сессии")
            wanted = false
            CarLifeState.wlStage = WlStage.OFF
            failStart()
        }
    }

    /** Подключение или сессия бокса кончились (Стоп, конец сессии, уничтожение). Отпускаем сеть бокса; [wanted] не трогаем. */
    fun stop(why: String) {
        val c = box ?: return
        box = null
        c.cancel()
        c.release()
        WLog.ev(WLog.TCP, "box-stop", "why" to why)
    }

    /** Явный старт или ACL бокса: снимаем «остановлено человеком» и счёт неудач. */
    fun arm() {
        wanted = true
        fails = 0
    }

    /** Переподключение больше не нужно (Стоп, finish, уничтожение); подключение не трогает. */
    fun cancelRearm() {
        wanted = false
        main.removeCallbacks(rearmTick)
    }
}
