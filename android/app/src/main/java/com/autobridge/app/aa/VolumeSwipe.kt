package com.autobridge.app.aa

/**
 * Two-finger volume at the right edge (desktop, Vezel without a knob). Two fingers landed in the right strip
 * ([ZONE] of the HU frame width) - the gesture is ours: the already forwarded touch is cancelled ([onCancel]), after that until all
 * fingers are lifted events do not go to the desktop. Every [STEP] of frame height moved up - a step louder, down - quieter ([onStep]).
 * The position is the average of the two fingers, after POINTER_UP steps are not counted. Synchronous, no timers.
 */
class VolumeSwipe(
    private val onCancel: () -> Unit,
    private val onStep: (Int) -> Unit,
) {
    private enum class State { IDLE, ACTIVE, DRAIN }

    private val lock = Any()
    private var state = State.IDLE
    private var anchorY = 0
    private var stepPx = 1

    /** true - the event was eaten by the gesture and goes no further. w, h - the HU frame. */
    fun onTouch(action: Int, x: Int, y: Int, px: Int, py: Int, w: Int, h: Int, enabled: Boolean): Boolean = synchronized(lock) {
        val act = action and 0xFF
        val second = px != 0 || py != 0
        when (state) {
            State.IDLE -> {
                if (!enabled || act != AapMessages.TOUCH_POINTER_DOWN || w <= 0 || h <= 0) return false
                val edge = w - w * ZONE
                if (x < edge || (second && px < edge)) return false
                state = State.ACTIVE
                stepPx = (h * STEP).toInt().coerceAtLeast(1)
                anchorY = if (second) (y + py) / 2 else y
                onCancel()
                true
            }
            State.ACTIVE, State.DRAIN -> {
                when (act) {
                    AapMessages.TOUCH_DOWN -> {                 // UP lost: a new touch is no longer a gesture
                        state = State.IDLE
                        return false
                    }
                    AapMessages.TOUCH_UP, 3 -> state = State.IDLE
                    AapMessages.TOUCH_POINTER_UP -> state = State.DRAIN
                    AapMessages.TOUCH_MOVE -> if (state == State.ACTIVE && second) {
                        val cur = (y + py) / 2
                        var steps = 0
                        while (anchorY - cur >= stepPx) { anchorY -= stepPx; steps++ }
                        while (cur - anchorY >= stepPx) { anchorY += stepPx; steps-- }
                        if (steps != 0) onStep(steps)
                    }
                }
                true
            }
        }
    }

    /** Session closed: reset the gesture. */
    fun reset() = synchronized(lock) { state = State.IDLE }

    companion object {
        /** The right strip of the frame where both fingers must land. */
        const val ZONE = 0.3f
        /** Travel for one volume step, fraction of the frame height. */
        const val STEP = 1f / 12
    }
}
