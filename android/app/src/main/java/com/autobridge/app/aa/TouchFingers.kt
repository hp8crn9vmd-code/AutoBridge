package com.autobridge.app.aa

/**
 * Пальцы CarLife-тача -> касания AA (до двух пальцев): индексы MotionEvent ГУ, id пальцев для AA, пересчёт координат
 * кадра ГУ в кадр AA через [VideoGeometry.mapTouch], подавление дубля DOWN у Honda Vezel. Вынесено из [AaBridgeCore]
 * без изменения логики и строк лога (ADR 0109); всё внешнее приходит лямбдами.
 */
internal class TouchFingers(
    private val log: (String, Boolean) -> Unit,
    private val clockMs: () -> Long,
    private val peer: () -> AaPeer?,
    private val geometry: () -> VideoGeometry,
    private val desktopInput: () -> Boolean,
    private val hondaVezel: () -> Boolean,
    /** DOWN / POINTER_DOWN: время последнего действия пользователя на ГУ. */
    private val onUserInput: (Long) -> Unit,
) {
    /** Палец CarLife-тача: id для AA и последние координаты кадра ГУ. */
    private class Finger(val id: Int, var x: Int, var y: Int) {
        fun set(nx: Int, ny: Int) {
            x = nx
            y = ny
        }
    }

    private val lock = Any()
    private var lastDownMs = NEVER          // под lock: время последнего DOWN, для дубля Vezel
    private var dupDowns = 0

    /** Активные пальцы в порядке индекса MotionEvent ГУ: x,y TOUCH_ACTION - индекс 0, pointerx/pointery - индекс 1. */
    private val fingers = ArrayList<Finger>(2)

    /** Новый AA (или его нет): пальцы прежнего забыты; [update] меняет peer под той же блокировкой. */
    fun reset(update: () -> Unit) = synchronized(lock) {
        update()
        fingers.clear()
    }

    /** CarLife закрыт: в рабочем столе незавершённый жест снимается CANCEL, пальцы забыты. */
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
                // Vezel шлёт каждый DOWN дважды через 1-25 мс; в Desktop дубль становится CANCEL+DOWN = двойной тап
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
                if (fingers.isEmpty()) fingers.add(Finger(0, x, y))   // DOWN потерян: как раньше, один палец id 0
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
            else -> {                                              // UP последнего пальца
                if (fingers.size > 1) {                            // POINTER_UP потерян: сначала снимаем второй палец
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

    /** Все активные пальцы -> AA одним событием; лог как до мультитача для одного пальца. */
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

        /** action&255 TOUCH_ACTION, которые уходят в AA (у AA те же коды PointerAction). */
        val TOUCH_NAMES = mapOf(
            AapMessages.TOUCH_DOWN to "DOWN", AapMessages.TOUCH_UP to "UP", AapMessages.TOUCH_MOVE to "MOVE",
            AapMessages.TOUCH_POINTER_DOWN to "POINTER_DOWN", AapMessages.TOUCH_POINTER_UP to "POINTER_UP",
        )
    }
}
