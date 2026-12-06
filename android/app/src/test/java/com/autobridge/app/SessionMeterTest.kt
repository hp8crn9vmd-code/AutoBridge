package com.autobridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionMeterTest {
    @Test fun touchToFramePairsTheFirstDownWithTheNextFrame() {
        val m = TouchToFrame()
        assertNull(m.stats())
        m.onFrame(5)                 // a frame without a touch - not a measurement
        m.onTouchDown(100)
        m.onTouchDown(120)           // a second touch before the frame does not move the start
        m.onFrame(160)
        m.onFrame(170)               // the next frame without a new touch - not a measurement
        m.onTouchDown(1_000)
        m.onFrame(4_000)             // longer than MAX_MS: the screen did not change, not counted
        for (d in listOf(40L, 50L, 30L)) { m.onTouchDown(10_000); m.onFrame(10_000 + d) }
        val s = m.stats()!!
        assertEquals(4, s.count)
        assertEquals(50L, s.medianMs)
        assertEquals(60L, s.maxMs)
    }

    @Test fun touchToFrameCountsSlowResponsesForTheWholeSession() {
        val m = TouchToFrame(window = 2)
        for (d in listOf(40L, 1_200L, 30L, 1_500L, 20L)) { m.onTouchDown(0); m.onFrame(d) }
        val s = m.stats()!!
        assertEquals(2, s.count) // the window
        assertEquals(5, s.total) // the session
        assertEquals(2, s.slow)
    }

    @Test fun cpuMeterGivesShareOfOneCoreBetweenSamples() {
        val c = CpuMeter()
        assertNull(c.sample(1_000, 500))
        assertEquals(25, c.sample(5_000, 1_500))
        assertEquals(150, c.sample(7_000, 4_500))
        assertNull(c.sample(7_000, 4_600))
    }
}
