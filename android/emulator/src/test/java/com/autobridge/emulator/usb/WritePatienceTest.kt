package com.autobridge.emulator.usb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WritePatienceTest {
    @Test
    fun waitsForAPhoneThatHasNotOpenedTheAccessoryYet() {
        assertTrue(WritePatience.retry(heard = false, sinceOpenMs = 0))
        assertTrue(WritePatience.retry(heard = false, sinceOpenMs = 12_000))
    }

    @Test
    fun givesUpAfterTheFirstOpenWindow() {
        assertFalse(WritePatience.retry(heard = false, sinceOpenMs = WritePatience.FIRST_OPEN_MS))
    }

    @Test
    fun aTimeoutAfterThePhoneSpokeIsARealStall() {
        assertFalse(WritePatience.retry(heard = true, sinceOpenMs = 1_000))
    }
}
