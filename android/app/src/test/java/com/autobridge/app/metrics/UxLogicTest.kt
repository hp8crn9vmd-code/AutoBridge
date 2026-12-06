package com.autobridge.app.metrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UxLogicTest {
    @Test fun framesCountJankAndFreezes() {
        val f = UxLogic.Frames()
        for (ms in listOf(8L, 16L, 60L, 900L, 12L)) f.add(ms)
        assertEquals(UxLogic.Frames.Sample(5, 2, 1, 900), f.take())
        assertEquals(UxLogic.Frames.Sample(0, 0, 0, 0), f.take())
    }

    @Test fun exitNamesOnlyForOurFaults() {
        assertEquals("crash", UxLogic.exitName(4))
        assertEquals("anr", UxLogic.exitName(6))
        assertEquals("low-memory", UxLogic.exitName(3))
        assertNull(UxLogic.exitName(1)) // exit-self
        assertNull(UxLogic.exitName(10)) // user requested
    }

    @Test fun currentInMilliampsPositiveWhenDischarging() {
        assertEquals(450.0, UxLogic.currentMa(-450_000, charging = false)!!, 0.0) // µA, negative sign
        assertEquals(450.0, UxLogic.currentMa(450, charging = false)!!, 0.0)       // mA
        assertEquals(-1200.0, UxLogic.currentMa(1_200_000, charging = true)!!, 0.0)
        assertNull(UxLogic.currentMa(0, false))
        assertNull(UxLogic.currentMa(Int.MIN_VALUE, false))
    }

    @Test fun uxScoreLosesPointsForProblems() {
        val good = SessionSummary(0, "usb", "v", "p", 35)
        assertEquals(100, good.uxScore())
        val bad = SessionSummary(0, "usb", "v", "p", 35).apply {
            uiFrames(1000, 30, 2, 1200)
            touches(slow = 5, samples = 50)
            appGone("a")
            exit("crash")
        }
        assertEquals(100 - 10 - 10 - 4 - 10, bad.uxScore())
        val j = bad.json()
        assertTrue(j, j.contains("\"uiFreezes\": 2") && j.contains("\"exits\": {\"crash\": 1}") && j.contains("\"score\": 66"))
        assertTrue(bad.line().contains("ux=66"))
    }
}
