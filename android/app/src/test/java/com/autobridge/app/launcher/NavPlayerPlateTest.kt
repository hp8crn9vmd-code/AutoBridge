package com.autobridge.app.launcher

import com.autobridge.app.launcher.NavPlayerPlate.Look
import org.junit.Assert.assertEquals
import org.junit.Test

class NavPlayerPlateTest {
    private fun look(
        navArea: Boolean = true, navReady: Boolean = true, carMenu: Boolean = false, access: Boolean = true,
        hasSession: Boolean = true, ringing: Boolean = false, alice: Boolean = false,
    ) = NavPlayerPlate.look(navArea, navReady, carMenu, access, hasSession, ringing, alice)

    @Test fun showsOnlyOverReadyNavigatorWithSession() {
        assertEquals(Look.FULL, look())
        assertEquals(Look.HIDDEN, look(navArea = false))
        assertEquals(Look.HIDDEN, look(navReady = false))
        assertEquals(Look.HIDDEN, look(carMenu = true))
        assertEquals(Look.HIDDEN, look(access = false))
        assertEquals(Look.HIDDEN, look(hasSession = false))
    }

    @Test fun carHostSitsAboveBottomLeftCard() {
        // h1503: arrival with top at 579, margin 21, tile 101 - on the left above it
        assertEquals(21 to 579 - 21 - 101, NavPlayerPlate.carOrigin(579, 720, 101, 21))
        // no card - the lower-left corner
        assertEquals(21 to 720 - 21 - 101, NavPlayerPlate.carOrigin(null, 720, 101, 21))
        // does not fit - to the top, not past the edge
        assertEquals(21 to 0, NavPlayerPlate.carOrigin(50, 720, 101, 21))
    }

    @Test fun ringingAndAliceHideIt() {
        assertEquals(Look.HIDDEN, look(ringing = true))
        assertEquals(Look.HIDDEN, look(alice = true))
    }

    @Test fun sitsBetweenLeftAndRightPanels() {
        // Vezel 1280x720: area 1136 after rail 144, tile 340 - between 515 and 991
        val left = NavPlayerPlate.left(1136, 340, 1f)
        assertEquals(583, left)
        // wide HU 1920x720: the same middle of the gap
        assertEquals(515 + (1920 - 144 - 145 - 515 - 340) / 2, NavPlayerPlate.left(1920 - 144, 340, 1f))
        // narrow area: pressed to the right panel, does not go past the start
        assertEquals(800 - 145 - 340, NavPlayerPlate.left(800, 340, 1f))
        assertEquals(0, NavPlayerPlate.left(300, 340, 1f))
    }

    @Test fun defaultPlaceIsBottomInTheGap() {
        assertEquals(583 to 720 - 72 - 19, NavPlayerPlate.origin(null, 1136, 720, 340, 72, 1f))
        // screen larger than the mockup: margins grow with k
        assertEquals(NavPlayerPlate.left(1704, 510, 1.5f) to 1080 - 108 - 28, NavPlayerPlate.origin(null, 1704, 1080, 510, 108, 1.5f))
    }

    @Test fun draggedPlaceSurvivesOtherAreaSize() {
        val p = NavPlayerPlate.pos(398f, 324f, 1136, 720, 340, 72)
        assertEquals(0.5f, p.fx, 0.001f)
        assertEquals(0.5f, p.fy, 0.001f)
        // the same middle on a wide HU
        assertEquals((1776 - 340) / 2 to (720 - 72) / 2, NavPlayerPlate.origin(p, 1776, 720, 340, 72, 1f))
        // does not go past the edge
        assertEquals(NavPlayerPlate.Pos(0f, 1f), NavPlayerPlate.pos(-50f, 5000f, 1136, 720, 340, 72))
    }

    @Test fun posSavesAndRestores() {
        val p = NavPlayerPlate.Pos(0.25f, 0.75f)
        assertEquals(p, NavPlayerPlate.Pos.restore(p.save()))
        assertEquals(null, NavPlayerPlate.Pos.restore(null))
        assertEquals(null, NavPlayerPlate.Pos.restore("мусор"))
        assertEquals(NavPlayerPlate.Pos(1f, 0f), NavPlayerPlate.Pos.restore("3,-1"))
    }
}
