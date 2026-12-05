package com.autobridge.app

import android.os.SystemClock
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.DupDownFilter

/**
 * Head-unit touches and hardware keys -> the bridge (stage 3 of the plan, ADR 0104): moved from CarLifeSession without changing
 * behaviour. Called from the transport read thread, as before.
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

    /** Do not log the message: MOVE (gesture or TOUCH_ACTION after the first 20 events). */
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
        // for the pinch checklist: the raw action, fingers, body length; MOVE only when the finger count changes, otherwise the log bloats
        if (t.masked != 2 || n != lastMoveFingers) {
            AppLog.i("TOUCH action=${t.action} пальцев=$n тело=${m.body.size} байт", false)
            lastMoveFingers = if (t.masked == 2) n else 0
        }
        // Honda (h725 Civic 20772104, h864 XR-V 20772122) sends every touch as DOWN, DOWN, UP with the same x,y.
        // The launcher treats a repeated DOWN without UP as a second press: "Settings" blinks, "Back" doubles.
        // Auto = any head unit, but only a repeat within DupDownFilter.AUTO_WINDOW_MS: on a head unit that loses UP, the next
        // tap at the same point comes later and passes. Overridden in "For developers" (DupDownFilter).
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
        /** The touch action&255 values the bridge passes to AA: DOWN, UP, MOVE, POINTER_DOWN, POINTER_UP. */
        val TOUCH_TO_AA = setOf(0, 1, 2, 5, 6)
    }
}
