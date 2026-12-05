package com.autobridge.app

/**
 * Журнал настроек сессии (этап 07, ADR 0112): для каждой настройки четыре значения - что просили (настройка
 * пользователя), что поддерживает ГУ, что применено, что измерено. Видео берётся из [VideoReport], остальное пишут места,
 * где решение принимается. Очищается в начале каждой сессии. «-» - значения нет или не меряется.
 */
object SettingsLedger {
    data class Row(val name: String, val requested: String, val supported: String, val applied: String, val measured: String = "-") {
        /** Одна строка для лога, по-английски: её читают и инструменты. */
        fun logLine(): String = "SETTING $name requested=$requested supported=$supported applied=$applied measured=$measured"
    }

    private val rows = LinkedHashMap<String, Row>()

    @Synchronized fun reset() = rows.clear()

    /** Запомнить строку и вернуть её строку лога (пишет вызывающий: в тестах без Android). */
    @Synchronized fun record(row: Row): String {
        rows[row.name] = row
        return row.logLine()
    }

    /** Строки видео из отчёта сессии; null - видео ещё не стартовало. */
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

    /** Таблица для отчёта: видео, затем записанные строки. */
    fun table(video: List<Row>): String = buildString {
        val all = video + rows()
        if (all.isEmpty()) {
            appendLine("  сессии не было")
            return@buildString
        }
        for (r in all) appendLine("  ${r.name}: просили ${r.requested} · ГУ ${r.supported} · применено ${r.applied} · измерено ${r.measured}")
    }
}
