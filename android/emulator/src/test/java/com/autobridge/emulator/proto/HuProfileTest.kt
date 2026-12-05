package com.autobridge.emulator.proto

import org.junit.Assert.assertEquals
import org.junit.Test

class HuProfileTest {
    @Test fun ens1AsksLandscapeAndHasASquareWindow() {
        val p = HuProfile.ENS1
        assertEquals(1280 to 720, p.width to p.height)
        assertEquals(1f, p.windowAspect)
        assertEquals(p, HuProfile.byId("ens1"))
    }

    @Test fun windowIsCentredLargestSquare() {
        assertEquals(HuProfile.Companion.Box(0, 280, 1200, 1200), HuProfile.window(1200, 1760, 1f))
        assertEquals(HuProfile.Companion.Box(0, 0, 1200, 1760), HuProfile.window(1200, 1760, 0f))
        assertEquals(HuProfile.Companion.Box(300, 0, 800, 800), HuProfile.window(1400, 800, 1f))
    }

    @Test fun landscapeFrameSitsAtTheTopOfTheENs1Window() {
        // 16:9 in a 1200x1200 window: the top band only, as in the car
        assertEquals(HuProfile.Companion.Box(0, 280, 1200, 675), HuProfile.picture(1200, 1760, 1280, 720, 1f))
        // AutoBridge's SQUARE_1080: the whole window
        assertEquals(HuProfile.Companion.Box(0, 280, 1200, 1200), HuProfile.picture(1200, 1760, 1080, 1080, 1f))
    }

    @Test fun withoutWindowThePictureIsCentred() {
        assertEquals(HuProfile.Companion.Box(0, 542, 1200, 675), HuProfile.picture(1200, 1760, 1280, 720, 0f))
        assertEquals(HuProfile.Companion.Box(0, 0, 1200, 1760), HuProfile.picture(1200, 1760, 1200, 1760, 0f))
    }
}
