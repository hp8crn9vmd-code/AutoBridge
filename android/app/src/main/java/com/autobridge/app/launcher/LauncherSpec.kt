package com.autobridge.app.launcher

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * AutoBridge Desktop launcher sizes in HU screen pixels (not dp: the virtual display has its own density).
 * Base and formulas - from the Teyes.dc.html mockup: [W, H, T touch target, G gap, M margin, F1 text, F2 secondary, F3 digits].
 */
class LauncherSpec(
    val w: Int, val h: Int, val t: Int, val g: Int, val m: Int, val f1: Int, val f2: Int, val f3: Int,
    /** The selected side panel size (the "Side panel" setting); the effective one is [rs]. */
    val railSize: RailSize = RailSize.NORMAL,
    /** 12 h clock ([LauncherPrefs.clock12h]): in the "Medium" rail adds AM/PM and changes the clock block height. */
    val twelveHour: Boolean = false,
) {
    val wide = w >= 1500
    /** A narrow ribbon like 1280x480: no bottom row, apps in a grid on the right. */
    val strip = w >= 1200 && h <= 500
    /** Vertical screen (h921, Tucson NX4): rail at the bottom, a tile column, settings as tabs at the top. */
    val portrait = h > w
    /** A 480-high screen (Mazda etc.): only there is the "Cropped" panel available. */
    val h480 = h <= 500
    private val k = t / 120.0

    /** Effective panel size: "Cropped" on a screen taller than 500 counts as "Small". */
    val rs = if (railSize == RailSize.CUT && !h480) RailSize.SMALL else railSize
    val fs = f2
    val g4 = r(g * 0.3)
    val g8 = r(g * 0.6)
    val b4 = max(3, r(4 * k))
    val b6 = max(4, r(8 * k))
    /** Margin at the right screen edge: in portrait there is no side rail, the margins on both sides are equal (G). */
    val padEnd = if (portrait) g else m
    /** Margin under the content: in portrait the bottom rail is under it. */
    val padBottom = if (portrait) g else m
    /** Ceiling of the rail button size. */
    private val rbCap = when (rs) {
        RailSize.NORMAL -> t
        RailSize.MEDIUM -> r(t * 0.8)
        RailSize.SMALL -> r(t * 0.62)
        RailSize.CUT -> r(t * 0.8)
    }
    val rail = when (rs) {
        RailSize.NORMAL -> r(t * 1.5)
        RailSize.MEDIUM -> r(t * 1.05)
        RailSize.SMALL, RailSize.CUT -> rbCap + 2 * max(4, r(g4 * 0.8))
    }
    /** Clock in the rail on one line ("Normal"). In portrait the clock is always on the left of the status line. */
    val clockInRail = rs == RailSize.NORMAL && !portrait
    /** Clock in the rail as a column: hours, gold dash, minutes ("Medium"). */
    val clockStacked = rs == RailSize.MEDIUM && !portrait
    /** No clock in the rail, the time is on the left of the status line ("Small", "Cropped", any in portrait). */
    val clockInStatus = rs == RailSize.SMALL || rs == RailSize.CUT || portrait
    val clockHr = r(f1 * 1.1)
    val sepW = r(clockHr * 0.5)
    val sepH = max(3, b4)
    val clockGap = max(4, g4)
    /** "Medium" at 12 h: "—PM—" in place of the dash (the owner 16.11). */
    val clockAmPm = clockStacked && twelveHour
    val amPmFs = r(clockHr * 0.45)
    /** Dashes beside AM/PM shorter than usual: the "—PM—" line must fit the rail width. */
    val amPmSepW = max(4, r(sepW * 0.6))
    /** "—PM—" on one line if it fits (2 monospace characters ~1.2 font size); otherwise a column: dash, PM, dash. */
    val amPmInline = 2 * amPmSepW + 2 * clockGap + r(amPmFs * 1.25) <= rail - 2 * g4
    /** "Normal" at 12 h: an AM/PM badge with a gold outline under the time (variant E, the owner 16.11). */
    val clockRailAmPm = clockInRail && twelveHour
    val railAmPmFs = r(f1 * 0.4)
    val amPmPillPadV = max(2, r(railAmPmFs * 0.15))
    val amPmPillPadH = max(4, r(railAmPmFs * 0.6))
    val amPmPillBorder = max(1, r(f1 * 0.04))
    val amPmPillH = railAmPmFs + 2 * amPmPillPadV + 2 * amPmPillBorder
    /** Height of the clock block in the rail. */
    val clockH = when {
        clockRailAmPm -> f1 + clockGap + amPmPillH
        clockInRail -> f1
        clockAmPm && amPmInline -> 2 * clockHr + max(sepH, amPmFs) + 2 * clockGap
        clockAmPm -> 2 * clockHr + amPmFs + 2 * sepH + 4 * clockGap
        clockStacked -> 2 * clockHr + sepH + 2 * clockGap
        else -> 0
    }
    val icBig = min(r(t * 0.6), r(rail * 0.6))
    val radius = r(t * 0.2)
    val ic = r(t * 0.44)
    /** Status line font: on the ribbon (1280x480) 20% smaller - T there is almost as on 720, and the line took a lot of height (the owner 08.11). */
    val statusFs = if (strip) r(f2 * 0.8) else f2
    /** Space between the status line and the home tiles: half as much on the ribbon. */
    val statusGap = if (strip) g4 else g8
    val statusH = r(statusFs * 1.3)
    /** A solid status line bar from the top of the screen: the line centered, 3/4 g8 of space above and below (mockup: 56 at T 96). */
    val statusBandH = statusH + g8 + g8 / 2
    /** Bottom row as one bar: navigation button, apps and phone of height T plus G of space above and below. */
    val bottomH = t + 2 * g
    /** Portrait bottom rail: buttons of rail size and a G gap under them (T + G = 116 at T 96). */
    val bottomRailH = rbCap + g
    /** The "−"/"+" volume group button in the bottom rail capsule: 0.92 of the rail button. */
    val volBtn = r(rbCap * 0.92)
    /** Navigation block at the bottom of the rail: in the bottom row of the same height as the row; the ribbon has no bottom row. In portrait - the bottom rail height. */
    val navH = if (portrait) bottomRailH else if (strip) r(t * 1.15) else bottomH
    /** 1:2 grid mirrored: the narrow column - music on top and phone below, the wide one - map and apps. */
    val narrow = r((w - rail - g - m - g) / 3.0)
    /** On the ribbon the artwork ends where the settings section column does (SettingsDims.catW = 290 at T 96), the owner 08.11. */
    val music = if (strip) r(t * 290 / 96.0) else narrow
    /** Small tile of the 2:1 and 1:2 layouts: a third, but no wider than 4.4T - on 1920x720 a third is too large. */
    val tileSmall = min(narrow, r(t * 4.4))
    /** The ribbon has no card, the width is needed only by the incoming-call overlay: 6T on wide screens, 5T - G on the rest. */
    val phone = if (portrait) r(t * 2.3) else if (!strip) narrow else if (wide) r(t * 6.0) else r(t * 5.0 - g)
    /** Portrait: the music card at full width (2.6T), square artwork with a G margin; the bottom row of apps and "Phone" (T + G). */
    val musicH = r(t * 2.6)
    val musicCover = musicH - 2 * g
    val bottomRowH = t + g
    val cover = r(t * 1.6)
    val tag = max(14, r(f2 * 0.6))
    val appIc = r(t * 0.9)
    val appSvg = r(t * 0.5)
    val appLbl = r(f2 * 0.85)

    // Rail: buttons of size T, but no larger than fits in height between the clock and the navigation block.
    // Back, Home, Settings, Card view; on the ribbon "Card view" is on the map.
    // In "Small" and "Cropped" the rail is narrow, "Card view" stays in it and on the ribbon.
    val cardViewInRail = !strip || clockInStatus
    val railButtons = if (clockInStatus) 4 else if (strip) 3 else 4
    private val railFree = h - navH - g - (g + g8) - clockH
    val rb = if (portrait) rbCap else max(1, min(rbCap, floor((railFree - railButtons * g4) / railButtons.toDouble()).toInt()))
    val ric = min(ic, r(rb * 0.5))
    // Glass rail ([RailStyle.GLASS]): a round navigation lens of diameter rb centered in the bottom tile row
    // (the same row of height navH the gold block had) and a line above it in the middle of the gap between rows.
    val lensCenterY = h - navH / 2
    val lensTop = lensCenterY - rb / 2
    val dividerY = h - navH - g / 2
    /** The "Back / Home / Recents" panel under the third-party launcher window: height as the round rail button (60-110 px per table). */
    val barH = rb
    val barIc = r(barH * 0.42)
    val logoIn = r(rb * 0.64)
    val backIc = min(r(ric * 1.35), r(rb * 0.66))
    // Glass player chip on the artwork (and the "Card view" button on the map on the ribbon)
    val pcB = r(t * 0.72)
    val pcIc = r(pcB * 0.5)
    val pcVk = r(pcIc * 0.8)
    /** App icon in a player chip slot: keeps the highlight ring of the selected slot. */
    val pcApp = r(pcB * 0.72)
    // Transport: pause T, the neighbors smaller, so there is a gap between them
    val tp = r(t * 0.78)
    val tpIc = r(ic * 0.85)
    val titleB = t + g8 + g4
    /** How many apps in the quick row (without the plus): a 2x3 grid on the ribbon, also 5 on wide screens (from 1500). */
    val quickApps = if (strip || wide) 5 else 4
    /** Narrow "Phone" card: name in the state color, time and counter below, one button. */
    val phoneCompact = portrait || phone - 2 * g - (if (wide) 2 * t + 2 * g else t + g) < 15 * f2 * 0.55

    private fun r(v: Double) = v.roundToInt()

    override fun equals(other: Any?) = other is LauncherSpec && w == other.w && h == other.h && t == other.t &&
        g == other.g && m == other.m && f1 == other.f1 && f2 == other.f2 && f3 == other.f3 && railSize == other.railSize &&
        twelveHour == other.twelveHour
    override fun hashCode() = listOf(w, h, t, g, m, f1, f2, f3, railSize, twelveHour).hashCode()
    override fun toString() = "LauncherSpec(${w}x$h T=$t rail=$railSize${if (twelveHour) " 12h" else ""})"
}

object LauncherSpecs {
    /** [W, H, T, G, M, F1, F2, F3], like RES in the mockup. */
    val TABLE: List<IntArray> = listOf(
        intArrayOf(1920, 720, 90, 21, 29, 34, 28, 42),
        intArrayOf(2240, 976, 110, 25, 35, 42, 35, 52),
        intArrayOf(1920, 1080, 100, 23, 32, 38, 31, 47),
        intArrayOf(1920, 640, 86, 20, 28, 32, 27, 40),
        intArrayOf(1728, 648, 86, 20, 28, 32, 27, 40),
        intArrayOf(1280, 720, 96, 20, 28, 36, 30, 44),
        intArrayOf(1280, 640, 85, 20, 28, 32, 27, 40),
        intArrayOf(1280, 480, 92, 21, 31, 35, 29, 43),
        intArrayOf(1024, 600, 74, 17, 22, 27, 22, 34),
        intArrayOf(800, 480, 62, 14, 18, 23, 19, 29),
    )

    /**
     * Vertical screens (h > w), the same columns. A separate list: the horizontal choice by aspect ratio does not depend on them,
     * and the [TABLE] tests check only horizontal.
     */
    val PORTRAIT_TABLE: List<IntArray> = listOf(
        intArrayOf(960, 1152, 96, 20, 28, 36, 30, 44),
        intArrayOf(720, 1280, 80, 18, 24, 30, 26, 38),
    )

    /** An exact table row or the nearest by height and aspect ratio, scaled linearly. */
    fun forSize(width: Int, height: Int, railSize: RailSize = RailSize.NORMAL, twelveHour: Boolean = false): LauncherSpec {
        val w = max(1, width)
        val h = max(1, height)
        val table = if (h > w) PORTRAIT_TABLE else TABLE
        table.firstOrNull { it[0] == w && it[1] == h }?.let { return of(it, 1.0, railSize = railSize, twelveHour = twelveHour) }
        val aspect = w.toDouble() / h
        val near = table.minBy { row ->
            abs(ln(h.toDouble() / row[1])) + abs(ln(aspect / (row[0].toDouble() / row[1])))
        }
        // linearly by the smaller of the ratios, so the layout is guaranteed to fit
        val k = min(w.toDouble() / near[0], h.toDouble() / near[1])
        return of(near, k, w, h, railSize, twelveHour)
    }

    private fun of(row: IntArray, k: Double, w: Int = row[0], h: Int = row[1], railSize: RailSize = RailSize.NORMAL,
                   twelveHour: Boolean = false): LauncherSpec {
        fun s(i: Int) = if (k == 1.0) row[i] else max(1, (row[i] * k).roundToInt())
        return LauncherSpec(w, h, s(2), s(3), s(4), s(5), s(6), s(7), railSize, twelveHour)
    }
}
