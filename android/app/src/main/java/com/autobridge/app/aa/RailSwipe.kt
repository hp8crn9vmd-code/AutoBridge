package com.autobridge.app.aa

import kotlin.math.abs

/**
 * The desktop's left rail is hidden and restored with one finger: a horizontal swipe in a corridor from [X_MIN] to
 * [X_MAX] of the HU frame width, [Y_MIN]..[Y_MAX] of the height (ADR 0062). Rail visible - wait for a gesture left, hidden - right.
 * The touch is not delayed: until the gesture is recognized, events pass as is. Fired on MOVE (UP from the HU arrives with
 * a 200-500 ms delay) - the already forwarded touch is cancelled ([onCancel]), [onToggle] gets hide, and until release
 * events are eaten. A second finger, vertical drift and backtracking - rejection: the gesture is ignored until UP. No timers,
 * synchronous; does not fire in portrait (h > w).
 */
class RailSwipe(
    private val onCancel: () -> Unit,
    private val onToggle: (hide: Boolean) -> Unit,
) {
    private enum class State { IDLE, TRACK, SKIP, EAT }

    private val lock = Any()
    private var state = State.IDLE
    private var startX = 0
    private var startY = 0

    /** true - the event was eaten by the gesture and goes no further. w, h - the HU frame; railHidden - the rail is currently hidden. */
    fun onTouch(action: Int, x: Int, y: Int, px: Int, py: Int, w: Int, h: Int, enabled: Boolean, railHidden: Boolean): Boolean =
        synchronized(lock) {
            val act = action and 0xFF
            if (act == AapMessages.TOUCH_DOWN) state = State.IDLE      // UP may have been lost: a new touch starts from scratch
            when (state) {
                State.IDLE -> {
                    if (act != AapMessages.TOUCH_DOWN) return false
                    val inCorridor = enabled && w > h && h > 0 &&
                        x >= w * (if (railHidden) SHOW_X_MIN else X_MIN) && x <= w * X_MAX && y >= h * Y_MIN && y <= h * Y_MAX
                    if (inCorridor && !(px != 0 || py != 0)) {
                        startX = x
                        startY = y
                        state = State.TRACK
                    } else state = State.SKIP
                    false
                }
                State.SKIP -> {
                    if (act == AapMessages.TOUCH_UP || act == CANCEL) state = State.IDLE
                    false
                }
                State.TRACK -> {
                    when (act) {
                        AapMessages.TOUCH_UP, CANCEL -> state = State.IDLE
                        AapMessages.TOUCH_POINTER_DOWN, AapMessages.TOUCH_POINTER_UP -> state = State.SKIP
                        AapMessages.TOUCH_MOVE -> {
                            if (px != 0 || py != 0) { state = State.SKIP; return false }
                            val sign = if (railHidden) 1 else -1
                            val dx = (x - startX) * sign           // along the needed direction
                            val dy = abs(y - startY)
                            val adx = abs(x - startX)
                            when {
                                dy > h * DY_MAX && dy > adx * SLOPE -> state = State.SKIP
                                dx < -w * BACK_MAX -> state = State.SKIP
                                dx >= w * DX_MIN && dy <= adx * SLOPE -> {
                                    state = State.EAT
                                    onCancel()
                                    onToggle(!railHidden)
                                    return true
                                }
                            }
                        }
                    }
                    false
                }
                State.EAT -> {
                    if (act == AapMessages.TOUCH_UP || act == CANCEL) state = State.IDLE
                    true
                }
            }
        }

    /** Session closed: reset the gesture. */
    fun reset() = synchronized(lock) { state = State.IDLE }

    companion object {
        /** Start corridor, fractions of the frame: in navigators the left part at mid-height is not dragged like this. */
        const val X_MIN = 0.10f
        /** Rail hidden: it is usually brought back from the very edge (bench 23.11: starts at x 0-10 px). */
        const val SHOW_X_MIN = 0f
        const val X_MAX = 0.35f
        const val Y_MIN = 0.30f
        const val Y_MAX = 0.70f
        /** Horizontal travel before firing, fraction of the width. */
        const val DX_MIN = 0.12f
        /** Backtracking against the gesture direction, fraction of the width, after which the gesture is not ours. */
        const val BACK_MAX = 0.05f
        /** Vertical drift, fraction of the height, after which (and when |dy| > SLOPE·|dx|) the gesture is not ours. */
        const val DY_MAX = 0.05f
        const val SLOPE = 0.5f
        private const val CANCEL = 3
    }
}
