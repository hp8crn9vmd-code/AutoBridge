package com.autobridge.emulator.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Head-unit session measurements: first frame, resume, gaps and the sliding fps / kbit/s window. */
class StatsTest {
    @Test
    fun firstFrameAndGaps() {
        val s = Stats()
        assertNull(s.firstFrameMs)
        assertNull(s.sinceLastFrame(100))
        s.startSent(1_000)
        assertEquals(0L, s.video(10_000, idr = true, now = 1_250))
        assertEquals(250L, s.firstFrameMs)
        assertEquals(40L, s.video(2_000, idr = false, now = 1_290))
        assertEquals(500L, s.video(2_000, idr = false, now = 1_790))
        assertEquals(500L, s.maxGapMs)
        assertEquals(3L, s.frames)
        assertEquals(1L, s.idrFrames)
        assertEquals(14_000L, s.bytes)
        assertEquals(10L, s.sinceLastFrame(1_800))
    }

    @Test
    fun resumeIsMeasuredOnceAndKeepsFirstFrame() {
        val s = Stats()
        s.startSent(100)
        s.video(1, true, 200)
        s.resumeSent(5_000)
        s.video(1, true, 5_300)
        assertEquals(100L, s.firstFrameMs)
        assertEquals(300L, s.resumeMs)
        assertEquals(300L, s.takeResumeMs())
        assertNull(s.takeResumeMs())
        s.video(1, false, 5_340)
        assertNull(s.takeResumeMs())
    }

    @Test
    fun fpsAndRateUseTheLastWindow() {
        val s = Stats()
        for (i in 0..30) s.video(1_000, false, 10_000L + i * 100)   // 31 frames over 3 s: 10 fps
        val now = 13_000L
        assertEquals(10.0, s.fps(now), 0.01)
        assertEquals((31 * 1_000 * 8 / 3_000), s.kbps(now))
        // after a long silence the window is empty
        assertEquals(0.0, s.fps(now + 10_000), 0.0)
        assertEquals(0, s.kbps(now + 10_000))
    }

    @Test
    fun channelCountersIgnoreUnknownChannels() {
        val s = Stats()
        s.rx(1, 0); s.rx(1, 0); s.tx(2); s.rx(99, 0); s.tx(-1)
        assertEquals(2, s.received(1))
        assertEquals(1, s.sent(2))
        assertEquals(0, s.received(99))
        assertEquals(0, s.sent(-1))
    }
}
