package com.autobridge.app.aa

import kotlin.math.roundToInt

/** One encoder ladder attempt: frame size, rate and MediaCodec codec name. */
data class EncoderTry(val w: Int, val h: Int, val fps: Int, val encoder: String) {
    fun encode(): String = "$w,$h,$fps,$encoder"

    companion object {
        fun decode(s: String?): EncoderTry? {
            val p = s?.split(",", limit = 4) ?: return null
            if (p.size != 4) return null
            val w = p[0].toIntOrNull() ?: return null
            val h = p[1].toIntOrNull() ?: return null
            val f = p[2].toIntOrNull() ?: return null
            return if (p[3].isBlank()) null else EncoderTry(w, h, f, p[3])
        }
    }
}

/**
 * Encoder ladder (plan stage 3, ADR 0088): what already worked on this HU goes first; then full size,
 * on each codec first the needed rate, then lower; then another codec; and only then a smaller size with the same
 * aspect. Attempts that already failed on this HU are skipped. Pure logic: checked by [EncoderProbe].
 */
object EncoderLadder {
    const val MAX_TRIES = 24
    /** Size steps: 100 % and below; even sides, size within the desktop limits (acceptsNative). */
    val SCALES = listOf(1.0, 0.9, 0.8, 0.7, 0.6, 0.5)

    fun sizes(w: Int, h: Int): List<Pair<Int, Int>> = SCALES
        .map { s -> ((w * s).roundToInt() and 1.inv()) to ((h * s).roundToInt() and 1.inv()) }
        .filter { (sw, sh) -> DesktopGeometryPolicy.acceptsNative(sw, sh) }
        .distinct()

    /** Rate: the needed one, then 30 and 20 (only below the needed one). */
    fun fpsSteps(fps: Int): List<Int> = listOf(fps, 30, 20).filter { it in 1..fps }.distinct()

    fun plan(w: Int, h: Int, fps: Int, encoders: List<String>, remembered: EncoderTry?, failed: Set<EncoderTry>): List<EncoderTry> {
        if (encoders.isEmpty()) return emptyList()
        val ladder = buildList {
            for ((sw, sh) in sizes(w, h)) for (enc in encoders) for (f in fpsSteps(fps)) add(EncoderTry(sw, sh, f, enc))
        }
        // the remembered one is usable only if not larger than requested and within the desktop limits
        val head = remembered?.takeIf {
            it.w <= w && it.h <= h && it.fps in 1..fps && DesktopGeometryPolicy.acceptsNative(it.w, it.h)
        }
        return (listOfNotNull(head) + ladder).distinct().filter { it !in failed }.take(MAX_TRIES)
    }
}

/** Codec probe on the phone: list of AVC encoders with Surface input and a real configure/start. */
interface EncoderProbe {
    /** Codecs in order: those declaring this size first. Empty - no ladder, everything as before. */
    fun encoders(w: Int, h: Int): List<String>
    fun works(t: EncoderTry, bitrate: Int): Boolean

    companion object {
        val NONE = object : EncoderProbe {
            override fun encoders(w: Int, h: Int) = emptyList<String>()
            override fun works(t: EncoderTry, bitrate: Int) = true
        }
    }
}

/** What worked and what failed on a specific HU for a specific request (key - HU and the size it asks for). */
interface EncoderMemory {
    fun remembered(key: String): EncoderTry?
    fun failed(key: String): Set<EncoderTry>
    fun remember(key: String, t: EncoderTry)
    fun markFailed(key: String, t: EncoderTry)

    companion object {
        val NONE = object : EncoderMemory {
            override fun remembered(key: String): EncoderTry? = null
            override fun failed(key: String) = emptySet<EncoderTry>()
            override fun remember(key: String, t: EncoderTry) = Unit
            override fun markFailed(key: String, t: EncoderTry) = Unit
        }

        fun key(huName: String?, huChannel: String?, reqW: Int, reqH: Int): String =
            (listOfNotNull(huName, huChannel).joinToString("/").ifEmpty { "unknown" }) + "|${reqW}x$reqH"
    }
}
