package com.autobridge.app.aa

/**
 * Touch burst smoothing (h425, VW CNS2 Delphi 20082114). The HU buffers MOVE for ~196 ms and delivers them in bursts of 9-14 events
 * within 5-20 ms: the points are intact, the timing is off, in AA scrolling jerks at ~5 Hz. The first MOVE of a burst goes out right away,
 * the rest are spread evenly over the interval between bursts: the k-th at start + k * interval / burst size. The size
 * is taken from the current burst and recalculated on each of its events: by the first send the whole burst is usually queued already, and guessing
 * from the previous one does not work - bursts are shorter at the edges of a gesture. The interval is the average over bursts without finger pauses. The price is a constant
 * lag of one burst in following the finger. DOWN / UP / second finger: first flush the queue, then the event as is.
 */
class TouchBurstPacer(
    private val clockMs: () -> Long,
    private val schedule: (Long, Runnable) -> MicTimerHandle,
    private val sink: (action: Int, x: Int, y: Int, px: Int, py: Int) -> Unit,
) {
    private class Ev(val action: Int, val x: Int, val y: Int, val px: Int, val py: Int)

    private val lock = Any()
    private val queue = ArrayDeque<Ev>()
    private var tick: MicTimerHandle? = null
    private var gen = 0
    private var lastArrival = NEVER
    private var burstStart = NEVER
    private var burstSize = 0
    private var sent = 0                       // how many events of the current burst have been sent
    private var interval = DEFAULT_INTERVAL_MS

    /** How many bursts were smoothed (for the log). */
    var bursts = 0
        private set

    fun onTouch(action: Int, x: Int, y: Int, px: Int, py: Int) = synchronized(lock) {
        val act = action and 0xFF
        val single = px == 0 && py == 0 && action ushr 8 == 0
        if (act != AapMessages.TOUCH_MOVE || !single) {
            flushLocked()
            resetBurstLocked()
            sink(action, x, y, px, py)
            return@synchronized
        }
        val now = clockMs()
        val newBurst = now - lastArrival > BURST_GAP_MS
        lastArrival = now
        if (newBurst) {
            if (burstStart != NEVER) {
                if (burstSize > 1) bursts++
                val gap = now - burstStart
                // the finger was still (the HU did not send a burst or two): not included in the average
                if (gap <= interval * 3 / 2) interval = ((interval + gap + 1) / 2).coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
            }
            // the tail of the previous burst was not spread in time: flush it so latency does not accumulate
            flushLocked()
            burstStart = now
            burstSize = 1
            sent = 1
            sink(action, x, y, px, py)
            return@synchronized
        }
        burstSize++
        queue.addLast(Ev(action, x, y, px, py))
        armLocked()
    }

    /** Session closed: the queue and the timer are dropped. */
    fun reset() = synchronized(lock) {
        queue.clear()
        cancelTickLocked()
        resetBurstLocked()
        interval = DEFAULT_INTERVAL_MS
    }

    /** Timer for the next queued event by the current burst size; a new burst event moves it earlier. */
    private fun armLocked() {
        cancelTickLocked()
        if (queue.isEmpty()) return
        val at = burstStart + sent * interval / burstSize
        val g = ++gen
        tick = schedule((at - clockMs()).coerceAtLeast(0), Runnable {
            synchronized(lock) {
                if (g != gen) return@synchronized
                tick = null
                val e = queue.removeFirstOrNull() ?: return@synchronized
                sink(e.action, e.x, e.y, e.px, e.py)
                sent++
                armLocked()
            }
        })
    }

    private fun flushLocked() {
        cancelTickLocked()
        while (queue.isNotEmpty()) {
            val e = queue.removeFirst()
            sink(e.action, e.x, e.y, e.px, e.py)
        }
    }

    private fun cancelTickLocked() {
        gen++
        tick?.cancel()
        tick = null
    }

    private fun resetBurstLocked() {
        lastArrival = NEVER
        burstStart = NEVER
        burstSize = 0
        sent = 0
    }

    companion object {
        // log h425 22.10 (66 bursts): gaps within a burst 0-4 ms, between bursts from 176 ms, interval median 196 ms, p10-p90 191-199
        const val BURST_GAP_MS = 7L
        const val DEFAULT_INTERVAL_MS = 196L
        const val MIN_INTERVAL_MS = 30L
        const val MAX_INTERVAL_MS = 300L
        private const val NEVER = Long.MIN_VALUE / 4
    }
}
