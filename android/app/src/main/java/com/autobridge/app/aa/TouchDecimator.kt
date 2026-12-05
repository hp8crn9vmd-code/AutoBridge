package com.autobridge.app.aa

/**
 * Decimation of single-finger MOVE (the [TouchDecimation] setting). HUs like VW CNS2 Delphi send up to ~70 events per second,
 * video runs up to 30 fps, AA does not show the extra points. Of consecutive single MOVEs every every-th goes out, counting
 * from the first after the last other event. A skipped MOVE is held as pending: any other event (DOWN, UP,
 * second finger, MOVE with second finger coordinates) first flushes it, because the last point before the finger
 * is lifted must not be lost. Synchronous, no timers.
 */
class TouchDecimator(
    private val sink: (action: Int, x: Int, y: Int, px: Int, py: Int) -> Unit,
) {
    private class Ev(val action: Int, val x: Int, val y: Int, val px: Int, val py: Int)

    private val lock = Any()
    private var count = 0                      // single MOVEs since the last other event
    private var pending: Ev? = null            // the last skipped MOVE

    fun onTouch(action: Int, x: Int, y: Int, px: Int, py: Int, every: Int) = synchronized(lock) {
        val single = (action and 0xFF) == AapMessages.TOUCH_MOVE && px == 0 && py == 0 && action ushr 8 == 0
        if (every <= 1 || !single) {
            flushLocked()
            count = 0
            sink(action, x, y, px, py)
            return@synchronized
        }
        if (count++ % every == 0) {
            pending = null
            sink(action, x, y, px, py)
        } else {
            pending = Ev(action, x, y, px, py)
        }
    }

    /** Session closed: the counter and the pending MOVE are reset. */
    fun reset() = synchronized(lock) {
        count = 0
        pending = null
    }

    private fun flushLocked() {
        val e = pending ?: return
        pending = null
        sink(e.action, e.x, e.y, e.px, e.py)
    }
}
