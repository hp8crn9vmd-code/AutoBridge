package com.autobridge.app.aa

/**
 * Desktop settings per HU screen (stage 5, ADR 0090).
 *
 * The screen is identified by HU_INFO/STATISTIC_INFO and the size from VIDEO_ENCODER_INIT ([EncoderMemory.key]): a tablet in portrait,
 * e:NS1 and a second car are different screens. The shared settings (what the settings screen shows) always belong to
 * the last connected screen: edits without a car apply to it.
 *
 * When screen K comes in:
 * - K is the same as last time: the shared settings are its own, just remember them;
 * - a different screen: the shared settings go to the previous screen's profile; if K is already known its profile becomes
 *   the shared settings; if it is new it starts from the current shared ones (they already contain the chosen car preset: a preset is only a start).
 *
 * A pure class over a string store: tested on the JVM.
 */
class ScreenProfiles(private val kv: Kv) {
    interface Kv {
        fun get(key: String): String?
        fun put(key: String, value: String?)
    }

    /** What to apply to the session and what dropped out of memory. */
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

    /** The last connected screen (its name); null - none yet. */
    fun lastLabel(): String? = kv.get(LAST)?.let { kv.get(label(it)) ?: it }

    fun known(): List<String> = order()

    private fun save(key: String, s: Map<String, String>) = kv.put(prof(key), encode(s))

    private fun load(key: String): Map<String, String>? = kv.get(prof(key))?.let(::decode)

    private fun order(): List<String> = kv.get(ORDER)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

    /** No more than [MAX] screens: the oldest is forgotten. */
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

/** The session asks the screen memory which settings this screen should use; NONE - as before, the shared ones. */
interface ScreenMemory {
    /** Settings for screen [key]; null - no memory. */
    fun enter(key: String, label: String): ScreenSettings?

    companion object {
        val NONE = object : ScreenMemory {
            override fun enter(key: String, label: String): ScreenSettings? = null
        }
    }
}

/** What from the screen profile affects the session video. */
data class ScreenSettings(
    val fps: FpsSetting,
    /** 0 - proportional density. */
    val density: Int,
    val limitedRange: Boolean,
    val restored: Boolean,
)
