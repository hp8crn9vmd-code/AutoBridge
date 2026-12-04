package com.autobridge.app.aa

import kotlin.math.roundToInt

/** Одна попытка лестницы энкодера: размер кадра, частота и имя кодека MediaCodec. */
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
 * Лестница энкодера (этап 3 плана, ADR 0088): то, что уже сработало на этой ГУ, - первым; дальше полный размер,
 * на каждом кодеке сначала нужная частота, потом ниже; затем другой кодек; и только потом размер меньше с той же
 * пропорцией. Попытки, которые на этой ГУ уже падали, пропускаются. Чистая логика: проверяет [EncoderProbe].
 */
object EncoderLadder {
    const val MAX_TRIES = 24
    /** Шаги размера: 100 % и ниже; сторона чётная, размер в пределах рабочего стола (acceptsNative). */
    val SCALES = listOf(1.0, 0.9, 0.8, 0.7, 0.6, 0.5)

    fun sizes(w: Int, h: Int): List<Pair<Int, Int>> = SCALES
        .map { s -> ((w * s).roundToInt() and 1.inv()) to ((h * s).roundToInt() and 1.inv()) }
        .filter { (sw, sh) -> DesktopGeometryPolicy.acceptsNative(sw, sh) }
        .distinct()

    /** Частота: нужная, потом 30 и 20 (только ниже нужной). */
    fun fpsSteps(fps: Int): List<Int> = listOf(fps, 30, 20).filter { it in 1..fps }.distinct()

    fun plan(w: Int, h: Int, fps: Int, encoders: List<String>, remembered: EncoderTry?, failed: Set<EncoderTry>): List<EncoderTry> {
        if (encoders.isEmpty()) return emptyList()
        val ladder = buildList {
            for ((sw, sh) in sizes(w, h)) for (enc in encoders) for (f in fpsSteps(fps)) add(EncoderTry(sw, sh, f, enc))
        }
        // запомненное годится, только если не больше запрошенного и в пределах рабочего стола
        val head = remembered?.takeIf {
            it.w <= w && it.h <= h && it.fps in 1..fps && DesktopGeometryPolicy.acceptsNative(it.w, it.h)
        }
        return (listOfNotNull(head) + ladder).distinct().filter { it !in failed }.take(MAX_TRIES)
    }
}

/** Проба кодека на телефоне: список AVC-энкодеров с входом Surface и настоящий configure/start. */
interface EncoderProbe {
    /** Кодеки по порядку: сначала объявляющие этот размер. Пусто - лестницы нет, всё как раньше. */
    fun encoders(w: Int, h: Int): List<String>
    fun works(t: EncoderTry, bitrate: Int): Boolean

    companion object {
        val NONE = object : EncoderProbe {
            override fun encoders(w: Int, h: Int) = emptyList<String>()
            override fun works(t: EncoderTry, bitrate: Int) = true
        }
    }
}

/** Что сработало и что падало на конкретной ГУ при конкретном запросе (ключ - ГУ и размер, что она просит). */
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
