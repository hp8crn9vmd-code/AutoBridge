package com.autobridge.app

import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.EncoderMemory
import com.autobridge.app.aa.EncoderProbe
import com.autobridge.app.aa.EncoderTry
import com.autobridge.app.aa.VideoMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Desktop encoder ladder: the first configurable step is picked, then remembered or marked failed by what it produced. */
class DesktopEncoderLadderTest {
    private class Probe(val list: List<String>, val ok: (EncoderTry) -> Boolean) : EncoderProbe {
        val tried = ArrayList<EncoderTry>()
        override fun encoders(w: Int, h: Int) = list
        override fun works(t: EncoderTry, bitrate: Int): Boolean { tried += t; return ok(t) }
    }

    private class Memory : EncoderMemory {
        val ok = HashMap<String, EncoderTry>()
        val bad = HashMap<String, MutableSet<EncoderTry>>()
        override fun remembered(key: String) = ok[key]
        override fun failed(key: String): Set<EncoderTry> = bad[key] ?: emptySet()
        override fun remember(key: String, t: EncoderTry) { ok[key] = t }
        override fun markFailed(key: String, t: EncoderTry) { bad.getOrPut(key) { HashSet() } += t }
    }

    private val core = AaBridgeCore({ _, _ -> })
    private val memory = Memory()
    private val key = "Test HU/ch|1280x720"

    private fun ladder(probe: Probe) = DesktopEncoderLadder(probe, memory, core) { VideoMode.R720 }

    @Before
    fun hu() {
        CarLifeState.huName = "Test HU"
        CarLifeState.huChannel = "ch"
        CarLifeState.report = null
    }

    @After
    fun clear() {
        CarLifeState.huName = null
        CarLifeState.huChannel = null
        CarLifeState.report = null
    }

    @Test
    fun noEncodersMeansNoLadder() {
        val l = ladder(Probe(emptyList()) { true })
        assertNull(l.climb(1280, 720, 30))
        assertNull(l.pick)
    }

    @Test
    fun picksFirstWorkingStep() {
        val probe = Probe(listOf("c2.a", "c2.b")) { it.encoder == "c2.b" }
        val t = ladder(probe).climb(1280, 720, 30)!!
        assertEquals("c2.b", t.encoder)
        assertEquals(1280 to 720, t.w to t.h)
        assertTrue(probe.tried.first().encoder == "c2.a")
    }

    @Test
    fun rememberedStepGoesFirstAndFailedIsSkipped() {
        val remembered = EncoderTry(1152, 648, 30, "c2.b")
        memory.ok[key] = remembered
        val probe = Probe(listOf("c2.a", "c2.b")) { true }
        assertEquals(remembered, ladder(probe).climb(1280, 720, 30))
        memory.ok.clear()
        memory.bad[key] = hashSetOf(EncoderTry(1280, 720, 30, "c2.a"))
        val probe2 = Probe(listOf("c2.a")) { true }
        val t = ladder(probe2).climb(1280, 720, 30)!!
        assertTrue(t != EncoderTry(1280, 720, 30, "c2.a"))
    }

    @Test
    fun framesOnTheDesktopRememberTheStep() {
        val l = ladder(Probe(listOf("c2.a")) { true })
        val t = l.climb(1280, 720, 30)!!
        l.onDesktopEncoder()
        l.judge(1_000, 25.0)                                   // no report yet: no verdict
        CarLifeState.report = VideoReport(placeholder = true)
        l.judge(2_000, 25.0)                                   // placeholder frames do not count
        assertTrue(memory.ok.isEmpty())
        CarLifeState.report = VideoReport(placeholder = false)
        l.judge(3_000, 25.0)
        assertEquals(t, memory.ok[key])
    }

    @Test
    fun silentDesktopMarksStepFailedOnce() {
        val l = ladder(Probe(listOf("c2.a")) { true })
        val t = l.climb(1280, 720, 30)!!
        l.onDesktopEncoder()
        CarLifeState.report = VideoReport(placeholder = false)
        l.judge(5_000, 0.0)                                    // not yet 8 s
        assertTrue(memory.bad.isEmpty())
        l.judge(9_000, 0.0)
        assertEquals(setOf(t), memory.bad[key])
        l.judge(20_000, 30.0)                                  // judged already
        assertTrue(memory.ok.isEmpty())
    }
}
