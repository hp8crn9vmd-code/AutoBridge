package com.autobridge.app.launcher


/** A ready color set "View › Colors › Presets" (ADR 0063); [garland] - turn on the garland when selected. */
data class ColorPreset(val id: String, val night: ColorSet, val day: ColorSet, val garland: Boolean, val wallpaper: WallpaperId? = null) {
    fun set(day: Boolean) = if (day) this.day else night

    companion object {
        val DEFAULT = ColorPreset("default", ColorSet.NIGHT, ColorSet.DAY, false)
        /** Christmas tree: dark green background, gold accent. In daytime - light greenish. */
        val TREE = ColorPreset("tree", ColorSet(46, 152, 70), ColorSet(46, 152, 60), true, WallpaperId.TREE)
        /** New Year: dark burgundy background, green accent (the owner). */
        val NEW_YEAR = ColorPreset("new_year", ColorSet(0, 350, 85), ColorSet(0, 350, 70), true, WallpaperId.WINTER_ROAD)
        val ALL = listOf(DEFAULT, TREE, NEW_YEAR)
        const val NONE_ID = "none"
    }
}
