package com.autobridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SettingsLedgerTest {
    @Before
    fun clear() = SettingsLedger.reset()

    @Test
    fun recordKeepsLatestPerName() {
        SettingsLedger.record(SettingsLedger.Row("audio.music_rate", "AUTO", "-", "48000"))
        val line = SettingsLedger.record(SettingsLedger.Row("audio.music_rate", "AUTO", "Pioneer RM56", "32000"))
        assertEquals("SETTING audio.music_rate requested=AUTO supported=Pioneer RM56 applied=32000 measured=-", line)
        assertEquals(listOf("32000"), SettingsLedger.rows().map { it.applied })
    }

    @Test
    fun videoRowsFromReport() {
        val r = VideoReport(reqW = 1080, reqH = 1080, reqFps = 30, appW = 1080, appH = 1080, appFps = 30, appKbps = 6000,
            encoder = "c2.qti.avc.encoder", placeholder = false, measFps = 29.5, measKbps = 5800)
        val rows = SettingsLedger.videoRows(r, "SQUARE_1080", "AUTO")
        assertEquals("SETTING video.resolution requested=SQUARE_1080 supported=1080x1080 applied=1080x1080 measured=c2.qti.avc.encoder", rows[0].logLine())
        assertEquals("29.5", rows[1].measured)
        assertEquals("5800kbps", rows[2].measured)
        assertTrue(SettingsLedger.videoRows(null, "x", "y").isEmpty())
    }

    @Test
    fun emptyTable() {
        assertEquals("  сессии не было\n", SettingsLedger.table(emptyList()))
    }
}
