package com.autobridge.app.metrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionSummaryTest {
    private fun session() = SessionSummary(1_700_000_000_000, "usb-aoa", "6.4.7", "Xiaomi \"2508\"", 35).apply {
        headUnit("STREAM CarLife HU emulator")
        videoInit(800, 1168, 30)
        firstVideo(259)
        firstVideo(999) // only the first counts
        for (f in listOf(18.2, 22.0, 28.1, 30.0, 29.9)) video(f, 2000, 1, 0, 12, "c2.mtk.avc.encoder")
        resources(35, 90, 40, 45, 80, "NONE")
        resources(50, 110, 42, 48, 90, "MODERATE")
        resources(40, 100, 41, 47, 85, "LIGHT")
        appOpen("com.android.chrome", 783)
        appOpen("com.google.android.dialer", 351)
        appOpen("com.android.chrome", 400, launches = 2)
        appGone("com.android.chrome")
        screen("App"); screen("App"); screen("Navigator")
        resumed()
        voice(false, 7); voice(true, 0)
        battery(80, 33.0, false, 0)
        battery(79, 36.5, false, 600)
        battery(78, 35.0, false, 1200)
        end("unplugged", 107)
    }

    @Test fun liveJsonDoesNotEndTheSession() {
        val s = SessionSummary(1_700_000_000_000, "usb-aoa", "6.4.9", "Phone", 35)
        s.firstVideo(300)
        val live = s.liveJson(42)
        assertTrue(live.contains("\"endReason\": \"live\""))
        assertTrue(live.contains("\"durationS\": 42"))
        s.end("unplugged", 100)
        assertTrue(s.json().contains("\"endReason\": \"unplugged\""))
        assertEquals("live-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date(1_700_000_000_000)) + ".json", MetricsStore.liveName(s))
    }

    @Test fun percentiles() {
        assertEquals(28.1, SessionSummary.pct(listOf(18.2, 22.0, 28.1, 30.0, 29.9), 50)!!, 0.0)
        assertEquals(18.2, SessionSummary.pct(listOf(18.2, 22.0, 28.1, 30.0, 29.9), 5)!!, 0.0)
        assertNull(SessionSummary.pct(emptyList(), 50))
    }

    @Test fun summaryLine() {
        val l = session().line()
        for (part in listOf("durS=107", "why=unplugged", "hu=\"STREAM CarLife HU emulator\"", "size=800x1168", "firstVideoMs=259",
            "fpsP50=28.1", "fpsP5=18.2", "touchP50=47", "cpuMax=50", "heapMaxMb=110", "thermalMax=MODERATE",
            "appOpens=3", "appGone=1", "appRelaunched=1", "battStart=80", "battEnd=78", "battTempMax=36.5", "drainPerH=6.0", "resumes=1", "voice=1/2")) assertTrue("$part in $l", l.contains(part))
    }

    @Test fun jsonHasEveryArea() {
        val j = session().json()
        for (part in listOf("\"schema\": 1", "\"device\": \"Xiaomi \\\"2508\\\"\"", "\"firstVideoMs\": 259",
            "\"fpsP50\": 28.1", "\"thermalMax\": \"MODERATE\"", "\"com.android.chrome\": {\"opens\": 2, \"openP50Ms\": 400.0, \"openMaxMs\": 783.0, \"gone\": 1, \"relaunched\": 1}", "\"drainPctPerHour\": 6.0",
            "\"screens\": {\"App\": 2, \"Navigator\": 1}", "\"errors\": {\"7\": 1}")) assertTrue("$part in $j", j.contains(part))
        assertTrue(j.trim().startsWith("{") && j.trim().endsWith("}"))
    }

    @Test fun noDrainWhileChargingOrShort() {
        val charging = SessionSummary(0, "usb", "v", "p", 35).apply { battery(50, 30.0, true, 0); battery(60, 30.0, true, 3600) }
        assertTrue(charging.line().contains("drainPerH=-"))
        val short = SessionSummary(0, "usb", "v", "p", 35).apply { battery(50, 30.0, false, 0); battery(49, 30.0, false, 300) }
        assertTrue(short.line().contains("drainPerH=-"))
    }

    @Test fun emptySessionStillWrites() {
        val s = SessionSummary(0, "wifi", "6.4.7", "p", 33)
        s.end("no picture", 5)
        assertTrue(s.line().contains("firstVideoMs=-1"))
        assertTrue(s.json().contains("\"fpsP50\": null"))
        assertFalse(s.json().contains("NaN"))
    }
}
