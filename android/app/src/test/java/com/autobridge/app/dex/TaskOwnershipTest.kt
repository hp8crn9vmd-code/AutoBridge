package com.autobridge.app.dex

import com.autobridge.app.dex.TaskPullback.Cand
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskOwnershipTest {
    private val own = setOf(29, 31)

    @After fun clear() = TaskOwnership.reset()

    @Test fun phoneTaskOfTheUserIsNeverTouched() {
        assertFalse(TaskOwnership.mayTouch(5, TaskOwnership.PHONE, own))
        assertFalse(TaskOwnership.mayTouch(5, TaskOwnership.PHONE, own, before = setOf(5, 6)))
    }

    @Test fun phoneTaskCreatedByTheActionMayBeTouched() {
        assertTrue(TaskOwnership.mayTouch(7, TaskOwnership.PHONE, own, before = setOf(5, 6)))
    }

    @Test fun claimedPhoneTaskMayBeTouchedLater() {
        TaskOwnership.claim(9)
        assertTrue(TaskOwnership.mayTouch(9, TaskOwnership.PHONE, emptySet()))
        assertTrue(TaskOwnership.mayTouch(9, TaskOwnership.PHONE, own, before = setOf(9)))
    }

    @Test fun ownDisplaysOnlyNotOtherOrUnknown() {
        assertTrue(TaskOwnership.mayTouch(1, 29, own))
        assertFalse(TaskOwnership.mayTouch(1, 40, own))   // a cover screen or another app's display
        assertFalse(TaskOwnership.mayTouch(1, null, own))
    }

    @Test fun claimsAreBounded() {
        for (id in 1..100) TaskOwnership.claim(id)
        assertFalse(TaskOwnership.isClaimed(1))
        assertTrue(TaskOwnership.isClaimed(100))
    }

    @Test fun aliceDoesNotPullTheUsersYandexFromThePhone() {
        val pkg = "com.yandex.searchapp"
        val before = setOf(1)
        val tasks = listOf(Cand(1, pkg, 0), Cand(2, pkg, 0), Cand(3, pkg, 29))
        val may = { c: Cand -> TaskOwnership.mayTouch(c.taskId, c.display, setOf(31, 29), before) }
        assertEquals(listOf(2, 3), TaskPullback.select(tasks, pkg, 31, null, emptyMap(), may).map { it.taskId })
    }
}
