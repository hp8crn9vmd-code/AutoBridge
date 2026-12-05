package com.autobridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoReportTest {
    private val ok = VideoReport(reqW = 1080, reqH = 1728, reqFps = 30, appW = 1080, appH = 1728, appFps = 30, appKbps = 6000,
        encoder = "c2.qti.avc.encoder", placeholder = false, measFps = 29.8, measKbps = 5900)

    @Test fun whatWasAskedIsWhatRunsGivesNoNotes() {
        assertEquals(emptyList<VideoReport.Note>(), ok.notes())
    }

    @Test fun eachDifferenceIsNamed() {
        assertEquals(listOf(VideoReport.Note.SIZE_DIFFERS), ok.copy(appW = 680, appH = 1088).notes())
        assertEquals(listOf(VideoReport.Note.FPS_CAPPED), ok.copy(reqFps = 60).notes())
        assertEquals(listOf(VideoReport.Note.FPS_LOW), ok.copy(measFps = 12.0).notes())
        assertEquals(listOf(VideoReport.Note.DROPS), ok.copy(dropped = 3).notes())
        assertEquals(listOf(VideoReport.Note.BACKLOG), ok.copy(backlogMs = 900).notes())
        assertEquals(listOf(VideoReport.Note.LINK_SLOW), ok.copy(maxWriteMs = 800).notes())
        assertEquals(emptyList<VideoReport.Note>(), ok.copy(maxWriteMs = 120).notes())
        val stopped = ok.copy(placeholder = true, error = "no encoder")
        assertEquals(listOf(VideoReport.Note.ERROR), stopped.notes())
        assertEquals(listOf(VideoReport.Note.PLACEHOLDER), ok.copy(placeholder = true).notes())
    }

    @Test fun placeholderIsNotJudgedForSlowFrames() {
        // the placeholder sends rare frames on purpose: that is not "slow"
        assertTrue(VideoReport.Note.FPS_LOW !in ok.copy(placeholder = true, measFps = 2.0).notes())
    }

    @Test fun measurementNeedsAtLeastHalfASecond() {
        assertEquals(-1.0 to -1, VideoReport.measure(10, 1000, 200))
        assertEquals(30.0 to 6000, VideoReport.measure(150, 3_750_000, 5000))
    }

    @Test fun logLineCarriesAllThreeColumns() {
        val line = ok.copy(reqFps = 60).logLine()
        assertTrue(line, line.startsWith("VIDEO CHECK requested=1080x1728@60 applied=1080x1728@30 6000kbps"))
        assertTrue(line, "measured=29.8fps 5900kbps" in line && "notes=FPS_CAPPED" in line)
    }
}
