package com.autobridge.app

import android.os.SystemClock
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.DupDownFilter

/**
 * Касания и аппаратные кнопки ГУ -> мост (этап 3 плана, ADR 0104): перенесено из CarLifeSession без изменения
 * поведения. Вызывается с нити чтения транспорта, как раньше.
 */
internal class CarLifeTouchInput(private val bridge: AaBridgeCore, private val touchToFrame: TouchToFrame) {
    var touchMode = "не было тачей"
        private set
    var touchCount = 0
        private set
    private var maxFingers = 0
    private var lastMoveFingers = 0
    private var singleDownHeld = false
    private var singleDownX = -1
    private var singleDownY = -1
    private var singleDownMs = 0L
    private var dupDownCount = 0

    /** Не писать сообщение в лог: MOVE (жестовый или TOUCH_ACTION после первых 20 событий). */
    fun quiet(m: CmdMsg): Boolean =
        m.type == Msg.TOUCH_ACTION_MOVE || (m.type == Msg.TOUCH_ACTION && touchCount > 20 && isMove(m.body))

    private fun isMove(body: ByteArray): Boolean {
        val f = PbReader.parse(body) ?: return false
        return ((PbReader.int(f, 1) ?: -1) and 0xFF) == 2
    }

    fun onTouch(m: CmdMsg) {
        if (m.type == Msg.TOUCH_CAR_HARD_KEY_CODE) {
            val code = PbReader.parse(m.body)?.let { PbReader.int(it, 1) }
            AppLog.i("== HARD KEY keycode=$code")
            if (code != null) bridge.onCarlifeHardKey(code)
            return
        }
        val t = CarlifeTouch.parse(m.type, m.body) ?: return
        setTouchMode(
            if (m.type == Msg.TOUCH_ACTION) "TOUCH_ACTION (прозрачный, TRANSPARENT_SEND_TOUCH_EVENT=true)"
            else "жестовый (отдельные коды 0x68002..0x6800D)"
        )
        touchCount++
        val n = t.fingers
        if (n > 1 && maxFingers < 2) AppLog.i("== МУЛЬТИТАЧ: ГУ шлёт второй палец (action=${t.action} тело=${m.body.size} байт)")
        maxFingers = maxOf(maxFingers, n)
        // для чек-листа щипка: сырой action, пальцы, длина тела; MOVE только при смене числа пальцев, иначе лог раздует
        if (t.masked != 2 || n != lastMoveFingers) {
            AppLog.i("TOUCH action=${t.action} пальцев=$n тело=${m.body.size} байт", false)
            lastMoveFingers = if (t.masked == 2) n else 0
        }
        // Honda (h725 Civic 20772104, h864 XR-V 20772122) шлёт каждое касание как DOWN, DOWN, UP с теми же x,y.
        // Повтор DOWN без UP лаунчер считает вторым нажатием: «Настройки» мигают, «Назад» двойное.
        // Авто = любая ГУ, но только повтор в окне DupDownFilter.AUTO_WINDOW_MS: у ГУ, теряющей UP, следующий
        // тап в ту же точку приходит позже и проходит. Переопределяется в «Для разработчиков» (DupDownFilter).
        val dupMode = bridge.dupDownFilter()
        if (dupMode == DupDownFilter.OFF) {
            singleDownHeld = false
        } else if (n == 1 && t.masked == 0) {
            val now = SystemClock.elapsedRealtime()
            val same = singleDownHeld && t.x == singleDownX && t.y == singleDownY
            if (DupDownFilter.drop(dupMode, same, now - singleDownMs)) {
                if (dupDownCount++ == 0) AppLog.i("TOUCH повторный DOWN без UP через ${now - singleDownMs} мс (x=${t.x} y=${t.y}) — отбрасываю, дальше молча")
                return
            }
            singleDownHeld = true
            singleDownX = t.x
            singleDownY = t.y
            singleDownMs = now
        } else if (n > 1 || t.masked == 1 || t.masked == 3) {
            singleDownHeld = false
        }
        // Gesture opcodes also normalize to action 3; only raw TOUCH_ACTION means CANCEL.
        if (t.masked == 0) touchToFrame.onTouchDown(SystemClock.elapsedRealtime())
        val desktopCancel = bridge.desktopInputEnabled && m.type == Msg.TOUCH_ACTION && t.masked == 3
        if (t.masked in TOUCH_TO_AA || desktopCancel) bridge.onCarlifeTouch(t.action, t.x, t.y, t.px, t.py)
        CarLifeState.touch = "$touchMode; событий=$touchCount; пальцев макс=$maxFingers; последний act=${t.action} x=${t.x} y=${t.y}" +
            (if (n > 1) " px=${t.px} py=${t.py}" else "")
    }

    private fun setTouchMode(mode: String) {
        if (touchMode != mode) {
            touchMode = mode
            AppLog.i("== РЕЖИМ ТАЧА: $mode")
        }
    }

    private companion object {
        /** action&255 тача, которые мост переводит в AA: DOWN, UP, MOVE, POINTER_DOWN, POINTER_UP. */
        val TOUCH_TO_AA = setOf(0, 1, 2, 5, 6)
    }
}
