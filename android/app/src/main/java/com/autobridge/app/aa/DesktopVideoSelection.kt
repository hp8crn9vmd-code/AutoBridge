// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.aa

import kotlin.math.roundToInt

/** Limits apply only to a parent desktop; child map buffers have their own larger budget. */
object DesktopGeometryPolicy {
    const val MIN_WIDTH = 640
    const val MAX_WIDTH = 1920
    const val MIN_HEIGHT = 480
    const val MAX_HEIGHT = 1080
    const val MIN_DENSITY = 96
    const val MAX_DENSITY = 640
    /** Portrait desktop (h921: Tucson NX4 HSAE with full-screen firmware asks for 960×1138). */
    const val PORTRAIT_MIN_WIDTH = 480
    const val PORTRAIT_MAX_WIDTH = 1080
    const val PORTRAIT_MAX_HEIGHT = 1920
    /** A requested side larger than this is garbage in INIT, not a screen: do not shrink, take 1280×720. */
    const val SANE_SIDE = 4096

    /** Landscape size. DeX and separate displays accept only this. */
    fun accepts(width: Int, height: Int): Boolean =
        width in MIN_WIDTH..MAX_WIDTH && height in MIN_HEIGHT..MAX_HEIGHT &&
            width >= height && width % 2 == 0 && height % 2 == 0

    /**
     * The portrait size the HU asks for, fitted into the portrait desktop limits (aspect preserved, even sides);
     * null - the request is not portrait or is out of limits after fitting. Honda e:NS1: portrait screen, 1280×720 took
     * only part of it.
     */
    fun fitPortrait(width: Int, height: Int, encoderSupports: (Int, Int) -> Boolean = { _, _ -> true }): Pair<Int, Int>? {
        if (width <= 0 || height <= width) return null
        var scale = minOf(1.0, PORTRAIT_MAX_WIDTH.toDouble() / width, PORTRAIT_MAX_HEIGHT.toDouble() / height)
        // the phone's encoder may not encode a tall frame (height often ≤ 1088): shrink with the same aspect
        // until it accepts; if it does not even at the minimum width - null, the desktop goes landscape as before
        while (true) {
            val w = (width * scale).roundToInt() and 1.inv()
            val h = (height * scale).roundToInt() and 1.inv()
            if (!acceptsPortrait(w, h)) return null
            if (encoderSupports(w, h)) return w to h
            scale *= 0.95
        }
    }

    /**
     * A landscape size larger than the desktop limit (2240×976 etc., ADR 0102): shrink with the same aspect to
     * 1920×1080 and to fit the encoder, rather than take 1280×720 with a different aspect. null - the request is not landscape, already within limits
     * or below the minimum after shrinking.
     */
    fun fitLandscape(width: Int, height: Int, encoderSupports: (Int, Int) -> Boolean = { _, _ -> true }): Pair<Int, Int>? {
        if (height <= 0 || width < height || width > SANE_SIDE || accepts(width, height)) return null
        if (width <= MAX_WIDTH && height <= MAX_HEIGHT) return null
        var scale = minOf(MAX_WIDTH.toDouble() / width, MAX_HEIGHT.toDouble() / height)
        while (true) {
            val w = (width * scale).roundToInt() and 1.inv()
            val h = (height * scale).roundToInt() and 1.inv()
            if (!accepts(w, h)) return null
            if (encoderSupports(w, h)) return w to h
            scale *= 0.95
        }
    }

    fun acceptsPortrait(width: Int, height: Int): Boolean =
        width in PORTRAIT_MIN_WIDTH..PORTRAIT_MAX_WIDTH && height in (width + 2)..PORTRAIT_MAX_HEIGHT &&
            width % 2 == 0 && height % 2 == 0

    /** Our own desktop on a virtual display: landscape or portrait. */
    fun acceptsNative(width: Int, height: Int): Boolean = accepts(width, height) || acceptsPortrait(width, height)

    fun requireDimensions(width: Int, height: Int) {
        require(accepts(width, height)) {
            "Нужен горизонтальный размер ${MIN_WIDTH}–${MAX_WIDTH} × ${MIN_HEIGHT}–${MAX_HEIGHT} с чётными сторонами"
        }
    }
    fun requireNativeDimensions(width: Int, height: Int) {
        require(acceptsNative(width, height)) {
            "Нужен размер ${MIN_WIDTH}–${MAX_WIDTH} × ${MIN_HEIGHT}–${MAX_HEIGHT} или вертикальный " +
                "${PORTRAIT_MIN_WIDTH}–${PORTRAIT_MAX_WIDTH} × до ${PORTRAIT_MAX_HEIGHT}, стороны чётные"
        }
    }
    fun requireDensity(density: Int) {
        require(density in MIN_DENSITY..MAX_DENSITY) { "Плотность рабочего стола должна быть от $MIN_DENSITY до $MAX_DENSITY DPI" }
    }
    /**
     * Auto: short side ~576 dp, at least 160 dpi. At 600+ dp Gboard treats the screen as a tablet and splits
     * the keyboard in half, its "Split keyboard" setting has no effect on this (bench 04.11: 1280×720 at 160 -
     * split, at 200, 213 and 240 - whole). 480 -> 160, 720 -> 200, 900 -> 250, 1080 -> 300. Our launcher is laid out
     * in pixels and does not depend on density; the keyboard, system windows and other apps get larger.
     */
    fun density(height: Int): Int = (160.0 * height / 576).roundToInt().coerceIn(160, MAX_DENSITY)

    /** By the short side: for portrait it is the width (960×1152 -> 267, like 960 in height). */
    fun density(width: Int, height: Int): Int = density(minOf(width, height))
}

enum class DesktopResolution(val title: String, val width: Int, val height: Int) {
    AUTO("Авто — как просит магнитола", 1280, 720),
    R1024_768("1024 × 768", 1024, 768),
    R1280_720("1280 × 720", 1280, 720),
    R1600_900("1600 × 900", 1600, 900),
    CUSTOM("Своё разрешение", 1600, 900);
    companion object {
        fun restore(value: String?): DesktopResolution = entries.firstOrNull { it.name == value } ?: R1600_900
    }
}

/** Raw Surface, encoded pixels and touch space have identical dimensions. */
data class NativeDesktopGeometry(
    override val outW: Int,
    override val outH: Int,
    override val bitrate: Int = DesktopVideoQuality.DEFAULT_BITRATE_BPS,
) : VideoGeometry {
    init {
        DesktopGeometryPolicy.requireNativeDimensions(outW, outH)
        require(bitrate in 1..DesktopVideoQuality.BITRATE_CEILING_BPS) { "Некорректный битрейт рабочего стола $bitrate" }
    }
    override val aaW = outW
    override val aaH = outH
    override val aaResolution = "${outW}x$outH"
    override val marginW = 0
    override val marginH = 0
    override val density = DesktopGeometryPolicy.density(outW, outH)
    override val label = "Desktop ${outW}x$outH"
    override fun describe(densityOverride: Int): String =
        "Desktop: Surface ${outW}x$outH -> CarLife ${outW}x$outH, dpi ${densityFor(densityOverride)}, без кропа и масштаба"
}

/** Immutable preference snapshot; first INIT (or START fallback) locks one transport session. */
class DesktopVideoSelection(val resolution: DesktopResolution, densityOverride: Int,
    val customWidth: Int = 1600, val customHeight: Int = 900,
    val bitrate: Int = DesktopVideoQuality.DEFAULT_BITRATE_BPS,
    /** Landscape choice, but the HU asks for portrait: take the HU's size (otherwise a landscape frame takes part of the screen). */
    val followPortraitHu: Boolean = false) {
    init {
        if (densityOverride != 0) DesktopGeometryPolicy.requireDensity(densityOverride)
        if (resolution == DesktopResolution.CUSTOM) DesktopGeometryPolicy.requireNativeDimensions(customWidth, customHeight)
        require(bitrate in 1..DesktopVideoQuality.BITRATE_CEILING_BPS) { "Некорректный битрейт рабочего стола $bitrate" }
    }
    /** Manual density (0 - proportional); the session changes it to the density from the screen profile (ADR 0090) before INIT_DONE. */
    @Volatile var densityOverride: Int = densityOverride
        set(value) {
            if (value != 0) DesktopGeometryPolicy.requireDensity(value)
            field = value
        }
    private var selected: NativeDesktopGeometry? = null
    fun initialGeometry() = if (resolution == DesktopResolution.CUSTOM) NativeDesktopGeometry(customWidth, customHeight, bitrate)
        else NativeDesktopGeometry(resolution.width, resolution.height, bitrate)
    @Synchronized fun resolve(width: Int = 0, height: Int = 0, crvWired: Boolean = false,
        encoderSupports: (Int, Int) -> Boolean = { _, _ -> true }): NativeDesktopGeometry = selected ?: run {
        // ADR 0143: the CR-V 2026 head unit on the cable asks for 1024×768 (or nothing) although its screen is 1920×720
        if (resolution == DesktopResolution.AUTO && crvWired && isCrvWiredRequest(width, height) &&
            encoderSupports(CRV_WIDE_W, CRV_WIDE_H)) {
            return@run NativeDesktopGeometry(CRV_WIDE_W, CRV_WIDE_H, bitrate).also { selected = it }
        }
        // portrait (own or per HU) - only in a size the phone's encoder can encode (otherwise "Failed to create Surface")
        // "Auto" takes the HU's portrait only as is (within limits), but still shrinks it to fit the encoder
        val portrait = if (followPortraitHu || (resolution == DesktopResolution.AUTO && DesktopGeometryPolicy.acceptsPortrait(width, height)))
            DesktopGeometryPolicy.fitPortrait(width, height, encoderSupports) else null
        val result = when {
            portrait != null -> NativeDesktopGeometry(portrait.first, portrait.second, bitrate)
            resolution == DesktopResolution.AUTO && DesktopGeometryPolicy.accepts(width, height) ->
                NativeDesktopGeometry(width, height, bitrate)
            resolution == DesktopResolution.AUTO -> DesktopGeometryPolicy.fitLandscape(width, height, encoderSupports)
                ?.let { (w, h) -> NativeDesktopGeometry(w, h, bitrate) } ?: initialGeometry()
            else -> initialGeometry()
        }
        selected = result
        result
    }
    fun densityFor(mode: VideoGeometry): Int = if (densityOverride == 0) mode.density else densityOverride

    companion object {
        /** CR-V 2026 screen (ADR 0143). */
        const val CRV_WIDE_W = 1920
        const val CRV_WIDE_H = 720

        /** What the CR-V 2026 head unit sends on the cable instead of its screen size: 1024×768 or no size. */
        fun isCrvWiredRequest(width: Int, height: Int): Boolean =
            (width == 1024 && height == 768) || (width == 0 && height == 0)

        /**
         * Desktop display size from AA's "Video" setting ([video] - what is shown there, already accounting for
         * transcoding): the same outW×outH. A size outside the virtual display limits (2240×976 etc.) - Auto:
         * as the head unit asks, 1280×720 on an invalid INIT.
         */
        fun forAaVideo(video: VideoGeometry, densityOverride: Int, followHu: Boolean = false): DesktopVideoSelection =
            // ADR 0146: the car's own request decides (Auto), the mode's bitrate stays
            if (followHu) DesktopVideoSelection(DesktopResolution.AUTO, densityOverride, bitrate = video.bitrate)
            else if (DesktopGeometryPolicy.acceptsNative(video.outW, video.outH))
                DesktopVideoSelection(DesktopResolution.CUSTOM, densityOverride, video.outW, video.outH, video.bitrate,
                    followPortraitHu = video.outW >= video.outH)
            else DesktopVideoSelection(DesktopResolution.AUTO, densityOverride)
    }
}
