package com.autobridge.app.launcher

import android.content.Context
import android.telecom.TelecomManager

/** Чистая логика главного экрана «стекло» (ADR 0094): какие приложения на плитках, чем звонить, темп движения. */
object GlassHomeLogic {
    /** Приложений на выбор в доке, кроме «Телефона» и «Карт» (ADR 0101). */
    const val APPS = 4
    const val TURN_MS = 28_000
    const val HUE_MS = 20_000
    const val PHASE_MS = 48_000
    /** Шаг движения: ~8 кадров в секунду вместо 60 - кодер и кабель почти не нагружены (ADR 0097). */
    const val TICK_MS = 125L
    /** Время «стоп-кадра» без анимаций. */
    const val STILL_MS = 3_400L

    fun turn(ms: Long): Float = (ms % TURN_MS) / TURN_MS.toFloat()
    fun phase(ms: Long): Float = (ms % PHASE_MS) / PHASE_MS.toFloat()
    /** Туда-обратно 0..1..0 за 2×[HUE_MS], до сглаживания. */
    fun hueLinear(ms: Long): Float {
        val p = (ms % (2L * HUE_MS)) / HUE_MS.toFloat()
        return if (p <= 1f) p else 2f - p
    }

    /** Булавка карты для плитки «Карты». */
    val PIN = listOf("M12 21s-7-6.2-7-11.5a7 7 0 0 1 14 0C19 14.8 12 21 12 21z", "M12 7.2a2.3 2.3 0 1 1 0 4.6 2.3 2.3 0 0 1 0-4.6z")

    /** Звонилки, если системная по умолчанию не нашлась в каталоге. */
    val DIALERS = listOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer", "com.android.contacts",
        "com.samsung.android.contacts", "com.miui.contacts", "com.android.incallui")

    /** Плитки приложений: список пользователя без звонилки и навигатора (у них свои большие плитки), не больше [APPS]. */
    fun homeApps(apps: List<AppRef>, navigatorPkg: String?, dialerPkg: String?): List<AppRef> =
        apps.filter { it.pkg != navigatorPkg && it.pkg != dialerPkg }.take(APPS)

    /** Пакет для «Телефона»: системная по умолчанию, иначе первая известная из установленных. */
    fun pickDialer(defaultPkg: String?, installed: (String) -> Boolean): String? =
        defaultPkg?.takeIf(installed) ?: DIALERS.firstOrNull(installed)

    /** Приложение Gemini (отдельное; без него - Gemini внутри Google app, если у него есть своя иконка). */
    val GEMINI_APPS = listOf("com.google.android.apps.bard")

    /** «пакет» to «класс» приложения Gemini из каталога или null. */
    fun geminiEntry(catalog: List<Pair<String, String>>): Pair<String, String>? =
        GEMINI_APPS.firstNotNullOfOrNull { p -> catalog.firstOrNull { it.first == p } }

    fun dialerPackage(ctx: Context): String? =
        runCatching { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()

    /** Небо главного экрана: цвета сверху вниз (ARGB) и сила тёплого свечения. */
    data class Sky(val top: Int, val mid: Int, val bottom: Int, val warm: Float)

    private val NIGHT = Sky(0xFF141F36.toInt(), 0xFF0C1426.toInt(), 0xFF070C18.toInt(), 0.10f)
    private val DAWN = Sky(0xFF2B2F5A.toInt(), 0xFF5A3F68.toInt(), 0xFFB8705A.toInt(), 0.35f)
    private val DAY = Sky(0xFF2A5592.toInt(), 0xFF1C3C6E.toInt(), 0xFF10254A.toInt(), 0.12f)
    private val SUNSET = Sky(0xFF2A2350.toInt(), 0xFF6A3A5E.toInt(), 0xFFD9774A.toInt(), 0.40f)
    /** Минута суток -> небо: ночь, рассвет 6:30, день 9-16, закат 18:30, ночь с 20:30; между точками - плавно. */
    private val KEYS = listOf(0 to NIGHT, 300 to NIGHT, 390 to DAWN, 540 to DAY, 960 to DAY, 1110 to SUNSET, 1230 to NIGHT, 1440 to NIGHT)

    fun sky(minuteOfDay: Int): Sky {
        val mnt = ((minuteOfDay % 1440) + 1440) % 1440
        val i = KEYS.indexOfLast { it.first <= mnt }.coerceAtMost(KEYS.size - 2)
        val (m0, a) = KEYS[i]
        val (m1, b) = KEYS[i + 1]
        val f = if (m1 == m0) 0f else (mnt - m0).toFloat() / (m1 - m0)
        return Sky(mix(a.top, b.top, f), mix(a.mid, b.mid, f), mix(a.bottom, b.bottom, f), a.warm + (b.warm - a.warm) * f)
    }

    private fun mix(a: Int, b: Int, f: Float): Int {
        fun ch(c: Int, sh: Int) = (c ushr sh) and 0xFF
        var out = 0
        for (sh in intArrayOf(24, 16, 8, 0)) out = out or (((ch(a, sh) + (ch(b, sh) - ch(a, sh)) * f).toInt() and 0xFF) shl sh)
        return out
    }
}
