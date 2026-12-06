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
        assertEquals(VoiceTypeLogic.After.RESTORE, VoiceTypeLogic.after(VoiceTypeLogic.Before.CLIP, stillOurs = true))
        assertEquals(VoiceTypeLogic.After.CLEAR, VoiceTypeLogic.after(VoiceTypeLogic.Before.EMPTY, stillOurs = true))
        // never clear what we could not read
        assertEquals(VoiceTypeLogic.After.KEEP, VoiceTypeLogic.after(VoiceTypeLogic.Before.UNKNOWN, stillOurs = true))
        // the user copied something after dictating: theirs stays
        assertEquals(VoiceTypeLogic.After.KEEP, VoiceTypeLogic.after(VoiceTypeLogic.Before.CLIP, stillOurs = false))
        assertEquals(VoiceTypeLogic.After.KEEP, VoiceTypeLogic.after(VoiceTypeLogic.Before.EMPTY, stillOurs = false))
    }
}
