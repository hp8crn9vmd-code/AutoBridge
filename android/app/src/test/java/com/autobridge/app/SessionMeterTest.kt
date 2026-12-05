package com.autobridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionMeterTest {
    @Test fun touchToFramePairsTheFirstDownWithTheNextFrame() {
        val m = TouchToFrame()
        assertNull(m.stats())
        m.onFrame(5)                 // кадр без касания - не замер
        m.onTouchDown(100)
        m.onTouchDown(120)           // второе касание до кадра не сдвигает начало
        m.onFrame(160)
        m.onFrame(170)               // следующий кадр без нового касания - не замер
        m.onTouchDown(1_000)
        m.onFrame(4_000)             // дольше MAX_MS: экран не изменился, не считаем
        for (d in listOf(40L, 50L, 30L)) { m.onTouchDown(10_000); m.onFrame(10_000 + d) }
        val s = m.stats()!!
        assertEquals(4, s.count)
        assertEquals(50L, s.medianMs)
        assertEquals(60L, s.maxMs)
    }

    @Test fun cpuMeterGivesShareOfOneCoreBetweenSamples() {
        val c = CpuMeter()
        assertNull(c.sample(1_000, 500))
        assertEquals(25, c.sample(5_000, 1_500))
        assertEquals(150, c.sample(7_000, 4_500))
        assertNull(c.sample(7_000, 4_600))
    }
}
