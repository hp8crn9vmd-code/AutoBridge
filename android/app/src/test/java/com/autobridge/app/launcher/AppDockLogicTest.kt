package com.autobridge.app.launcher

import org.junit.Assert.assertTrue
import org.junit.Test

class AppDockLogicTest {
    @Test fun dockFitsInTheMiddle() {
        for ((w, h, t) in listOf(Triple(1280, 720, 96), Triple(960, 1280, 96), Triple(800, 480, 64), Triple(1920, 720, 110), Triple(800, 1168, 90))) {
            val g = AppDockLogic.geometry(w, h, t)
            assertTrue("$w x $h: ${g.width}", g.width <= w * 85 / 100)
            assertTrue(g.tabH < g.tabW && g.icon > 0 && g.label >= 10)
        }
    }
}
