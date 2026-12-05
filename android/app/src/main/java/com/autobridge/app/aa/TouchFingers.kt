package com.autobridge.app.aa

/**
 * CarLife touch fingers -> AA touches (up to two fingers): HU MotionEvent indices, finger ids for AA, conversion of coordinates
 * from the HU frame to the AA frame via [VideoGeometry.mapTouch], suppression of the Honda Vezel duplicate DOWN. Moved out of [AaBridgeCore]
 * without changing logic or log strings (ADR 0109); everything external comes as lambdas.
 */
internal class TouchFingers(
    private val log: (String, Boolean) -> Unit,
    private val clockMs: () -> Long,
    private val peer: () -> AaPeer?,
    private val geometry: () -> VideoGeometry,
    private val desktopInput: () -> Boolean,
    private val hondaVezel: () -> Boolean,
    /** DOWN / POINTER_DOWN: time of the last user action on the HU. */
    private val onUserInput: (Long) -> Unit,
) {
    /** A CarLife touch finger: id for AA and the last HU frame coordinates. */
    private class Finger(val id: Int, var x: Int, var y: Int) {
        fun set(nx: Int, ny: Int) {
            x = nx
            y = ny
        }
    }

    private val lock = Any()
    private var lastDownMs = NEVER          // under lock: time of the last DOWN, for the Vezel duplicate
    private var dupDowns = 0

    /** Active fingers in HU MotionEvent index order: x,y of TOUCH_ACTION - index 0, pointerx/pointery - index 1. */
    private val fingers = ArrayList<Finger>(2)

    /** A new AA (or none): the previous fingers are forgotten; [update] changes the peer under the same lock. */
    fun reset(update: () -> Unit) = synchronized(lock) {
        update()
        fingers.clear()
    }

    /** CarLife closed: on the desktop an unfinished gesture is cancelled with CANCEL, fingers forgotten. */
    fun cancelOnClose() = synchronized(lock) {
        if (desktopInput() && fingers.isNotEmpty()) peer()?.let { sendFingers(it, 3, 0, "CANCEL") }
        fingers.clear()
    }

    fun dispatch(action: Int, x: Int, y: Int, px: Int, py: Int) = synchronized(lock) {
        val act = action and 0xFF
        val idx = action ushr 8
        if (act == AapMessages.TOUCH_DOWN || act == AapMessages.TOUCH_POINTER_DOWN) onUserInput(clockMs())
        val name = if (desktopInput() && act == 3) "CANCEL" else TOUCH_NAMES[act]
        if (name == null) {
            log("BRIDGE тач action=$action x=$x y=$y не передаю (нет аналога в AA)", false)
            return@synchronized
        }
        val p = peer()
        if (p == null) {
            log("BRIDGE тач $name $x,$y проигнорирован: AA не подключён", false)
            fingers.clear()
            return@synchronized
        }
        val second = px != 0 || py != 0
        when (act) {
            3 -> {
                if (fingers.isNotEmpty()) sendFingers(p, act, 0, name)
                fingers.clear()
            }
            AapMessages.TOUCH_DOWN -> {
                // Vezel sends every DOWN twice 1-25 ms apart; on the Desktop the duplicate becomes CANCEL+DOWN = a double tap
                val now = clockMs()
                if (hondaVezel() && desktopInput() && AaBridgeCore.isDuplicateDown(fingers.singleOrNull()?.let { it.x to it.y },
                        now - lastDownMs, x, y)) {
                    dupDowns++
                    log("BRIDGE тач DOWN $x,$y: дубль через ${now - lastDownMs} мс, подавлен (всего $dupDowns)", false)
                    return@synchronized
                }
                lastDownMs = now
                fingers.clear()
                fingers.add(Finger(0, x, y))
                sendFingers(p, act, 0, name)
            }
            AapMessages.TOUCH_MOVE -> {
                if (fingers.isEmpty()) fingers.add(Finger(0, x, y))   // DOWN lost: as before, one finger id 0
                fingers[0].set(x, y)
                if (fingers.size > 1 && second) fingers[1].set(px, py)
                sendFingers(p, act, 0, name)
            }
            AapMessages.TOUCH_POINTER_DOWN -> {
                if (fingers.size >= 2 || idx > 1) {
                    log("BRIDGE тач $name action=$action: больше двух пальцев не передаю", false)
                    return@synchronized
                }
                if (fingers.isEmpty()) fingers.add(Finger(0, x, y))
                val pos = idx.coerceAtMost(fingers.size)
                val fresh = Finger(if (fingers[0].id == 0) 1 else 0, x, y)
                fingers.add(pos, fresh)
                fingers[0].set(x, y)
                if (second) fingers[1].set(px, py) else if (fingers[1] === fresh) fresh.set(x, y)
                sendFingers(p, act, pos, name)
            }
            AapMessages.TOUCH_POINTER_UP -> {
                if (fingers.size < 2 || idx > 1) {
                    log("BRIDGE тач $name action=$action: пальцев ${fingers.size}, не передаю", false)
                    return@synchronized
                }
                fingers[0].set(x, y)
                if (second) fingers[1].set(px, py)
                sendFingers(p, act, idx, name)
                fingers.removeAt(idx)
            }
            else -> {                                              // UP of the last finger
                if (fingers.size > 1) {                            // POINTER_UP lost: first lift the second finger
                    sendFingers(p, AapMessages.TOUCH_POINTER_UP, 1, "POINTER_UP")
                    fingers.removeAt(1)
                }
                if (fingers.isEmpty()) fingers.add(Finger(0, x, y))
                fingers[0].set(x, y)
                sendFingers(p, act, 0, name)
                fingers.clear()
            }
        }
    }

    /** All active fingers -> AA as one event; the log as before multitouch for a single finger. */
    private fun sendFingers(p: AaPeer, act: Int, index: Int, name: String) {
        val mode = geometry()
        val points = fingers.map { f ->
            val (ax, ay) = mode.mapTouch(f.x, f.y)
            TouchPoint(f.id, ax, ay)
        }
        val ui = act != AapMessages.TOUCH_MOVE
        if (points.size == 1) {
            val f = fingers[0]
            val a = points[0]
            if (a.x == f.x && a.y == f.y) log("BRIDGE тач $name ${f.x},${f.y} -> AA", ui)
            else log("BRIDGE тач $name ГУ ${f.x},${f.y} -> AA ${a.x},${a.y} (${mode.label})", ui)
        } else {
            val gu = fingers.joinToString(" ") { "#${it.id} ${it.x},${it.y}" }
            val aa = points.joinToString(" ") { "#${it.id} ${it.x},${it.y}" }
            log("BRIDGE тач $name[$index] пальцев ${points.size}: ГУ $gu -> AA $aa (${mode.label})", ui)
        }
        p.sendTouch(act, index, points)
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE / 4

        /** TOUCH_ACTION action&255 values that go to AA (AA has the same PointerAction codes). */
        val TOUCH_NAMES = mapOf(
            AapMessages.TOUCH_DOWN to "DOWN", AapMessages.TOUCH_UP to "UP", AapMessages.TOUCH_MOVE to "MOVE",
            AapMessages.TOUCH_POINTER_DOWN to "POINTER_DOWN", AapMessages.TOUCH_POINTER_UP to "POINTER_UP",
        )
    }
}
