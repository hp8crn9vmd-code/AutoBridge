package com.autobridge.app

/**
 * The session settings journal (stage 07, ADR 0112): four values per setting - what was asked (the user's
 * setting), what the head unit supports, what was applied, what was measured. Video comes from [VideoReport], the rest is written where
 * the decision is made. Cleared at the start of every session. "-" - no value or not measured.
 */
object SettingsLedger {
    data class Row(val name: String, val requested: String, val supported: String, val applied: String, val measured: String = "-") {
        /** One line for the log, in English: tools read it too. */
        fun logLine(): String = "SETTING $name requested=$requested supported=$supported applied=$applied measured=$measured"
    }

    private val rows = LinkedHashMap<String, Row>()

    @Synchronized fun reset() = rows.clear()

    /** Remember the line and return its log line (the caller writes it: in tests without Android). */
    @Synchronized fun record(row: Row): String {
        rows[row.name] = row
        return row.logLine()
    }

    /** The video lines from the session report; null - video has not started yet. */
    fun videoRows(r: VideoReport?, requestedRes: String, requestedFps: String): List<Row> {
        if (r == null) return emptyList()
        fun size(w: Int, h: Int) = if (w > 0 && h > 0) "${w}x$h" else "-"
        return listOf(
            Row("video.resolution", requestedRes, size(r.reqW, r.reqH), size(r.appW, r.appH), r.encoder ?: "-"),
            Row("video.fps", requestedFps, if (r.reqFps > 0) "${r.reqFps}" else "-", if (r.appFps > 0) "${r.appFps}" else "-",
                if (r.measFps < 0) "-" else "%.1f".format(java.util.Locale.ROOT, r.measFps)),
            Row("video.bitrate", "auto", "-", if (r.appKbps > 0) "${r.appKbps}kbps" else "-", if (r.measKbps < 0) "-" else "${r.measKbps}kbps"),
        )
    }

    @Synchronized fun rows(): List<Row> = rows.values.toList()

    /** The table for the report: video, then the recorded lines. */
    fun table(video: List<Row>): String = buildString {
        val all = video + rows()
        if (all.isEmpty()) {
            appendLine("  сессии не было")
            return@buildString
        }
        for (r in all) appendLine("  ${r.name}: просили ${r.requested} · ГУ ${r.supported} · применено ${r.applied} · измерено ${r.measured}")
    }
}
