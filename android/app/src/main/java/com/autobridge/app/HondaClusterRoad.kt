package com.autobridge.app

/**
 * Fitting roadName (NAVI_NEXT_TURN_INFO, field 3) to the Honda cluster (head unit CarLife 1.1.0, STATISTIC_INFO channel 2077xxxx/2083xxxx,
 * HU_INFO empty). The formulas were found by tests in the car:
 * - S = the string length in UTF-8 bytes up to the first NUL; the head unit treats these bytes as UTF-16, so only
 *   the first floor(S/2)-1 characters are visible. With S >= 32 the text is empty or garbage, with S <= 31 it works.
 * - Cyrillic and other non-ASCII is drawn full-width (2 cells), ASCII 1 cell. If the visible part is wider than
 *   ~24 cells, the cluster drops the whole line (the previous text stays); 24 passes, 26 and more do not.
 * - Trailing spaces work as padding (NUL does not): a 4-letter name + 2 spaces shows as the 4-letter name.
 *
 * So we take the longest prefix whose width is <= [MAX_CELLS], characters <= [MAX_CHARS] and
 * max(bytes, 2*chars+2) <= [MAX_BYTES], and pad with spaces up to S = max(bytes, 2*chars+2): then all prefix characters are visible.
 */
object HondaClusterRoad {
    /** Maximum cells of the visible part: if wider, the cluster drops the whole line. */
    const val MAX_CELLS = 24

    /** Maximum visible characters: with S = 2c+2 and S <= 31 it gives c <= 14. */
    const val MAX_CHARS = 14

    /** Maximum S (string bytes up to NUL): from 32 the text is empty or garbage. */
    const val MAX_BYTES = 31

    private const val ASCII_LIMIT = 0x80
    private const val WIDE_CELLS = 2
    private const val UTF16_OVERHEAD = 2        // floor(S/2)-1 characters are visible, so S >= 2c+2
    private const val DIRECTION_PREFIX = "В сторону "

    fun fit(s: String): String {
        var text = normalize(s)
        if (text.length > DIRECTION_PREFIX.length && text.regionMatches(0, DIRECTION_PREFIX, 0, DIRECTION_PREFIX.length, ignoreCase = true)) {
            text = text.substring(DIRECTION_PREFIX.length).trimStart()
        }
        if (text.isEmpty()) return ""

        var end = 0
        var cells = 0
        var chars = 0
        var bytes = 0
        while (end < text.length) {
            val cp = text.codePointAt(end)
            val nCells = cells + cellWidth(cp)
            val nChars = chars + 1
            val nBytes = bytes + utf8Len(cp)
            if (nCells > MAX_CELLS || nChars > MAX_CHARS || maxOf(nBytes, UTF16_OVERHEAD * nChars + UTF16_OVERHEAD) > MAX_BYTES) break
            cells = nCells
            chars = nChars
            bytes = nBytes
            end += Character.charCount(cp)
        }
        val head = text.substring(0, end).trimEnd(' ')
        if (head.isEmpty()) return ""
        val headChars = head.codePointCount(0, head.length)
        val headBytes = head.toByteArray(Charsets.UTF_8).size
        val padTo = maxOf(headBytes, UTF16_OVERHEAD * headChars + UTF16_OVERHEAD)
        return head + " ".repeat(padTo - headBytes)
    }

    /** Whitespace characters become a plain space, control and format characters (U+00AD etc.) are dropped, spaces collapsed, trim. */
    private fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                Character.getType(cp) == Character.CONTROL.toInt() || Character.getType(cp) == Character.FORMAT.toInt() -> Unit
                else -> sb.appendCodePoint(cp)
            }
        }
        return sb.toString().trim()
    }

    private fun cellWidth(cp: Int) = if (cp < ASCII_LIMIT) 1 else WIDE_CELLS

    private fun utf8Len(cp: Int) = when {
        cp < 0x80 -> 1
        cp < 0x800 -> 2
        cp < 0x10000 -> 3
        else -> 4
    }
}
