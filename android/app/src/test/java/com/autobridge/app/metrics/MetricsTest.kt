package com.autobridge.app.metrics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MetricsTest {
    private val lines = ArrayList<String>()
    private var now = 1_000L

    @Before fun setUp() {
        Metrics.clock = { now }
        Metrics.sink = { lines.add(it) }
    }

    @After fun tearDown() { Metrics.sessionEnd("test") }

    @Test fun lineFormat() {
        assertEquals("M video check fps=18.6 kbps=545 encoder=c2.mtk t=250",
            Metrics.format("video", "check", 250, listOf("fps" to 18.6, "kbps" to 545, "encoder" to "c2.mtk")))
        assertEquals("M app gone pkg=- why=\"after back\" t=0", Metrics.format("app", "gone", 0, listOf("pkg" to null, "why" to "after back")))
    }

    @Test fun decimalsAlwaysUseADot() {
        val saved = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            assertEquals("18.6", Metrics.value(18.63))
        } finally {
            java.util.Locale.setDefault(saved)
        }
    }

    @Test fun sessionTimesCountFromStartAndEndWithSummary() {
        Metrics.sessionStart(SessionSummary(0, "usb-aoa", "6.4.7", "Phone X", 35))
        now += 259
        Metrics.ev(Metrics.LINK, "first-video", "ms" to Metrics.sinceStart())
        assertTrue(lines.last(), lines.last().endsWith("ms=259 t=259"))
        now += 60_000
        val s = Metrics.sessionEnd("unplugged")
        assertTrue(s != null)
        assertTrue(lines.last(), lines.last().startsWith("M session summary durS=60 why=unplugged transport=usb-aoa"))
        assertNull(Metrics.summary)
    }
}
