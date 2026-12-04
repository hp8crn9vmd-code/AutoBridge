package com.autobridge.app.launcher

import kotlin.math.max
import kotlin.math.min

/** Размеры дока (ADR 0098): шесть вкладок и круг микрофона по центру, не шире ~85% экрана. */
object AppDockLogic {
    const val AUTO_HIDE_MS = 6_000L
    const val TABS = 6

    class Geometry(val tabW: Int, val tabH: Int, val gap: Int, val pad: Int, val icon: Int, val label: Int, val bottom: Int,
                   val handleW: Int, val handleH: Int, val handleTouch: Int) {
        /** Ширина дока вместе с кругом микрофона. */
        val width: Int get() = TABS * tabW + (TABS - 1) * gap + 2 * pad + 2 * gap + tabH + 2 * pad
    }

    fun geometry(w: Int, h: Int, t: Int): Geometry {
        val short = min(w, h)
        // вкладка ~ как в iPhone: шире, чем выше; всё вместе с микрофоном - не больше 85% ширины
        var tabW = min(t * 13 / 10, short * 12 / 100)
        while (tabW > 40) {
            val g = make(tabW, short, h)
            if (g.width <= w * 85 / 100) return g
            tabW -= 4
        }
        return make(max(40, tabW), short, h)
    }

    private fun make(tabW: Int, short: Int, h: Int): Geometry {
        val tabH = tabW * 3 / 4
        val gap = max(2, tabW / 18)
        val pad = max(4, tabW / 14)
        return Geometry(tabW, tabH, gap, pad, icon = tabH * 2 / 5, label = max(10, tabH / 6), bottom = max(8, h / 40),
            handleW = short * 18 / 100, handleH = max(4, short / 160), handleTouch = max(24, short / 16))
    }
}
