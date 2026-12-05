package com.autobridge.app.launcher

import androidx.compose.ui.geometry.Rect
import kotlin.math.max
import kotlin.math.min

/** Размеры дока и раскладка «два окна» (ADR 0101). Чистая логика. */
object AppDockLogic {
    /** Иконок приложений: «Телефон», «Карты» и четыре на выбор. */
    const val APPS = 6
    /** Кнопок за чертой: «два окна» и микрофон. */
    const val EXTRAS = 2

    class Geometry(val icon: Int, val gap: Int, val pad: Int, val dot: Int, val radius: Int, val margin: Int) {
        /** Высота самого дока и полосы под него (с отступами сверху и снизу). */
        val dockH: Int get() = pad + icon + dot + pad
        val stripH: Int get() = dockH + 2 * margin
        /** Ширина дока со всеми кнопками и чертой. */
        val width: Int get() = 2 * pad + (APPS + EXTRAS) * icon + (APPS + EXTRAS) * gap + gap
    }

    fun geometry(w: Int, h: Int, t: Int): Geometry {
        val short = min(w, h)
        var icon = min(short * 11 / 100, t * 9 / 10)
        while (true) {
            val g = make(icon, short)
            if (g.width <= w * 92 / 100 || icon <= 28) return g
            icon -= 2
        }
    }

    private fun make(icon: Int, short: Int) = Geometry(icon = icon, gap = max(6, icon * 28 / 100), pad = max(6, icon * 18 / 100),
        dot = max(5, icon * 14 / 100), radius = max(10, icon * 42 / 100), margin = max(6, short / 70))

    /**
     * Два окна (ADR 0102): на широкой области карта слева и приложение справа, на высокой (портретный ГУ, e:NS1)
     * карта сверху и приложение снизу - иначе обе половины узкие. Между ними щель [gapPx].
     */
    fun split(area: Rect, gapPx: Float, mapShare: Float = 0.5f): Pair<Rect, Rect> {
        if (stacked(area)) {
            val mid = area.top + area.height * mapShare
            return Rect(area.left, area.top, area.right, mid - gapPx / 2) to Rect(area.left, mid + gapPx / 2, area.right, area.bottom)
        }
        val mid = area.left + area.width * mapShare
        return Rect(area.left, area.top, mid - gapPx / 2, area.bottom) to Rect(mid + gapPx / 2, area.top, area.right, area.bottom)
    }

    /** Область выше, чем шире: окна друг над другом. */
    fun stacked(area: Rect): Boolean = area.height > area.width
}
