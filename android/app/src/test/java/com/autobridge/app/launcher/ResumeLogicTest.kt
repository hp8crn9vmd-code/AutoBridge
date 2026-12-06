package com.autobridge.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResumeLogicTest {
    private val maps = AppRef("com.maps", "com.maps.Main")
    private val music = AppRef("com.music", "com.music.Main")
    private val apps = setOf(maps.key, music.key)
    private val t0 = 1_000_000_000L

    @Test fun encodesOnlyResumableAreas() {
        assertEquals("nav", ResumeLogic.encode(Area.Navigator))
        assertEquals("app:com.music/com.music.Main", ResumeLogic.encode(Area.App(music)))
        assertNull(ResumeLogic.encode(Area.Home))
        assertNull(ResumeLogic.encode(Area.Settings))
        assertNull(ResumeLogic.encode(Area.AllApps))
    }

    @Test fun shortBreakResumesApp() {
        val saved = ResumeLogic.encode(Area.App(music))
        assertEquals(Area.App(music), ResumeLogic.decide(saved, t0, t0 + 60_000, "com.maps", apps))
    }

    @Test fun shortBreakResumesNavigator() {
        assertEquals(Area.Navigator, ResumeLogic.decide("nav", t0, t0 + 5_000, "com.maps", apps))
    }

    @Test fun longBreakGoesHome() {
        assertNull(ResumeLogic.decide("nav", t0, t0 + ResumeLogic.MAX_GAP_MS + 1, "com.maps", apps))
        assertEquals(Area.Navigator, ResumeLogic.decide("nav", t0, t0 + ResumeLogic.MAX_GAP_MS, "com.maps", apps))
    }

    @Test fun clockBackwardsOrNoStampGoesHome() {
        assertNull(ResumeLogic.decide("nav", t0, t0 - 1, "com.maps", apps))
        assertNull(ResumeLogic.decide("nav", 0L, t0, "com.maps", apps))
        assertNull(ResumeLogic.decide(null, t0, t0, "com.maps", apps))
    }

    @Test fun removedAppOrNavigatorGoesHome() {
        val gone = ResumeLogic.encode(Area.App(AppRef("com.gone", "com.gone.Main")))
        assertNull(ResumeLogic.decide(gone, t0, t0 + 1, "com.maps", apps))
        assertNull(ResumeLogic.decide("nav", t0, t0 + 1, null, apps))
        assertNull(ResumeLogic.decide("nav", t0, t0 + 1, "com.other", apps))
    }

    @Test fun navigatorPackageOpensItsOwnWindow() {
        val saved = ResumeLogic.encode(Area.App(maps))
        assertEquals(Area.Navigator, ResumeLogic.decide(saved, t0, t0 + 1, "com.maps", apps))
    }

    @Test fun garbageIsIgnored() {
        assertNull(ResumeLogic.decide("app:broken", t0, t0 + 1, "com.maps", apps))
        assertNull(ResumeLogic.decide("weird", t0, t0 + 1, "com.maps", apps))
    }
}
