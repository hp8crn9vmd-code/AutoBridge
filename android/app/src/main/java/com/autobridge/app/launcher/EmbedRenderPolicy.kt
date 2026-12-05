package com.autobridge.app.launcher

import com.autobridge.app.dex.EmbeddedDisplayPolicy
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Geometry of the window's child display (ADR 0050). At the low density of the HU desktop (160–200 DPI) the Yandex map
 * in a window is coarse: a huge yellow arrow and icons, few labels, small coverage. For maps the buffer and density
 * grow by the same factor up to 400 DPI: dp buttons stay the same size, the map looks like on the phone; TextureView shrinks the buffer into the window.
 */
object EmbedRenderPolicy {
    val MAP_PACKAGES = setOf("ru.yandex.yandexnavi", "ru.yandex.yandexmaps")
    const val MAP_DPI = 400
    /** Half of the host's total pixel budget: two map windows fit together. */
    const val TILE_PIXELS = EmbeddedDisplayPolicy.MAX_TOTAL_PIXELS / 2

    /**
     * Short side of an app window in dp (ADR 0051). From 600 dp Android 16+ ignores an app's hard portrait,
     * and apps switch to a tablet layout; 10 dp margin for rounding.
     */
    const val WIDE_DP = 610
    const val MIN_DPI = 96

    data class Geometry(val width: Int, val height: Int, val density: Int)

    /**
     * Window density at which its short side is not narrower than [WIDE_DP]; only downward from the desktop density [dpi].
     * Computed from the window size, not the desktop: a 761×501 tile is the same on a 720p and a 1080p desktop (h1264).
     * A window lower than 366 px is already below the threshold even at [MIN_DPI] - a portrait app will stay a column there.
     */
    fun wideDensity(width: Int, height: Int, dpi: Int): Int =
        min(dpi, max(MIN_DPI, floor(160.0 * min(width, height) / WIDE_DP).toInt()))

    /**
     * Navigators (ADR 0055): not portrait, they do not need the 600 dp rule - with it Google Maps in a tile dropped to 96 DPI
     * and everything on the map was tiny. They get desktop density × the "Map scale" step ([WINDOW_STEPS]).
     */
    val NAV_PACKAGES = (NavigatorPick.KNOWN + NavigatorPick.KNOWN_ZH).toSet()

    /**
     * "Map scale" multipliers of the navigator window relative to the desktop density, the indexes are the same as the steps of our Car App host
     * ([com.autobridge.app.carapp.CarConfigMath.STEPS]): Smaller / Auto / Larger / Even larger.
     * On a 720p desktop (200 DPI) - 120 / 150 / 200 / 240: "Auto" is below the desktop, ×1 was too large for the owner on the stand 21.11.
     */
    val WINDOW_STEPS = floatArrayOf(0.6f, 0.75f, 1f, 1.2f)
    const val AUTO_STEP = 1

    fun windowStep(i: Int): Float = WINDOW_STEPS[i.coerceIn(0, WINDOW_STEPS.size - 1)]

    private fun stepped(dpi: Int, step: Int): Int = scaled(dpi, windowStep(step))

    /** For Yandex Maps "Auto" is as before (ADR 0050), the steps are the same ratios from it as for the others. */
    private fun yandexStepped(dpi: Int, step: Int): Int = scaled(dpi, windowStep(step) / windowStep(AUTO_STEP))

    private fun scaled(dpi: Int, k: Float): Int = (dpi * k).roundToInt().coerceIn(MIN_DPI, EmbeddedDisplayPolicy.MAX_DENSITY)

    /**
     * [wide] = false - assistant window: a pill over the screen, it gets the desktop density.
     * [step] - the "Map scale" step of navigator [pkg], irrelevant for other windows.
     */
    fun geometry(pkg: String?, width: Int, height: Int, dpi: Int, wide: Boolean = true, step: Int = AUTO_STEP): Geometry {
        if (width <= 0 || height <= 0 || dpi <= 0) return Geometry(width, height, dpi)
        if (pkg in NAV_PACKAGES && pkg !in MAP_PACKAGES) return Geometry(width, height, stepped(dpi, step))
        if (pkg !in MAP_PACKAGES) return Geometry(width, height, if (wide) wideDensity(width, height, dpi) else dpi)
        val plain = Geometry(width, height, yandexStepped(dpi, step)) // maps are not portrait, their density only goes up
        val scale = minOf(
            MAP_DPI.toDouble() / dpi,
            EmbeddedDisplayPolicy.MAX_WIDTH.toDouble() / width,
            EmbeddedDisplayPolicy.MAX_HEIGHT.toDouble() / height,
            EmbeddedDisplayPolicy.MAX_DENSITY.toDouble() / dpi,
            sqrt(TILE_PIXELS.toDouble() / (width.toLong() * height)),
        )
        if (scale <= 1.0) return plain
        // the buffer grows scale times, the density also by the step: the map stays the same, buttons and labels larger/smaller
        return Geometry(floor(width * scale).toInt(), floor(height * scale).toInt(),
            yandexStepped(min(EmbeddedDisplayPolicy.MAX_DENSITY, max(dpi, (dpi * scale).roundToInt())), step))
    }
}
