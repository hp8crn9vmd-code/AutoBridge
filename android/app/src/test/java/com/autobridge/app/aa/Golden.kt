package com.autobridge.app.aa

/** Эталоны (golden.txt) сгенерированы pc-headunit (aap/messages.py, aap/framing.py) на Python protobuf. */
object Golden {
    private val map: Map<String, ByteArray> by lazy {
        val text = Golden::class.java.getResourceAsStream("/aa/golden.txt")!!.readBytes().toString(Charsets.UTF_8)
        text.lines().filter { it.contains('=') }.associate {
            val (k, v) = it.split('=', limit = 2)
            k.trim() to hex(v.trim())
        }
    }

    fun hex(s: String): ByteArray {
        val t = s.replace(" ", "")
        return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    operator fun get(name: String): ByteArray = map[name] ?: error("нет эталона $name")
}
