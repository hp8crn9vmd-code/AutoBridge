package com.autobridge.app.report

import com.autobridge.app.report.ReportUploadLogic.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ReportUploadLogicTest {
    @Test
    fun parsesRepoForms() {
        val r = ReportUploadLogic.Repo("hp8crn9vmd-code", "AutoBridgeReport")
        assertEquals(r, ReportUploadLogic.parseRepo("hp8crn9vmd-code/AutoBridgeReport"))
        assertEquals(r, ReportUploadLogic.parseRepo(" https://github.com/hp8crn9vmd-code/AutoBridgeReport.git "))
        assertEquals(r, ReportUploadLogic.parseRepo("github.com/hp8crn9vmd-code/AutoBridgeReport/"))
        assertNull(ReportUploadLogic.parseRepo("AutoBridgeReport"))
        assertNull(ReportUploadLogic.parseRepo("a/b/c"))
        assertNull(ReportUploadLogic.parseRepo("owner/.."))
        assertNull(ReportUploadLogic.parseRepo("own er/repo"))
        assertEquals(r, ReportUploadLogic.parseRepo(ReportUploadPrefs.DEFAULT_REPO))
    }

    @Test
    fun tokenShape() {
        assertTrue(ReportUploadLogic.tokenLooksValid("github_pat_11ABCDEFG0123456789_abcdef"))
        assertFalse(ReportUploadLogic.tokenLooksValid("short"))
        assertFalse(ReportUploadLogic.tokenLooksValid("ghp_with space 0123456789abc"))
    }

    @Test
    fun pathGroupsByVersionAndMonthWithSafeSegments() {
        assertEquals(
            "reports/6.4.14/2026-12/20261207-105600-SM-S948B-ab12cd34.zip",
            ReportUploadLogic.path("6.4.14", "20261207-105600", "SM-S948B", "ab12cd34ffff"),
        )
        // spaces, slashes and non-ASCII never reach the path
        assertEquals(
            "reports/6.5.0-cx5test1/unknown/x-Pixel-9-Pro-unknown.zip",
            ReportUploadLogic.path("6.5.0-cx5test1", "x", "Pixel 9/Pro ✓", ""),
        )
    }

    @Test
    fun bodyIsValidJsonAroundBase64() {
        val data = ByteArray(1000) { it.toByte() }
        val b64 = Base64.getEncoder().encodeToString(data)
        assertEquals(b64.length.toLong(), ReportUploadLogic.base64Length(data.size.toLong()))
        for (n in 0L..7L) assertEquals(Base64.getEncoder().encodeToString(ByteArray(n.toInt())).length.toLong(), ReportUploadLogic.base64Length(n))
        val body = ReportUploadLogic.bodyPrefix("Report \"x\"\n\\") + b64 + ReportUploadLogic.BODY_SUFFIX
        val json = org.json.JSONObject(body)
        assertEquals("Report \"x\"\n\\", json.getString("message"))
        assertEquals(b64, json.getString("content"))
    }

    @Test
    fun outcomes() {
        assertEquals(Outcome.DONE, ReportUploadLogic.outcome(201))
        assertEquals(Outcome.DONE, ReportUploadLogic.outcome(200))
        assertEquals(Outcome.ALREADY_THERE, ReportUploadLogic.outcome(422))
        assertEquals(Outcome.CONFIG, ReportUploadLogic.outcome(401))
        assertEquals(Outcome.CONFIG, ReportUploadLogic.outcome(404))
        assertEquals(Outcome.CONFIG, ReportUploadLogic.outcome(403, "4999"))
        assertEquals(Outcome.RETRY, ReportUploadLogic.outcome(403, "0"))
        assertEquals(Outcome.RETRY, ReportUploadLogic.outcome(429))
        assertEquals(Outcome.RETRY, ReportUploadLogic.outcome(502))
    }

    @Test
    fun queueKeepsNewest() {
        val names = (1..12).map { "headswap-202612%02d-100000.zip".format(it) }
        val gone = ReportUploadLogic.prune(names.shuffled(), keep = 10)
        assertEquals(listOf("headswap-20261202-100000.zip", "headswap-20261201-100000.zip"), gone)
        assertTrue(ReportUploadLogic.prune(names.take(3)).isEmpty())
    }
}
