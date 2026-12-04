package com.autobridge.app.aa

/**
 * Настройки рабочего стола своей для каждого экрана ГУ (этап 5, ADR 0090).
 *
 * Экран узнаём по HU_INFO/STATISTIC_INFO и размеру из VIDEO_ENCODER_INIT ([EncoderMemory.key]): планшет в портрете,
 * e:NS1 и вторая машина - разные экраны. Общие настройки (то, что показывает экран настроек) всегда принадлежат
 * последнему подключённому экрану: правки без машины относятся к нему же.
 *
 * При входе экрана K:
 * - K тот же, что в прошлый раз: общие настройки и есть его, просто запоминаем их;
 * - другой экран: общие настройки уходят в профиль прошлого экрана; если K уже знаком - его профиль становится
 *   общими настройками; если новый - он стартует с текущих общих (в них уже выбранный пресет машины: пресет только старт).
 *
 * Чистый класс поверх строкового хранилища: тестируется на JVM.
 */
class ScreenProfiles(private val kv: Kv) {
    interface Kv {
        fun get(key: String): String?
        fun put(key: String, value: String?)
    }

    /** Что применить к сеансу и что вышло из памяти. */
    data class Entry(val settings: Map<String, String>, val restored: Boolean, val changed: Boolean)

    fun enter(key: String, label: String, current: Map<String, String>): Entry {
        val last = kv.get(LAST)
        if (last != null && last != key) save(last, current)
        val stored = if (last == key) null else load(key)
        val use = if (stored != null) current + stored else current
        save(key, use)
        kv.put(label(key), label)
        kv.put(LAST, key)
        remember(key)
        return Entry(use, restored = stored != null, changed = use != current)
    }

    /** Последний подключённый экран (его название); null - ещё ни одного. */
    fun lastLabel(): String? = kv.get(LAST)?.let { kv.get(label(it)) ?: it }

    fun known(): List<String> = order()

    private fun save(key: String, s: Map<String, String>) = kv.put(prof(key), encode(s))

    private fun load(key: String): Map<String, String>? = kv.get(prof(key))?.let(::decode)

    private fun order(): List<String> = kv.get(ORDER)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

    /** Не больше [MAX] экранов: самый давний забывается. */
    private fun remember(key: String) {
        val list = (order() - key) + key
        val drop = list.dropLast(MAX)
        for (k in drop) {
            kv.put(prof(k), null)
            kv.put(label(k), null)
        }
        kv.put(ORDER, list.takeLast(MAX).joinToString("\n"))
    }

    companion object {
        const val MAX = 16
        private const val LAST = "last"
        private const val ORDER = "order"
        private fun prof(k: String) = "p|$k"
        private fun label(k: String) = "l|$k"

        fun encode(s: Map<String, String>): String =
            s.entries.sortedBy { it.key }.joinToString(";") { "${esc(it.key)}=${esc(it.value)}" }

        fun decode(v: String): Map<String, String> = v.split(';').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) null else unesc(part.substring(0, i)) to unesc(part.substring(i + 1))
        }.toMap()

        private fun esc(s: String) = s.replace("%", "%25").replace(";", "%3B").replace("=", "%3D")
        private fun unesc(s: String) = s.replace("%3D", "=").replace("%3B", ";").replace("%25", "%")
    }
}

/** Сессия спрашивает у памяти экранов, с какими настройками идти этому экрану; NONE - как раньше, общие. */
interface ScreenMemory {
    /** Настройки для экрана [key]; null - памяти нет. */
    fun enter(key: String, label: String): ScreenSettings?

    companion object {
        val NONE = object : ScreenMemory {
            override fun enter(key: String, label: String): ScreenSettings? = null
        }
    }
}

/** То, что из профиля экрана действует на видео сеанса. */
data class ScreenSettings(
    val fps: FpsSetting,
    /** 0 - пропорциональная плотность. */
    val density: Int,
    val limitedRange: Boolean,
    val restored: Boolean,
)
