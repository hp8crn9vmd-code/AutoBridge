package com.autobridge.app.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatencyLabTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** SPS AA из записи pc-headunit: Baseline 1280x720, POC 2, VUI с bitstream_restriction (reorder 0, dec_buf 1). */
    private val aa720 = hex("6742801fda014016e9a8283028368509a8")
    /** Он же без VUI и с max_num_reorder_frames = 2, max_dec_frame_buffering = 3 (собраны вручную). */
    private val aa720NoVui = hex("6742801fda014016e4")
    private val aa720Reorder2 = hex("6742801fda014016e9a82830283682211648")
    private val x264Baseline1080 = hex("6742c028d900780227e5c044000003000400000300f03c60c920")

    @Test
    fun parsesAaVui() {
        val i = SpsVui.parse(aa720)
        assertEquals(66, i.profile)
        assertEquals(31, i.level)
        assertEquals(2, i.pocType)
        assertEquals(1, i.maxRef)
        assertTrue(i.vui)
        assertNull(i.timing)
        assertEquals(0, i.reorder)
        assertEquals(1, i.maxDecBuf)
    }

    @Test
    fun parsesTimingAndCrop() {
        val i = SpsVui.parse(x264Baseline1080)
        assertEquals("1/60", i.timing)
        assertEquals(3, i.maxRef)
        assertEquals(0, i.reorder)
        assertEquals(3, i.maxDecBuf)
    }

    @Test
    fun parsesMissingVuiAndReorder() {
        assertFalse(SpsVui.parse(aa720NoVui).vui)
        assertEquals(2, SpsVui.parse(aa720Reorder2).reorder)
        assertEquals(3, SpsVui.parse(aa720Reorder2).maxDecBuf)
    }

    @Test
    fun queueModelGrowsOnlyWithExtraFrames() {
        val m = GuQueueModel(30)
        var t = 0L
        for (k in 0 until 900) {                                // 30 с ровно 30 fps
            t = k * 1000L / 30
            m.onFrame(t)
        }
        assertTrue("${m.delayMs(t)}", m.delayMs(t) <= 40)
        for (k in 900 until 2700) {                             // ещё 60 с, лишний кадр раз в 2 с
            t = k * 1000L / 30
            m.onFrame(t)
            if (k % 60 == 0) m.onFrame(t)
        }
        assertTrue("${m.delayMs(t)}", m.delayMs(t) in 900..1100)
        assertTrue(m.maxMs >= m.delayMs(t))
        assertEquals(0, m.delayMs(t + 1500))                    // пауза в потоке: очередь ушла
    }
}
