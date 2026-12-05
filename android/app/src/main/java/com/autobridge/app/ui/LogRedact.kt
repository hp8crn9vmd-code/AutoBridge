package com.autobridge.app.ui

/**
 * Report and log before sending (ADR 0102): Bluetooth and Wi-Fi MAC addresses are masked, the last two bytes remain -
 * enough to tell devices apart within one log. Pure logic.
 */
object LogRedact {
    private val MAC = Regex("""(?<![0-9A-Fa-f:-])([0-9A-Fa-f]{2})([:-])([0-9A-Fa-f]{2})\2([0-9A-Fa-f]{2})\2([0-9A-Fa-f]{2})\2([0-9A-Fa-f]{2})\2([0-9A-Fa-f]{2})(?![0-9A-Fa-f:-])""")

    fun text(s: String): String = MAC.replace(s) { m ->
        val sep = m.groupValues[2]
        listOf("XX", "XX", "XX", "XX", m.groupValues[6], m.groupValues[7]).joinToString(sep)
    }
}
