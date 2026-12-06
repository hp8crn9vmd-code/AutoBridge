package com.autobridge.app.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CongestionFpsTest {
    private fun fps(ceiling: Int = 30) = CongestionFps(CongestionFps.MAX_FPS).also { it.update(0, 0, false, false, ceiling) }

    @Test fun followsTheCeilingDownSilently() {
        val c = CongestionFps(CongestionFps.MAX_FPS)
        assertNull(c.update(0, 0, false, false, 30))
        assertEquals(30, c.current)
        assertEquals(0, c.downs)
    }

    @Test fun aShortBacklogSpikeDoesNotLowerTheRate() {
        val c = fps()
        assertNull(c.update(100, 400, false, false, 30))
        assertNull(c.update(400, 400, false, false, 30))
        assertNull(c.update(500, 0, false, false, 30)) // cleared before 500 ms
        assertEquals(30, c.current)
    }

    @Test fun sustainedBacklogStepsDownOncePerSecond() {
        val c = fps()
        assertNull(c.update(100, 200, false, false, 30))
        assertEquals(24, c.update(600, 200, false, false, 30))
        assertNull(c.update(1_000, 200, false, false, 30))
        assertEquals(20, c.update(1_600, 200, false, false, 30))
        assertEquals(2, c.downs)
    }

    @Test fun aHangingWriteStepsDownAtOnce() {
        val c = fps()
        assertEquals(24, c.update(100, 0, true, false, 30))
    }

    @Test fun oneAudioRefusalIsNotEnoughTwoWithinTwoSecondsAre() {
        val c = fps()
        assertNull(c.update(100, 0, false, true, 30))
        assertEquals(24, c.update(1_500, 0, false, true, 30))
    }

    @Test fun neverBelowTheLowestStep() {
        val c = fps(10)
        assertNull(c.update(100, 0, true, false, 10))
        assertEquals(10, c.current)
    }

    @Test fun climbsBackAfterThreeClearSecondsUpToTheCeiling() {
        val c = fps()
        c.update(100, 0, true, false, 30) // 24 at t=100
        assertNull(c.update(1_000, 0, false, false, 30)) // clear since 1000
        assertNull(c.update(3_500, 0, false, false, 30))
        assertEquals(30, c.update(4_000, 0, false, false, 30))
        assertNull(c.update(20_000, 0, false, false, 30)) // at the ceiling
    }

    @Test fun aModerateBacklogHoldsTheRate() {
        val c = fps()
        c.update(100, 0, true, false, 30)
        assertNull(c.update(1_000, 100, false, false, 30))
        assertNull(c.update(9_000, 100, false, false, 30))
        assertEquals(24, c.current)
    }

    @Test fun noClimbWithinTenSecondsOfAudioRefusal() {
        val c = fps()
        c.update(100, 0, false, true, 30)
        c.update(200, 0, false, true, 30) // 24
        assertNull(c.update(5_000, 0, false, false, 30))
        assertEquals(30, c.update(10_300, 0, false, false, 30))
    }
}
