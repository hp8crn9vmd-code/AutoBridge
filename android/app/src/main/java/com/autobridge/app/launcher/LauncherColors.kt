package com.autobridge.app.launcher

import androidx.compose.ui.graphics.Color

/**
 * Custom colors ("View › Colors"): accent hue, background hue and background saturation, separately for the night and day palettes.
 * Default values give exactly the current [Palettes.DARK] and [Palettes.LIGHT] (hand-picked), the rest is computed.
 */
data class ColorSet(val accentHue: Int, val bgHue: Int, val bgSat: Int) {
    fun encode(): String = "$accentHue,$bgHue,$bgSat"

    companion object {
        /** AutoBridge glass: light-blue accent 199°, dark-blue background 215° ([Palettes.DARK]). */
        val NIGHT = ColorSet(199, 215, 80)
        /** Light gold: accent 46°, cream background 44°. */
        val DAY = ColorSet(46, 44, 100)

        /**
         * Hue outside the circle: the slider track tail after 360° - "no color". The background is pure black at night, white in the day;
         * the accent the other way round (white at night, black in the day) so it does not merge with the background. A user request about black, 09.11.
         */
        const val HUE_NEUTRAL = 400

        fun neutral(hue: Int) = hue > 360

        fun decode(s: String?, fallback: ColorSet): ColorSet {
            val p = s?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return fallback
            if (p.size != 3) return fallback
            return ColorSet(p[0].coerceIn(0, HUE_NEUTRAL), p[1].coerceIn(0, HUE_NEUTRAL), p[2].coerceIn(0, 100))
        }
    }
}

object LauncherColors {
    private fun hsl(h: Int, s: Float, l: Float, a: Float = 1f): Color =
        Color.hsl((h % 360).toFloat().coerceIn(0f, 359.9f), (s / 100f).coerceIn(0f, 1f), (l / 100f).coerceIn(0f, 1f), a)

    /** Accent: saturation 65%, lightness 52% at night (gold #D4AF37) and 45% in the day - darker on a light background. */
    fun accent(light: Boolean, hue: Int): Color =
        if (ColorSet.neutral(hue)) hsl(0, 0f, if (light) 12f else 94f) else hsl(hue, 65f, if (light) 45f else 52f)

    /** Palette for a preset; the default preset is the hand-made palette without recomputation. */
    fun palette(light: Boolean, set: ColorSet): LauncherPalette = when {
        !light && set == ColorSet.NIGHT -> Palettes.DARK
        light && set == ColorSet.DAY -> Palettes.LIGHT
        light -> day(set)
        else -> night(set)
    }

    private fun night(c: ColorSet): LauncherPalette {
        val b = c.bgHue
        val k = c.bgSat / 100f
        val black = ColorSet.neutral(b)
        fun bg(s: Float, l: Float, a: Float = 1f) = if (black) hsl(0, 0f, l, a) else hsl(b, s * k, l, a)
        // black background - solid, without gradient and accent glow (OLED)
        val solid = Color.Black
        return LauncherPalette(
            light = false,
            bgStops = if (black) listOf(0f to solid, 1f to solid)
            else listOf(0f to bg(40f, 6f), 0.42f to bg(34f, 10f), 0.70f to bg(26f, 14f), 1f to bg(30f, 10f)),
            glowLeft = if (black) 0f else 0.24f, glowRight = if (black) 0f else 0.13f,
            fg = bg(20f, 96f), fg2 = bg(45f, 86f), fg3 = bg(34f, 76f),
            surf = bg(60f, 85f, 0.07f), btn2 = bg(60f, 85f, 0.12f), pressed = bg(60f, 85f, 0.20f),
            btnSet = bg(60f, 85f, 0.10f), railFg = bg(20f, 96f),
            missed = Color(0xFFFFB4A9), backOff = bg(15f, 44f), tagBg = bg(30f, 7f, 0.6f), mapBg = bg(25f, 12f),
            bgSolid = if (black) solid else bg(25f, 14f), mini = bg(30f, 7f),
            bar = bg(22f, 13f), sep = Color(1f, 1f, 1f, 0.08f),
            accent = accent(false, c.accentHue),
        )
    }

    /** In the day surfaces and buttons are tinted with the accent: otherwise on a light background the accent is visible only on the navigation button. */
    private fun day(c: ColorSet): LauncherPalette {
        val b = c.bgHue
        val k = c.bgSat / 100f
        val white = ColorSet.neutral(b)
        fun bg(s: Float, l: Float, a: Float = 1f) = if (white) hsl(0, 0f, l, a) else hsl(b, s * k, l, a)
        fun tint(a: Float) = if (ColorSet.neutral(c.accentHue)) hsl(0, 0f, 20f, a) else hsl(c.accentHue, 55f, 30f, a)
        // white background - solid, without gradient and glow
        val solid = Color.White
        return LauncherPalette(
            light = true,
            bgStops = if (white) listOf(0f to solid, 1f to solid)
            else listOf(0f to bg(60f, 95f), 0.5f to bg(52f, 91f), 1f to bg(45f, 86f)),
            glowLeft = if (white) 0f else 0.45f, glowRight = if (white) 0f else 0.25f,
            fg = bg(22f, 23f), fg2 = bg(17f, 30f), fg3 = bg(14f, 38f),
            surf = tint(0.10f), btn2 = tint(0.15f), pressed = tint(0.22f),
            btnSet = tint(0.15f), railFg = bg(17f, 30f),
            missed = Color(0xFFB3361F), backOff = bg(12f, 60f), tagBg = Color(1f, 1f, 1f, 0.88f), mapBg = bg(25f, 92f),
            bgSolid = if (white) solid else bg(52f, 91f), mini = if (white) solid else bg(60f, 95f),
            bar = bg(40f, 86f), sep = tint(0.14f),
            accent = accent(true, c.accentHue),
        )
    }
}
