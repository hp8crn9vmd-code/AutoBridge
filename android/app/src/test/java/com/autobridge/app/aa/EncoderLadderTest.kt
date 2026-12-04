package com.autobridge.app.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncoderLadderTest {
    private val hw = "c2.qti.avc.encoder"
    private val sw = "c2.android.avc.encoder"

    @Test fun orderIsFpsThenOtherEncoderThenSmallerSize() {
        val p = EncoderLadder.plan(1080, 1728, 60, listOf(hw, sw), null, emptySet())
        assertEquals(EncoderTry(1080, 1728, 60, hw), p[0])
        assertEquals(EncoderTry(1080, 1728, 30, hw), p[1])
        assertEquals(EncoderTry(1080, 1728, 20, hw), p[2])
        assertEquals(EncoderTry(1080, 1728, 60, sw), p[3])
        // потом уменьшение с той же пропорцией (90 %: 972x1555 -> 972x1554, чётные)
        assertEquals(EncoderTry(972, 1554, 60, hw), p[6])
        assertTrue(p.size <= EncoderLadder.MAX_TRIES)
    }

    @Test fun rememberedGoesFirstAndFailedAreSkipped() {
        val ok = EncoderTry(972, 1556, 30, hw)
        val bad = EncoderTry(1080, 1728, 60, hw)
        val p = EncoderLadder.plan(1080, 1728, 60, listOf(hw, sw), ok, setOf(bad))
        assertEquals(ok, p[0])
        assertTrue(bad !in p)
        assertEquals(1, p.count { it == ok })
    }

    @Test fun rememberedBiggerThanTheRequestIsIgnored() {
        val p = EncoderLadder.plan(1280, 720, 30, listOf(hw), EncoderTry(1920, 1080, 30, hw), emptySet())
        assertEquals(EncoderTry(1280, 720, 30, hw), p[0])
    }

    @Test fun noEncodersMeansNoLadder() {
        assertEquals(emptyList<EncoderTry>(), EncoderLadder.plan(1280, 720, 30, emptyList(), null, emptySet()))
    }

    @Test fun sizesStayEvenAndInsideDesktopLimits() {
        for ((w, h) in EncoderLadder.sizes(1080, 1728)) {
            assertEquals(0, w % 2); assertEquals(0, h % 2)
            assertTrue(DesktopGeometryPolicy.acceptsNative(w, h))
        }
        assertEquals(listOf(30, 20), EncoderLadder.fpsSteps(30))
        assertEquals(listOf(20), EncoderLadder.fpsSteps(20))
    }

    @Test fun encodingRoundTripsAndRejectsJunk() {
        val t = EncoderTry(1080, 1728, 30, "OMX.qcom.video.encoder.avc")
        assertEquals(t, EncoderTry.decode(t.encode()))
        assertNull(EncoderTry.decode("junk"))
        assertNull(EncoderTry.decode("1,2,x,enc"))
        assertEquals("Honda/ch1|1080x1728", EncoderMemory.key("Honda", "ch1", 1080, 1728))
        assertEquals("unknown|1280x720", EncoderMemory.key(null, null, 1280, 720))
    }
}
