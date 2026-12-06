package com.autobridge.app.update

import com.autobridge.app.update.UpdateLogic.Asset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {
    @Test
    fun parsesVersionsWithPrefixAndSuffix() {
        assertEquals(listOf(1, 1, 10), UpdateLogic.parseVersion("1.1.10"))
        assertEquals(listOf(1, 1, 10), UpdateLogic.parseVersion("v1.1.10"))
        assertEquals(listOf(1, 1, 10), UpdateLogic.parseVersion("1.1.10-cx5test1"))
        assertEquals(listOf(2), UpdateLogic.parseVersion("2"))
        assertNull(UpdateLogic.parseVersion("?"))
        assertNull(UpdateLogic.parseVersion(""))
    }

    @Test
    fun comparesNumericallyNotAsStrings() {
        assertTrue(UpdateLogic.isNewer("1.1.10", "1.1.9"))
        assertFalse(UpdateLogic.isNewer("1.1.9", "1.1.10"))
        assertTrue(UpdateLogic.isNewer("1.2", "1.1.10"))
        assertTrue(UpdateLogic.isNewer("2.0.0", "1.9.9"))
        assertFalse(UpdateLogic.isNewer("1.1.10", "1.1.10"))
        assertFalse(UpdateLogic.isNewer("1.2", "1.2.0"))
        assertTrue(UpdateLogic.isNewer("1.2.0.1", "1.2"))
    }

    @Test
    fun testBuildSuffixIsIgnored() {
        // test build 1.1.10-cx5test1 does not consider release 1.1.10 an update, but 1.1.11 it does
        assertFalse(UpdateLogic.isNewer("1.1.10", "1.1.10-cx5test1"))
        assertTrue(UpdateLogic.isNewer("1.1.11", "1.1.10-cx5test1"))
    }

    @Test
    fun unparsableVersionIsNeverNewer() {
        assertFalse(UpdateLogic.isNewer("latest", "1.1.10"))
        assertFalse(UpdateLogic.isNewer("1.1.11", "?"))
    }

    @Test
    fun versionFromTag() {
        assertEquals("1.1.10", UpdateLogic.versionFromTag("v1.1.10"))
        assertEquals("1.1.10", UpdateLogic.versionFromTag("1.1.10"))
    }

    @Test
    fun picksApkByNameThenSingleApk() {
        val apk = Asset("autobridge-1.1.11.apk", "https://x/a.apk", 3_000_000, "sha256:00")
        val other = Asset("autobridge-1.1.11.apk.sha256", "https://x/a.sha", 64, null)
        assertEquals(apk, UpdateLogic.pickApk(listOf(other, apk), "1.1.11"))
        val renamed = Asset("AutoBridge.apk", "https://x/h.apk", 3_000_000, null)
        assertEquals(renamed, UpdateLogic.pickApk(listOf(renamed, other), "1.1.11"))
        assertNull(UpdateLogic.pickApk(listOf(other), "1.1.11"))
        // two APKs with foreign names: unclear which to install
        assertNull(UpdateLogic.pickApk(listOf(renamed, renamed.copy(name = "debug.apk")), "1.1.11"))
    }

    @Test
    fun sha256FromGithubDigest() {
        val hex = "6A29D0035349124C850A1FFFDB676161987C047E2B7DE78F31F41A2390943E11"
        assertEquals(hex.lowercase(), UpdateLogic.sha256("sha256:$hex"))
        assertNull(UpdateLogic.sha256(null))
        assertNull(UpdateLogic.sha256("md5:abc"))
        assertNull(UpdateLogic.sha256("sha256:abc"))
    }

    @Test
    fun tagFromRedirectLocation() {
        assertEquals("v1.1.11", UpdateLogic.tagFromLocation("https://github.com/YegorkaPomidorka/headswap/releases/tag/v1.1.11"))
        assertNull(UpdateLogic.tagFromLocation("https://github.com/YegorkaPomidorka/headswap/releases"))
        assertNull(UpdateLogic.tagFromLocation(null))
        assertEquals(
            "https://github.com/hp8crn9vmd-code/AutoBridge/releases/download/v1.1.11/autobridge-1.1.11.apk",
            UpdateLogic.assetUrl("v1.1.11", "1.1.11"),
        )
    }

    @Test
    fun notesAreTrimmedAndCapped() {
        assertEquals("a\n\nb", UpdateLogic.notes("\r\n a\r\n\r\n\r\n\r\nb \r\n"))
        assertEquals("", UpdateLogic.notes(null))
        val long = UpdateLogic.notes("x".repeat(5000))
        assertTrue(long.length <= 1501)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun checksAtMostEverySixHours() {
        val h = 3600_000L
        val last = 100 * h
        assertFalse(UpdateLogic.shouldCheck(false, 0, last))
        assertTrue(UpdateLogic.shouldCheck(true, 0, last))
        assertFalse(UpdateLogic.shouldCheck(true, last, last + 5 * h))
        assertTrue(UpdateLogic.shouldCheck(true, last, last + 6 * h))
        // the clock was set back: do not wait 6 hours from a "future" mark
        assertTrue(UpdateLogic.shouldCheck(true, last, last - h))
    }

    @Test
    fun failedCheckRetriesInAnHour() {
        // After an error Updater writes lastCheck = now - CHECK_INTERVAL_MS + RETRY_MS
        val now = 1_000_000_000L
        val last = now - UpdateLogic.CHECK_INTERVAL_MS + UpdateLogic.RETRY_MS
        assertFalse(UpdateLogic.shouldCheck(true, last, now + UpdateLogic.RETRY_MS - 1))
        assertTrue(UpdateLogic.shouldCheck(true, last, now + UpdateLogic.RETRY_MS))
    }

    @Test
    fun checksumFileNextToApk() {
        val hex = "a".repeat(64)
        assertEquals("https://x/autobridge-6.4.5.apk.sha256", UpdateLogic.checksumUrl("https://x/autobridge-6.4.5.apk"))
        assertEquals(hex, UpdateLogic.sumFromFile("${hex.uppercase()}  autobridge-6.4.5.apk\n"))
        assertEquals(hex, UpdateLogic.sumFromFile(hex))
        assertNull(UpdateLogic.sumFromFile("<html>Not Found</html>"))
        assertNull(UpdateLogic.sumFromFile(""))
        assertNull(UpdateLogic.sumFromFile(null))
        assertNull(UpdateLogic.sumFromFile("abc123  autobridge.apk"))
    }

    @Test
    fun updateMustBeSignedByInstalledKey() {
        val key = setOf("k1")
        assertTrue(UpdateLogic.sameSigner(key, key, setOf("k1")))
        assertFalse(UpdateLogic.sameSigner(key, setOf("evil"), setOf("evil")))
        // rotated key: the new APK's history contains the installed key
        assertTrue(UpdateLogic.sameSigner(key, setOf("k2"), setOf("k1", "k2")))
        assertFalse(UpdateLogic.sameSigner(emptySet(), key, key))
        assertFalse(UpdateLogic.sameSigner(key, emptySet(), emptySet()))
        // several signers: all of them must match
        assertTrue(UpdateLogic.sameSigner(setOf("a", "b"), setOf("a", "b"), emptySet()))
        assertFalse(UpdateLogic.sameSigner(setOf("a", "b"), setOf("a"), emptySet()))
    }
}
