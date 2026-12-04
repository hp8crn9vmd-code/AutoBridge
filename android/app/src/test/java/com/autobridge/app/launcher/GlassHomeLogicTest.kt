package com.autobridge.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlassHomeLogicTest {
    private fun r(p: String) = AppRef(p, "$p.Main")

    @Test fun homeAppsSkipDialerAndNavigator() {
        val apps = listOf(r("nav"), r("a"), r("dial"), r("b"), r("c"), r("d"), r("e"))
        assertEquals(listOf(r("a"), r("b"), r("c"), r("d"), r("e")), GlassHomeLogic.homeApps(apps, "nav", "dial"))
        assertEquals(listOf(r("a")), GlassHomeLogic.homeApps(listOf(r("a")), null, null))
    }

    @Test fun dialerFallsBackToKnownInstalled() {
        assertEquals("x.dial", GlassHomeLogic.pickDialer("x.dial") { true })
        assertEquals("com.android.dialer", GlassHomeLogic.pickDialer("x.dial") { it == "com.android.dialer" })
        assertNull(GlassHomeLogic.pickDialer(null) { false })
    }

    @Test fun geminiAppFromCatalog() {
        val c = listOf("a" to "a.Main", "com.google.android.apps.bard" to "com.google.android.apps.bard.shellapp.BardEntryPointActivity")
        assertEquals(c[1], GlassHomeLogic.geminiEntry(c))
        assertNull(GlassHomeLogic.geminiEntry(c.take(1)))
    }

    @Test fun slowTimeWrapsAndReverses() {
        assertEquals(0.5f, GlassHomeLogic.turn(14_000), 1e-4f)
        assertEquals(0f, GlassHomeLogic.turn(28_000), 1e-4f)
        assertEquals(0.5f, GlassHomeLogic.hueLinear(10_000), 1e-4f)
        assertEquals(0.5f, GlassHomeLogic.hueLinear(30_000), 1e-4f)
        assertEquals(1f, GlassHomeLogic.hueLinear(20_000), 1e-4f)
        assertEquals(0.25f, GlassHomeLogic.phase(12_000), 1e-4f)
        // ~8 шагов в секунду, не 60
        assert(GlassHomeLogic.TICK_MS >= 100)
    }

    @Test fun skyFollowsTheTimeOfDay() {
        val night = GlassHomeLogic.sky(2 * 60)
        assertEquals(night, GlassHomeLogic.sky(23 * 60))
        assertEquals(0xFF2A5592.toInt(), GlassHomeLogic.sky(12 * 60).top)
        assertEquals(0xFFD9774A.toInt(), GlassHomeLogic.sky(18 * 60 + 30).bottom)
        // между точками - смесь, альфа всегда непрозрачная
        val mid = GlassHomeLogic.sky(465)
        assertEquals(0xFF, mid.top ushr 24)
        assert(mid.top != GlassHomeLogic.sky(390).top && mid.top != GlassHomeLogic.sky(540).top)
        assertEquals(GlassHomeLogic.sky(0), GlassHomeLogic.sky(1440))
    }
}
