package com.autobridge.app.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantMusicHoldTest {
    private val h = AssistantMusicHold(tailMs = 1_500, noSpeechMs = 8_000, maxMs = 60_000)

    @Test fun `no pause when audio goes through AutoBridge or music is not playing`() {
        assertFalse(h.micOpened(btAudio = false, playing = true, now = 0))
        assertFalse(h.micOpened(btAudio = true, playing = false, now = 0))
        assertFalse(h.navStarted(btAudio = false, playing = true, now = 0))
        assertNull(h.resumeInMs(0))
    }

    @Test fun `log 30_11 - resume after the answer ends, not when it starts`() {
        assertTrue(h.micOpened(true, true, 1_000))
        assertEquals(60_000L, h.resumeInMs(1_000))          // the microphone is open: only the ceiling
        h.micClosed(2_500)
        assertEquals(8_000L, h.resumeInMs(2_500))           // there has been no speech yet
        h.speech(true, 2_800)
        assertEquals(58_200L, h.resumeInMs(2_800))
        h.speech(false, 5_000)
        assertEquals(1_000L, h.resumeInMs(5_500))
        assertEquals(0L, h.resumeInMs(6_500))
        assertFalse(h.held)
    }

    @Test fun `follow-up question keeps the pause and waits for its own answer`() {
        h.micOpened(true, true, 0)
        h.micClosed(1_000); h.speech(true, 1_200); h.speech(false, 3_000)
        assertFalse(h.micOpened(true, false, 3_500))         // already holding, no second pause
        assertTrue(h.held)
        h.micClosed(5_000)
        assertEquals(8_000L, h.resumeInMs(5_000))           // no answer to the second question yet
    }

    @Test fun `nav prompt in VR mode holds until the phrase ends`() {
        assertTrue(h.navStarted(true, true, 0))
        assertFalse(h.navStarted(true, true, 100))           // the second phrase within the hold
        assertEquals(60_000L, h.resumeInMs(0))
        h.speech(false, 3_000)
        assertEquals(0L, h.resumeInMs(4_500))
    }

    @Test fun `player started during the hold - play me music - is released, not paused again`() {
        h.micOpened(true, true, 1_000)
        assertTrue(h.playerStarted())
        assertFalse(h.held)
        assertNull(h.resumeInMs(5_000))
        assertFalse(h.playerStarted())
    }
}
