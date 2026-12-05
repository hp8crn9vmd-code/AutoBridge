package com.autobridge.app.aa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HuQuirksTest {
    private fun flags(q: HuQuirks) = HuQuirks::class.java.declaredFields.filter { it.type == java.lang.Boolean.TYPE }
        .onEach { it.isAccessible = true }

    @Test
    fun resetClearsEveryFlagIncludingNewOnes() {
        val q = HuQuirks()
        val all = flags(q)
        assertTrue(all.size >= 19)
        for (f in all) f.setBoolean(q, true)
        q.reset()
        for (f in all) assertFalse(f.name, f.getBoolean(q))
    }

    @Test
    fun attachStartsTheSessionWithNoHeadUnitFlags() {
        val core = AaBridgeCore(log = { _, _ -> })
        core.huVwBt1420 = true
        core.huIdleVideoHeartbeat = true
        core.attach(FakeLink())
        assertFalse(core.huVwBt1420)
        assertFalse(core.huIdleVideoHeartbeat)
    }
}
