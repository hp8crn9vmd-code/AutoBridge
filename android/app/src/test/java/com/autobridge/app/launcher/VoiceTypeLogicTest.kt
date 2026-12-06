package com.autobridge.app.launcher

import com.autobridge.app.dex.DisplayIme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTypeLogicTest {
    @Test fun picksFirstNonEmpty() {
        assertEquals("مرحبا", VoiceTypeLogic.pick(listOf("  مرحبا ", "x")))
        assertNull(VoiceTypeLogic.pick(listOf("  ")))
        assertNull(VoiceTypeLogic.pick(null))
    }

    @Test fun networkRetryOnlyAfterLocalLanguageErrors() {
        assertTrue(VoiceTypeLogic.retryWithNetwork(true, 12))
        assertTrue(VoiceTypeLogic.retryWithNetwork(true, 13))
        assertFalse(VoiceTypeLogic.retryWithNetwork(false, 12))
        assertFalse(VoiceTypeLogic.retryWithNetwork(true, 7))
    }

    @Test fun appWindowsHaveTheCarKeyboardUnlessVoiceOnly() {
        assertEquals(DisplayIme.LOCAL, DisplayIme.policyFor(child = true, voiceOnly = false, sdk = 35))
        assertEquals(DisplayIme.HIDE, DisplayIme.policyFor(child = true, voiceOnly = true, sdk = 31))
        assertEquals(DisplayIme.LOCAL, DisplayIme.policyFor(child = false, voiceOnly = true, sdk = 35))
        assertEquals(DisplayIme.LOCAL, DisplayIme.policyFor(child = true, voiceOnly = true, sdk = 30))
    }

    @Test fun clipboardComesBackAfterPaste() {
        val B = VoiceTypeLogic.Before
        val A = VoiceTypeLogic.After
        assertEquals(A.RESTORE, VoiceTypeLogic.after(B.CLIP, stillOurs = true))
        assertEquals(A.CLEAR, VoiceTypeLogic.after(B.EMPTY, stillOurs = true))
        // never clear what we could not read
        assertEquals(A.KEEP, VoiceTypeLogic.after(B.UNKNOWN, stillOurs = true))
        // the user copied something after dictating: theirs stays
        assertEquals(A.KEEP, VoiceTypeLogic.after(B.CLIP, stillOurs = false))
        assertEquals(A.KEEP, VoiceTypeLogic.after(B.EMPTY, stillOurs = false))
    }
}
