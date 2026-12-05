package com.autobridge.emulator.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResilienceTest {
    @Test
    fun backoffGrowsThenCaps() {
        val b = ReconnectBackoff()
        assertEquals(listOf(1_500L, 3_000L, 6_000L, 10_000L, 10_000L), List(5) { b.nextDelayMs() })
    }

    @Test
    fun aPictureMakesTheNextRetryQuickAgain() {
        val b = ReconnectBackoff()
        repeat(3) { b.nextDelayMs() }
        b.reset()
        assertEquals(1_500L, b.nextDelayMs())
    }

    @Test
    fun decoderRecoversFromOccasionalFailures() {
        var t = 0L
        val r = DecoderRecovery { t }
        repeat(20) { assertTrue(r.onFailure()); t += 3_000 }
        assertEquals(20, r.resets)
    }

    @Test
    fun decoderGivesUpWhenFailuresPileUp() {
        var t = 0L
        val r = DecoderRecovery { t }
        repeat(DecoderRecovery.MAX_FAILURES) { assertTrue(r.onFailure()); t += 100 }
        assertFalse(r.onFailure())
    }
}
