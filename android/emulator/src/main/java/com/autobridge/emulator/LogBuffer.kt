package com.autobridge.emulator

/** Protocol log of the current and previous sessions: a bounded ring, read by the diagnostics screen and exported. */
class LogBuffer(private val limit: Int = 6000) {
    private val lines = ArrayDeque<String>()
    @Volatile var version = 0L
        private set

    @Synchronized
    fun add(line: String) {
        lines.addLast(line)
        while (lines.size > limit) lines.removeFirst()
        version++
    }

    @Synchronized
    fun tail(n: Int): List<String> = lines.toList().takeLast(n)

    @Synchronized
    fun all(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() {
        lines.clear()
        version++
    }
}
