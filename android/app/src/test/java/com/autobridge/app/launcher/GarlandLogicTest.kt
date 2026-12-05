package com.autobridge.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GarlandLogicTest {
    @Test fun presetsMatchDefaults() {
        assertEquals(ColorSet.NIGHT, ColorPreset.DEFAULT.night)
        assertEquals(ColorSet.DAY, ColorPreset.DEFAULT.day)
        assertTrue(!ColorPreset.DEFAULT.garland && ColorPreset.TREE.garland && ColorPreset.NEW_YEAR.garland)
        assertEquals(ColorSet(46, 152, 70), ColorPreset.TREE.night)
        assertEquals(ColorSet(0, 350, 85), ColorPreset.NEW_YEAR.night)
    }

    @Test fun festivePresetsCarryTheirWallpapers() {
        assertEquals(WallpaperId.TREE, ColorPreset.TREE.wallpaper)
        assertEquals(WallpaperId.WINTER_ROAD, ColorPreset.NEW_YEAR.wallpaper)
        assertEquals(null, ColorPreset.DEFAULT.wallpaper)
        assertTrue(ColorPreset.ALL.none { it.id == ColorPreset.NONE_ID })
    }
}
