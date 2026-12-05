package com.autobridge.app

import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.BitratePolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Per-head-unit bitrate caps: each flag lowers only its own ceiling, IDR safeguards cut once and respect their floors. */
class HuBitrateCeilingsTest {
    private val core = AaBridgeCore({ _, _ -> })
    private var policy = BitratePolicy(8_000_000)
    private val ceilings = HuBitrateCeilings(core) { policy }

    @Before
    @After
    fun resetLearned() {
        AaBridgeCore.hondaLearnedCeilingBps = AaBridgeCore.HONDA_20772122_CEILING_BPS
    }

    @Test
    fun noFlagsKeepCeiling() {
        ceilings.applyAll()
        assertEquals(8_000_000, policy.ceilingBps)
        assertNull(ceilings.maxFps())
    }

    @Test
    fun vwCapsAtTwoMegabits() {
        core.quirks.huVw20082138 = true
        ceilings.applyAll()
        assertEquals(2_000_000, policy.ceilingBps)
        assertTrue(policy.current <= 2_000_000)
    }

    @Test
    fun pioneerCapsBitrateAndFps() {
        core.quirks.huPioneerRm56 = true
        ceilings.applyAll()
        assertEquals(AaBridgeCore.PIONEER_RM56_CEILING_BPS, policy.ceilingBps)
        assertEquals(AaBridgeCore.PIONEER_RM56_MAX_FPS, ceilings.maxFps())
    }

    @Test
    fun mazdaAndBonAutoCaps() {
        core.quirks.huMazda20622111 = true
        ceilings.applyAll()
        assertEquals(AaBridgeCore.MAZDA_20622111_CEILING_BPS, policy.ceilingBps)
        policy = BitratePolicy(8_000_000)
        core.quirks.huMazda20622111 = false
        core.quirks.huBonAuto20362105 = true
        ceilings.applyAll()
        assertEquals(AaBridgeCore.BONAUTO_20362105_CEILING_BPS, policy.ceilingBps)
    }

    @Test
    fun hondaStartsAtLearnedCeiling() {
        core.quirks.huHonda20772122 = true
        AaBridgeCore.hondaLearnedCeilingBps = 4_000_000
        ceilings.applyAll()
        assertEquals(4_000_000, policy.ceilingBps)
    }

    @Test
    fun vwLargeIdrCutsOncePerSecond() {
        core.quirks.huVw20082138 = true
        ceilings.applyAll()
        ceilings.onEncodedKeyFrame(400_000)                 // under the limit
        assertEquals(2_000_000, policy.ceilingBps)
        ceilings.onEncodedKeyFrame(500_000)
        assertEquals(1_500_000, policy.ceilingBps)          // ×0.75, not below 1.5 Mbit/s
        val after = policy.ceilingBps
        ceilings.onEncodedKeyFrame(900_000)                 // same instant: rate-limited
        assertEquals(after, policy.ceilingBps)
    }

    @Test
    fun hondaLargeIdrLowersAndRemembers() {
        core.quirks.huHonda20772122 = true
        ceilings.applyAll()
        ceilings.onEncodedKeyFrame(AaBridgeCore.HONDA_20772122_IDR_LIMIT)       // at the limit: untouched
        assertEquals(AaBridgeCore.HONDA_20772122_CEILING_BPS, policy.ceilingBps)
        ceilings.onEncodedKeyFrame(AaBridgeCore.HONDA_20772122_IDR_LIMIT + 1)
        val cut = policy.ceilingBps
        assertTrue(cut < AaBridgeCore.HONDA_20772122_CEILING_BPS)
        assertTrue(cut >= AaBridgeCore.HONDA_20772122_MIN_BPS)
        assertEquals(cut, AaBridgeCore.hondaLearnedCeilingBps)
    }
}
