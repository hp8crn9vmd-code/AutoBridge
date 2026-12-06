package com.autobridge.app

/**
 * Log lines keep Western digits whatever the phone's language (ADR 0134): `"%.1f".format(x)` follows the default locale,
 * and on an Arabic phone it writes "١٨٫٦", which the log tools (logdiag rules, carmetrics, scorecard) do not read.
 */
object LogDigits {
    /** Arabic-Indic and Extended Arabic-Indic digits -> 0-9, the Arabic decimal and thousands separators -> '.' and ','. */
    fun ascii(s: String): String {
        var i = 0
        while (i < s.length && !special(s[i])) i++
        if (i == s.length) return s // nothing to change: no copy
        val sb = StringBuilder(s.length).append(s, 0, i)
        while (i < s.length) {
            val c = s[i++]
            sb.append(
                when (c) {
                    in '٠'..'٩' -> '0' + (c - '٠')
                    in '۰'..'۹' -> '0' + (c - '۰')
                    '٫' -> '.'
                    '٬' -> ','
                    else -> c
                },
            )
        }
        return sb.toString()
    }

    private fun special(c: Char) = c in '٠'..'٬' || c in '۰'..'۹'
}
