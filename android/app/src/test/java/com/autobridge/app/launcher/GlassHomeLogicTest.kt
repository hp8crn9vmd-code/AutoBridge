package com.autobridge.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlassHomeLogicTest {
    private fun r(p: String) = AppRef(p, "$p.Main")

    @Test fun homeAppsSkipDialerAndNavigatorAndKeepFour() {
        val apps = listOf(r("nav"), r("a"), r("dial"), r("b"), r("c"), r("d"), r("e"))
        assertEquals(listOf(r("a"), r("b"), r("c"), r("d")), GlassHomeLogic.homeApps(apps, "nav", "dial"))
        assertEquals(listOf(r("a")), GlassHomeLogic.homeApps(listOf(r("a")), null, null))
    }

    @Test fun dialerFallsBackToKnownInstalled() {
        assertEquals("x.dial", GlassHomeLogic.pickDialer("x.dial") { true })
        assertEquals("com.android.dialer", GlassHomeLogic.pickDialer("x.dial") { it == "com.android.dialer" })
        assertNull(GlassHomeLogic.pickDialer(null) { false })
    }
}
