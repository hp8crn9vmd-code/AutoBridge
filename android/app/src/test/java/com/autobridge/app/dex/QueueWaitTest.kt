package com.autobridge.app.dex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueWaitTest {
    @Test fun waitsBehindASlowCall() = assertTrue(QueueWait.keepWaiting(runningSince = 1_000, now = 6_700, hungMs = 15_000))
    @Test fun givesUpBehindAHungCall() = assertFalse(QueueWait.keepWaiting(runningSince = 1_000, now = 16_000, hungMs = 15_000))
    @Test fun givesUpWhenNothingTrackedRuns() = assertFalse(QueueWait.keepWaiting(runningSince = 0, now = 5_000, hungMs = 15_000))
}
