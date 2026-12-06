package com.autobridge.app.dex

/**
 * Which tasks AutoBridge may close or move (ADR 0127). The phone screen (display 0) belongs to the user: a task there is
 * touched only if AutoBridge's own action created it, i.e. it is [claim]ed or absent from the snapshot taken just before
 * that action. Tasks on AutoBridge's own displays (desktop, app windows, assistant panel) are AutoBridge's. A task on
 * any other display or on an unknown one is never touched: a package name alone never proves ownership.
 */
internal object TaskOwnership {
    const val PHONE = 0
    private const val MAX_CLAIMED = 64
    private val claimed = LinkedHashSet<Int>()

    /** [taskId] appeared because of AutoBridge's action (assistant launch, route, music link): it may be closed later. */
    @Synchronized fun claim(taskId: Int) {
        if (claimed.add(taskId) && claimed.size > MAX_CLAIMED) claimed.remove(claimed.first())
    }

    @Synchronized fun isClaimed(taskId: Int): Boolean = taskId in claimed

    @Synchronized fun reset() = claimed.clear()

    /**
     * [display]: where the task is now; [own]: AutoBridge's displays; [before]: task ids that existed before the action
     * (null: no snapshot, so only claimed tasks count as new).
     */
    fun mayTouch(taskId: Int, display: Int?, own: Set<Int>, before: Set<Int>? = null): Boolean = when {
        display == null -> false
        display != PHONE -> display in own
        isClaimed(taskId) -> true
        else -> before != null && taskId !in before
    }
}
