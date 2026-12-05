package com.autobridge.app.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThermalMonitorTest {
    private class Fake(var s: Int = 0, var h: Float = Float.NaN) : ThermalSource {
        var headroomCalls = 0
        override fun status() = s
        override fun headroom(): Float { headroomCalls++; return h }
    }

    @Test fun headroomIsPolledAtMostEveryTenSeconds() {
        val f = Fake(h = 0.5f)
        val m = ThermalMonitor(f)
        m.poll(0)
        m.poll(1_000)
        m.poll(9_999)
        assertEquals(1, f.headroomCalls)
        m.poll(10_000)
        assertEquals(2, f.headroomCalls)
        assertEquals("%.2f".format(0.5f), m.headroomText())
    }

    @Test fun statusChangeIsReportedOnce() {
        val f = Fake()
        val m = ThermalMonitor(f)
        assertNull(m.poll(0).oldStatus)
        f.s = ThermalThrottle.STATUS_SEVERE
        assertEquals(0, m.poll(1_000).oldStatus)
        assertEquals(ThermalThrottle.STATUS_SEVERE, m.status)
        assertNull(m.poll(2_000).oldStatus)
        assertEquals("SEVERE", ThermalMonitor.name(m.status))
        assertEquals("н/д", m.headroomText())
    }

    @Test fun levelComesFromTheThrottle() {
        val m = ThermalMonitor(Fake(s = ThermalThrottle.STATUS_SEVERE))
        assertEquals(ThermalLevel.HOT, m.poll(0).level)
        assertNull(m.poll(1_000).level)
    }
}
