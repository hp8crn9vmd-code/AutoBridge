package com.autobridge.app.aa

import com.autobridge.app.R
import java.util.Locale

/** Source frame rectangle in fractions (u right, v up: v=1 is the top line of the frame; this matters for an asymmetric crop). */
data class VideoCrop(val u0: Float, val v0: Float, val u1: Float, val v1: Float) {
    val isNone: Boolean get() = this == NONE

    companion object {
        val NONE = VideoCrop(0f, 0f, 1f, 1f)
    }
}

/**
 * Video geometry: the single source of truth for AA (SDR), the CarLife output (INIT_DONE, encoder), crop and touch.
 * Taken once per connection (AaBridgeCore.videoMode) and used from there everywhere, prefs are not read.
 * Implemented by the [VideoMode] preset and the user-defined [CustomVideoMode].
 */
interface VideoGeometry {
    /** AA resolution in the SDR (a string like "1920x1080"). */
    val aaResolution: String
    val aaW: Int
    val aaH: Int
    /** margin_width / margin_height fields in the SDR VideoConfiguration (total, split in half between the edges). */
    val marginW: Int
    val marginH: Int
    val density: Int
    /** Frame size that goes to the HU (INIT_DONE and the encoder). */
    val outW: Int
    val outH: Int
    val bitrate: Int

    /** A short label for logs: the enum name or "custom 2240x976". */
    val label: String

    /** Transcoder crop: the central strip without margins (AA draws its UI only inside them). */
    val crop: VideoCrop
        get() = if (marginW == 0 && marginH == 0) VideoCrop.NONE
        else VideoCrop(marginW / 2f / aaW, marginH / 2f / aaH, 1f - marginW / 2f / aaW, 1f - marginH / 2f / aaH)

    /**
     * Transcoder crop for the given AA margin layout. With the SPS crop (h529) the margins go right and down, the UI
     * is in the top-left corner; if transcoding was forced on (Mobis, Pioneer), the central strip
     * [crop] would cut off the top of the UI and leave a black margin at the bottom (h521). v in GL grows upward: the top lines of the frame
     * are v from marginH/aaH to 1 (h242test6 with v 0..0.667 cut out the bottom part).
     */
    fun cropFor(marginsAtBottom: Boolean): VideoCrop =
        if (!marginsAtBottom || crop.isNone) crop else VideoCrop(0f, marginH.toFloat() / aaH, 1f - marginW.toFloat() / aaW, 1f)

    /** Crop by the transcoder: in passthrough WIDE is available only via the SPS crop ([spsCropable]). */
    val needsTranscode: Boolean get() = !crop.isNone

    /**
     * Margins can be cut in passthrough by editing the SPS (h529): the UI area is 1:1 with the HU frame, no scaling,
     * and half of each margin is a multiple of the 4:2:0 crop unit (2 px).
     */
    val spsCropable: Boolean
        get() = !crop.isNone && outW == aaW - marginW && outH == aaH - marginH && (marginW / 2) % 2 == 0 && (marginH / 2) % 2 == 0

    /** The geometry actually applied for the given transcoding switch: in passthrough the crop is only by the SPS crop (h529). */
    fun effective(transcode: Boolean): VideoGeometry =
        if (!transcode && needsTranscode && !spsCropable) VideoMode.R720 else this

    /** Output label for the UI: "1280×720". */
    val outLabel: String get() = "${outW}×$outH"

    /**
     * HU touch coordinates (frame outW×outH) -> AA coordinates. The only place for this mapping.
     * With margins AA expects touches in the coordinates of the UI area (without margins), not the whole frame:
     * a shift by margin/2 missed by 120 px downward (Desay G6S, log 2026-10-10). So no shift, only a clamp into the area.
     * If the UI area is scaled into the HU frame (WIDE_976: 1920×836 -> 2240×976), coordinates are scaled proportionally.
     * Without margins - 1:1 as is, no clamp.
     */
    fun mapTouch(x: Int, y: Int): Pair<Int, Int> {
        if (marginW == 0 && marginH == 0) return x to y
        val cw = aaW - marginW
        val ch = aaH - marginH
        val sx = if (cw == outW) x else (x.toLong() * cw / outW).toInt()
        val sy = if (ch == outH) y else (y.toLong() * ch / outH).toInt()
        return sx.coerceIn(0, cw - 1) to sy.coerceIn(0, ch - 1)
    }

    /** The density that goes into the SDR: manual from settings or the mode's own (AaDensity.AUTO). Does not affect crop or touch. */
    fun densityFor(densityOverride: Int): Int = if (densityOverride == AaDensity.AUTO) density else densityOverride

    /** A string for the log. */
    fun describe(densityOverride: Int = AaDensity.AUTO): String
}

/** Video resolution - a preset. */
enum class VideoMode(
    val titleRes: Int,
    val subRes: Int,
    override val aaResolution: String,
    override val marginW: Int,
    override val marginH: Int,
    override val density: Int,
    override val outW: Int,
    override val outH: Int,
    override val bitrate: Int,
) : VideoGeometry {
    R800(R.string.video_r800_title, R.string.video_r800_sub, "800x480", 0, 0, 120, 800, 480, 4_000_000),
    /** 1024×600 - a common resolution of Chinese HUs (Pioneer RM56E8B, h277): the 1024×600 center is cut from the 1280×720 AA frame, 1:1. */
    R1024(R.string.video_r1024_title, R.string.video_r1024_sub, "1280x720", 256, 120, 160, 1024, 600, 2_000_000),
    R720(R.string.video_r720_title, R.string.video_r720_sub, "1280x720", 0, 0, 160, 1280, 720, 4_000_000),
    R1080(R.string.video_r1080_title, R.string.video_r1080_sub, "1920x1080", 0, 0, 240, 1920, 1080, 8_000_000),
    WIDE(R.string.video_wide_title, R.string.video_wide_sub, "1280x720", 0, 240, 160, 1280, 480, 4_000_000),
    /** 1728×648 - the native screen of Desay SV G6S (Mazda): the center is cut from the 1920×1080 AA frame, margins on both axes. */
    WIDE_MID(R.string.video_wide_mid_title, R.string.video_wide_mid_sub, "1920x1080", 192, 432, 160, 1728, 648, 5_000_000),
    WIDE_HD(R.string.video_wide_hd_title, R.string.video_wide_hd_sub, "1920x1080", 0, 360, 160, 1920, 720, 6_000_000),
    /** 1920×640 - the Citroen C5 X screen (the HU asks for 1920×640, h269): the central 1920×640 strip is cut from the 1920×1080 AA frame. */
    WIDE_640(R.string.video_wide_640_title, R.string.video_wide_640_sub, "1920x1080", 0, 440, 160, 1920, 640, 6_000_000),
    /** 1280×640 - the Skoda Octavia A8 Pro screen (the SKODA CNS3 HU asks for 1280×640, h292): the central 1280×640 strip is cut from the 1280×720 AA frame, 1:1. */
    WIDE_2_1(R.string.video_wide_2_1_title, R.string.video_wide_2_1_sub, "1280x720", 0, 80, 160, 1280, 640, 4_000_000),
    /** 2240×976 - the CarLife window on VW CNS3 (Tiguan L Pro, 2240×1260 screen with the stock HU's bars): the central 1920×836 strip is cut from the 1920×1080 AA frame and scaled ×1.167. */
    WIDE_976(R.string.video_wide_976_title, R.string.video_wide_976_sub, "1920x1080", 0, 244, 160, 2240, 976, 8_000_000),
    /**
     * 1920×836 - a VW BT 1420 window (2240×976) of the same aspect but without scaling (h529, a tester): the 1920×836 strip is cut
     * one to one from the 1920×1080 AA frame, suitable for the SPS crop; the HU itself stretches it to the 2240×976 window. Not shown in the UI
     * as a separate row: it is WIDE_976 in passthrough ([effective]).
     */
    WIDE_836(R.string.video_wide_836_title, R.string.video_wide_836_sub, "1920x1080", 0, 244, 160, 1920, 836, 6_000_000),
    /** 960×1280 - the whole 3:4 portrait screen (Hyundai Tucson NX4c with climate on top, h670): the 960×1280 center is cut from the 1080×1920 portrait AA frame, 1:1. */
    PORTRAIT_960(R.string.video_portrait_960_title, R.string.video_portrait_960_sub, "1080x1920", 120, 640, 160, 960, 1280, 6_000_000),
    /** 960×1152 - the Tucson NX4c screen without the climate strip (1280 - 130, rounded to a multiple of 16; h670 - no stretching): the 960×1152 center of 1080×1920, 1:1. */
    PORTRAIT_1152(R.string.video_portrait_1152_title, R.string.video_portrait_1152_sub, "1080x1920", 120, 768, 160, 960, 1152, 6_000_000),
    /**
     * 1080×1080 - the CarLife window of the Honda e:NS1 (Alpine 31AA/31BA HU, portrait screen: a status bar at the top, BACK/HOME and
     * climate at the bottom; the area between them is almost square in the photo). A 16:9 frame took only its top strip (ADR 0105).
     * The 1080×1080 center of the 1920×1080 AA frame, 1:1, suitable for the SPS crop: works without transcoding too.
     */
    SQUARE_1080(R.string.video_square_1080_title, R.string.video_square_1080_sub, "1920x1080", 840, 0, 160, 1080, 1080, 6_000_000);

    override val aaW: Int = aaResolution.substringBefore('x').toInt()
    override val aaH: Int = aaResolution.substringAfter('x').toInt()
    override val label: String get() = name

    /**
     * The mode actually applied for the given transcoding switch. WIDE_976 scales the area
     * and cannot be cut by the SPS crop: in passthrough WIDE_836 is used instead, the HU itself stretches it to the 2240×976 window (h529).
     */
    override fun effective(transcode: Boolean): VideoMode = when {
        transcode -> this
        this == WIDE_976 -> WIDE_836
        needsTranscode && !spsCropable -> R720
        else -> this
    }

    /**
     * A string for the log: "видео-режим WIDE: AA 1280x720 margins 0x240 density 160, CarLife 1280x480, кроп v 0.167..0.833".
     * With manual DPI: "density 200 (вручную, авто 160)".
     */
    override fun describe(densityOverride: Int): String {
        fun f(v: Float) = String.format(Locale.US, "%.3f", v)
        val cropText = if (crop.isNone) "без кропа" else buildString {
            append("кроп")
            if (crop.u0 != 0f) append(" u ${f(crop.u0)}..${f(crop.u1)}")
            if (crop.v0 != 0f) append(" v ${f(crop.v0)}..${f(crop.v1)}")
        }
        val dens = if (densityOverride == AaDensity.AUTO) "$density" else "$densityOverride (вручную, авто $density)"
        return "видео-режим $name: AA $aaResolution margins ${marginW}x$marginH density $dens, CarLife ${outW}x$outH, $cropText"
    }

    companion object {
        val DEFAULT = R720

        /** By name from prefs; unknown/empty = default. */
        fun parse(key: String?): VideoMode = values().firstOrNull { it.name == key } ?: DEFAULT
    }
}

/** The reason a size is not accepted for [CustomVideoMode]. */
enum class CustomResError { WIDTH_RANGE, HEIGHT_RANGE, ODD }

/**
 * Custom resolution (developer section): an outW×outH frame for the HU, built as in the WIDE modes:
 * an AA backing (800x480, 1280x720 or 1920x1080) + margins + center crop and scaling in the transcoder.
 * The smallest backing the frame fits into entirely = margins, scale 1:1. Wider than 1920 - the aspect is fitted into 1920x1080
 * and the area is stretched to the frame (like WIDE_976). Transcoding only. All fields except outW/outH are computed,
 * so comparison by value (data class) covers the whole geometry.
 * The constructor does not check the range (this is how old presets like 1024x600 are reproduced); for user input - [from].
 */
data class CustomVideoMode(override val outW: Int, override val outH: Int) : VideoGeometry {
    private val plate: Pair<Int, Int> = plateFor(outW, outH)
    private val area: Pair<Int, Int> = areaFor(outW, outH, plate)

    override val aaW: Int get() = plate.first
    override val aaH: Int get() = plate.second
    override val aaResolution: String get() = "${aaW}x$aaH"
    override val marginW: Int get() = plate.first - area.first
    override val marginH: Int get() = plate.second - area.second
    override val density: Int get() = DENSITY
    override val label: String get() = "custom ${outW}x$outH"

    /** Size of the AA UI area (the backing without margins) that is scaled into the frame. */
    val areaW: Int get() = area.first
    val areaH: Int get() = area.second

    /** The bitrate grows with the frame area: 4 Mbit/s at 1280x720, within 2..8 Mbit/s. */
    override val bitrate: Int
        get() = (BASE_BITRATE.toLong() * outW * outH / (1280L * 720L)).coerceIn(MIN_BITRATE.toLong(), MAX_BITRATE.toLong()).toInt()

    /** Scale of the area to the frame: 1.0 = 1:1. */
    val scale: Double get() = maxOf(outW.toDouble() / areaW, outH.toDouble() / areaH)

    /** Without transcoding a custom size is unavailable, even without margins (1280x720): only the transcoder builds the frame. */
    override val needsTranscode: Boolean get() = true

    override fun describe(densityOverride: Int): String {
        val dens = densityFor(densityOverride)
        val mbps = bitrate / 1_000_000.0
        val rate = if (bitrate % 1_000_000 == 0) "${bitrate / 1_000_000}M" else String.format(Locale.US, "%.1fM", mbps)
        return "custom ${outW}x$outH ← AA $aaResolution поля ${marginW}x$marginH ×${String.format(Locale.US, "%.3f", scale)} dpi $dens $rate"
    }

    companion object {
        const val MIN_W = 640
        const val MAX_W = 2240
        const val MIN_H = 640
        const val MAX_H = 1080
        const val DENSITY = 160
        const val BASE_BITRATE = 4_000_000
        const val MIN_BITRATE = 2_000_000
        const val MAX_BITRATE = 8_000_000
        private val PLATES = listOf(800 to 480, 1280 to 720, 1920 to 1080)
        /** Portrait AA backings (codes 6 and 7 in the SDR); AA has no 480x800. */
        private val PORTRAIT_PLATES = listOf(720 to 1280, 1080 to 1920)

        private fun platesFor(w: Int, h: Int) = if (w < h) PORTRAIT_PLATES else PLATES

        /** Why the size is not suitable; null = suitable. A portrait frame - the same ranges with the axes swapped. */
        fun check(w: Int, h: Int): CustomResError? {
            val portrait = w < h
            val wRange = if (portrait) MIN_H..MAX_H else MIN_W..MAX_W
            val hRange = if (portrait) MIN_W..MAX_W else MIN_H..MAX_H
            return when {
                w !in wRange -> CustomResError.WIDTH_RANGE
                h !in hRange -> CustomResError.HEIGHT_RANGE
                w % 2 != 0 || h % 2 != 0 -> CustomResError.ODD
                else -> null
            }
        }

        /** A valid size -> a mode, otherwise null. */
        fun from(w: Int, h: Int): CustomVideoMode? = if (check(w, h) == null) CustomVideoMode(w, h) else null

        /** The resulting geometry from prefs: the custom size if enabled and valid, otherwise the preset. Invalid saved values = fallback to the preset. */
        fun resolve(enabled: Boolean, w: Int, h: Int, preset: VideoMode): VideoGeometry =
            (if (enabled) from(w, h) else null) ?: preset

        private fun plateFor(w: Int, h: Int): Pair<Int, Int> =
            platesFor(w, h).let { p -> p.firstOrNull { w <= it.first && h <= it.second } ?: p.last() }

        private fun even(v: Double): Int = (Math.round(v / 2.0) * 2).toInt()

        private fun areaFor(w: Int, h: Int, plate: Pair<Int, Int>): Pair<Int, Int> {
            if (w <= plate.first && h <= plate.second) return w to h
            // does not fit any backing: the aspect is fitted into the largest (1920x1080 or 1080x1920)
            val (pw, ph) = plate
            return if (w.toDouble() / h >= pw.toDouble() / ph) pw to even(pw.toDouble() * h / w)
            else even(ph.toDouble() * w / h) to ph
        }
    }
}

/**
 * Manual AA UI DPI (the density field in the SDR VideoConfiguration). An absolute value, not a percentage of auto:
 * the AA layout is defined by the width in dp = aaW * 160 / density, i.e. by the absolute density.
 */
object AaDensity {
    /** Do not override: the mode's density. */
    const val AUTO = 0
    const val MIN = 100
    const val MAX = 280
    const val STEP = 20

    /** Allowed manual values: 100, 120 .. 280. */
    val VALUES: List<Int> = (MIN..MAX step STEP).toList()

    /** From prefs: off the grid/out of range = auto. */
    fun parse(v: Int): Int = if (v in VALUES) v else AUTO

    /**
     * The "-"/"+" step in the UI. From auto - to the nearest grid value strictly below/above the mode's density
     * (if auto is above the grid maximum, "+" does nothing, "-" sets the maximum).
     * At the edge of the grid it stays as it was.
     */
    fun step(current: Int, auto: Int, up: Boolean): Int {
        val base = if (current == AUTO) auto else current
        return if (up) VALUES.firstOrNull { it > base } ?: current
        else VALUES.lastOrNull { it < base } ?: current
    }
}
