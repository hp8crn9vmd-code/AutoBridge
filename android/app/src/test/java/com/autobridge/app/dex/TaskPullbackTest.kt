package com.autobridge.app.dex

import com.autobridge.app.dex.TaskPullback.Cand
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskPullbackTest {
    private val pkg = "ru.yandex.weatherplugin"
    private fun ids(list: List<Cand>) = list.map { it.taskId }

    @Test fun appSlotTakesOnlyPackageTaskFromDesktopDisplay() {
        val tasks = listOf(
            Cand(1, pkg, 29),                 // the splash on the desktop: bring it back
            Cand(2, pkg, 0),                  // the same package on the phone: left alone
            Cand(3, pkg, 31),                 // already in the window
            Cand(4, "com.mybedy.antiradar", 29), // a foreign package on the desktop
            Cand(5, pkg, 40),                 // another window: left alone
            Cand(6, pkg, null),               // display unknown
        )
        assertEquals(listOf(1), ids(TaskPullback.select(tasks, pkg, 31, 29, emptyMap())))
    }

    @Test fun aliceSourceIsAnyDisplayExceptTarget() {
        val tasks = listOf(Cand(1, pkg, 0), Cand(2, pkg, 29), Cand(3, pkg, 31), Cand(4, "x", 0))
        assertEquals(listOf(1, 2), ids(TaskPullback.select(tasks, pkg, 31, null, emptyMap())))
    }

    @Test fun movesPerTaskAreLimited() {
        val tasks = listOf(Cand(1, pkg, 29), Cand(2, pkg, 29))
        val moved = mapOf(1 to TaskPullback.MAX_MOVES, 2 to TaskPullback.MAX_MOVES - 1)
        assertEquals(listOf(2), ids(TaskPullback.select(tasks, pkg, 31, 29, moved)))
    }
}
