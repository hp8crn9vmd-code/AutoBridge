package com.autobridge.app.launcher

/** Desktop wallpaper in the "Glass" style: none - as before (palette gradient), four built-in pictures (two festive ones - of the "Tree" and "New Year" presets) and a custom photo from a file. */
enum class WallpaperId(val key: String) {
    NONE("none"), HEADSWAP("headswap"), MOUNTAINS("mountains"), TREE("tree"), WINTER_ROAD("winter_road"), CUSTOM("custom");

    companion object {
        /** An unknown or empty value - no wallpaper. */
        fun restore(key: String?): WallpaperId = entries.firstOrNull { it.key == key } ?: NONE
    }
}

/** The pure part of wallpaper: setting bounds, blur in pixels, scale choice when reading pictures. */
object WallpaperLogic {
    const val BLUR_DEFAULT = 35
    const val DIM_DEFAULT = 30
    /** The custom photo file in filesDir; written by the phone ([WallpaperImport]), read by the launcher. */
    const val CUSTOM_FILE = "launcher_wallpaper.jpg"
    /** Width of the custom photo after import; built-in wallpapers are drawn at 2560. */
    const val IMPORT_MAX_W = 2560
    const val IMPORT_MAX_H = 4096

    fun clamp(v: Int): Int = v.coerceIn(0, 100)

    /** Blur 0..100 to screen pixels: 100 - 4.5% of the short side (about 32 px at 720p). */
    fun blurPx(blur: Int, minSidePx: Int): Float = clamp(blur) / 100f * 0.045f * minSidePx

    /** Larger by enough that the edges of the blurred picture do not glow (2 radii per side). */
    fun overscan(blurPx: Float, minSidePx: Int): Float = 1f + blurPx * 2f / minSidePx.coerceAtLeast(1)

    /** Dim 0..100 to the alpha of a black layer: 100 - 85%, so the picture does not vanish entirely. */
    fun dimAlpha(dim: Int): Float = clamp(dim) / 100f * 0.85f

    /**
     * A power of two for BitmapFactory.inSampleSize: the largest at which the picture is still no smaller
     * than the target on both sides (Crop needs to cover the whole screen).
     */
    fun sampleSize(srcW: Int, srcH: Int, targetW: Int, targetH: Int): Int {
        if (srcW <= 0 || srcH <= 0 || targetW <= 0 || targetH <= 0) return 1
        var s = 1
        while (srcW / (s * 2) >= targetW && srcH / (s * 2) >= targetH) s *= 2
        return s
    }

    /** How much to scale the photo down after reading: no wider than [IMPORT_MAX_W], no taller than [IMPORT_MAX_H]; no upscaling. */
    fun importScale(w: Int, h: Int): Float {
        if (w <= 0 || h <= 0) return 1f
        return minOf(1f, IMPORT_MAX_W.toFloat() / w, IMPORT_MAX_H.toFloat() / h)
    }
}
