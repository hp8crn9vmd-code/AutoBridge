package com.autobridge.app.ui

/**
 * Отчёт и лог перед отправкой (ADR 0102): MAC-адреса Bluetooth и Wi-Fi маскируются, остаются два последних байта -
 * их хватает, чтобы различить устройства в одном логе. Чистая логика.
 */
object LogRedact {
    private val MAC = Regex("""(?<![0-9A-Fa-f:-])([0-9A-Fa-f]{2})([:-])([0-9A-Fa-f]{2})\2([0-9A-Fa-f]{2})\2([0-9A-Fa-f]{2})\2([0-9A-Fa-f]{2})\2([0-9A-Fa-f]{2})(?![0-9A-Fa-f:-])""")

    fun text(s: String): String = MAC.replace(s) { m ->
        val sep = m.groupValues[2]
        listOf("XX", "XX", "XX", "XX", m.groupValues[6], m.groupValues[7]).joinToString(sep)
    }
}
