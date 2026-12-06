package com.autobridge.app.dex

/** Choosing the tasks that [PhoneAssistant] returns to the window's child display (Alice, app slot: ADR 0026, 0084). */
internal object TaskPullback {
    const val MAX_MOVES = 3

    class Cand(val taskId: Int, val topPkg: String?, val display: Int?, val cls: String? = null)

    /**
     * Tasks of [pkg] (top activity) not on [target]; [from] != null - only from that display (app slot: from the desktop display,
     * the phone and other windows are untouched), null - from anywhere (Alice). No more than [MAX_MOVES] moves per task
     * ([moved]: taskId -> how many so far). [may]: ownership check ([TaskOwnership.mayTouch]), the user's phone tasks stay.
     */
    fun select(tasks: List<Cand>, pkg: String, target: Int, from: Int?, moved: Map<Int, Int>,
        may: (Cand) -> Boolean = { true }): List<Cand> = tasks.filter { t ->
        val d = t.display
        t.topPkg == pkg && (moved[t.taskId] ?: 0) < MAX_MOVES && d != null && d != target && (from == null || d == from) && may(t)
    }
}
