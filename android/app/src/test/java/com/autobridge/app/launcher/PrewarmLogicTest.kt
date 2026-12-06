package com.autobridge.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrewarmLogicTest {
    private val dialer = AppRef("com.example.dialer", ".Main")
    private val maps = AppRef("com.example.maps", ".Maps")
    private val chat = AppRef("com.example.chat", ".Main")
    private val assistant = AppRef("com.example.assistant", ".Entry")

    @Test fun queueKeepsDockOrderWithoutNavigatorExcludedOrRepeats() {
        assertEquals(listOf(dialer.key, chat.key),
            PrewarmLogic.queue(listOf(dialer, maps, chat, assistant, chat), maps.pkg, setOf(assistant.pkg)))
        assertEquals(emptyList<String>(), PrewarmLogic.queue(emptyList(), null, emptySet()))
    }

    @Test fun stopsWhenTheUserOpensAnAppOrMemoryIsShort() {
        assertTrue(PrewarmLogic.mayContinue(userOpened = false, memLow = false, availMb = 3000))
        assertTrue(PrewarmLogic.mayContinue(userOpened = false, memLow = null, availMb = null)) // unknown memory: go on
        assertFalse(PrewarmLogic.mayContinue(userOpened = true, memLow = false, availMb = 3000))
        assertFalse(PrewarmLogic.mayContinue(userOpened = false, memLow = true, availMb = 3000))
        assertFalse(PrewarmLogic.mayContinue(userOpened = false, memLow = false, availMb = PrewarmLogic.MIN_AVAIL_MB - 1))
    }

    @Test fun waitsWhileTheHeadUnitIsNotReading() {
        assertEquals(PrewarmLogic.Next.GO, PrewarmLogic.next(false, false, 3000, linkWeak = false, waits = 0))
        assertEquals(PrewarmLogic.Next.WAIT, PrewarmLogic.next(false, false, 3000, linkWeak = true, waits = 0))
        assertEquals(PrewarmLogic.Next.STOP, PrewarmLogic.next(false, false, 3000, linkWeak = true, waits = PrewarmLogic.WEAK_RETRIES))
        assertEquals(PrewarmLogic.Next.STOP, PrewarmLogic.next(true, false, 3000, linkWeak = true, waits = 0))
    }
}
