package com.autobridge.app.launcher

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDockLogicTest {
    @Test fun dockFitsAndLeavesRoomForTheApp() {
        for ((w, h, t) in listOf(Triple(1280, 720, 96), Triple(960, 1280, 96), Triple(800, 480, 64), Triple(1920, 720, 110), Triple(800, 1168, 90))) {
            val g = AppDockLogic.geometry(w, h, t)
            assertTrue("$w x $h: ${g.width}", g.width <= w * 92 / 100)
            assertTrue("$w x $h: strip ${g.stripH}", g.stripH < h / 4)
            assertTrue(g.icon >= 28)
        }
    }

    @Test fun uprightDockFitsTheHeight() {
        for ((w, h, t) in listOf(Triple(1280, 720, 96), Triple(1920, 720, 110), Triple(800, 480, 64), Triple(800, 1168, 90))) {
            for (side in listOf(DockSide.LEFT, DockSide.RIGHT)) {
                val g = AppDockLogic.geometry(w, h, t, side)
                assertTrue(g.vertical)
                assertTrue("$w x $h: ${g.height}", g.height <= h * 92 / 100 || g.icon <= 28)
                assertTrue("$w x $h: strip ${g.stripW}", g.stripW < w / 4)
                assertEquals(g.stripW, g.thickness)
            }
        }
        val top = AppDockLogic.geometry(1280, 720, 96, DockSide.TOP)
        assertEquals(top.stripH, top.thickness)
    }

    @Test fun compactDockKeepsLargeTouchCells() {
        val g = AppDockLogic.geometry(1280, 720, 96)
        assertEquals(57, g.icon)                       // 8% of 720 (was 79 at 11%)
        assertTrue("strip ${g.stripH}", g.stripH <= 100)  // was 138 with margins
        assertTrue(g.cellAlong >= 70 && g.cellAcross >= 80)
        val side = AppDockLogic.geometry(1280, 720, 96, DockSide.LEFT)
        assertTrue(side.cellAlong > side.icon && side.cellAcross > side.icon)
    }

    @Test fun dockSideRestoresAndDefaultsToBottom() {
        assertEquals(DockSide.LEFT, DockSide.restore("LEFT"))
        assertEquals(DockSide.BOTTOM, DockSide.restore(null))
        assertEquals(DockSide.BOTTOM, DockSide.restore("sideways"))
    }

    @Test fun splitPutsMapLeftAndAppRight() {
        val (map, app) = AppDockLogic.split(Rect(0f, 0f, 1000f, 600f), 10f)
        assertEquals(495f, map.right, 0.01f)
        assertEquals(505f, app.left, 0.01f)
        assertEquals(600f, app.bottom, 0.01f)
    }

    @Test fun splitStacksOnPortraitArea() {
        val area = Rect(0f, 0f, 960f, 1100f)
        assertTrue(AppDockLogic.stacked(area))
        val (map, app) = AppDockLogic.split(area, 10f)
        assertEquals(0f, map.top, 0.01f)
        assertEquals(545f, map.bottom, 0.01f)
        assertEquals(555f, app.top, 0.01f)
        assertEquals(960f, map.width, 0.01f)
        assertEquals(960f, app.width, 0.01f)
    }
}
