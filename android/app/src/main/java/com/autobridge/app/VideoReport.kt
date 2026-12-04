package com.autobridge.app

/**
 * Видео сеанса в трёх столбцах (этап 2 плана, ADR 0087): что просила ГУ, что мост применил, что ушло на деле.
 * Чистые данные: собирает [CarLifeSession], показывает главный экран телефона и строка «ПРОВЕРКА» в логе.
 */
data class VideoReport(
    val reqW: Int = 0, val reqH: Int = 0, val reqFps: Int = 0,
    val appW: Int = 0, val appH: Int = 0, val appFps: Int = 0, val appKbps: Int = 0,
    /** Имя кодека MediaCodec; null - энкодер ещё не создан. */
    val encoder: String? = null,
    /** Сейчас идёт заглушка (экран «AutoBridge»), а не рабочий стол. */
    val placeholder: Boolean = true,
    /** Измерено за последнее окно; -1 - ещё не мерили. */
    val measFps: Double = -1.0, val measKbps: Int = -1,
    val dropped: Long = 0, val backlogMs: Long = 0,
    /** Самая долгая запись в ГУ за окно, мс (этап 4): долгий write - ссылка слабеет до обрыва. */
    val maxWriteMs: Long = 0,
    /** Почему рабочий стол остановлен (текст моста); null - ошибок нет. */
    val error: String? = null,
) {
    enum class Note { SIZE_DIFFERS, FPS_CAPPED, FPS_LOW, DROPS, BACKLOG, LINK_SLOW, PLACEHOLDER, ERROR }

    /** Расхождения, которые стоит показать человеку; пусто - применено то, что просили, и так и идёт. */
    fun notes(): List<Note> = buildList {
        if (error != null) add(Note.ERROR)
        if (reqW > 0 && reqH > 0 && appW > 0 && (appW != reqW || appH != reqH)) add(Note.SIZE_DIFFERS)
        if (reqFps > 0 && appFps in 1 until reqFps) add(Note.FPS_CAPPED)
        if (!placeholder && measFps >= 0 && appFps > 0 && measFps < appFps * FPS_LOW_RATIO) add(Note.FPS_LOW)
        if (dropped > 0) add(Note.DROPS)
        if (backlogMs > BACKLOG_MS) add(Note.BACKLOG)
        if (maxWriteMs >= LINK_SLOW_MS) add(Note.LINK_SLOW)
        if (placeholder && error == null && appW > 0) add(Note.PLACEHOLDER)
    }

    /** Одна строка для лога, по-английски, чтобы её читали и инструменты. */
    fun logLine(): String =
        "VIDEO CHECK requested=${reqW}x$reqH@$reqFps applied=${appW}x$appH@$appFps ${appKbps}kbps " +
            "encoder=${encoder ?: "-"} source=${if (placeholder) "placeholder" else "desktop"} " +
            "measured=${if (measFps < 0) "-" else "%.1f".format(java.util.Locale.ROOT, measFps)}fps ${if (measKbps < 0) "-" else measKbps}kbps " +
            "dropped=$dropped backlog=${backlogMs}ms write=${maxWriteMs}ms notes=${notes().joinToString(",")}${error?.let { " error=$it" } ?: ""}"

    companion object {
        /** Ниже этой доли от применённой частоты - «идёт медленнее, чем задано». */
        const val FPS_LOW_RATIO = 0.8
        const val BACKLOG_MS = 300L
        /** Запись дольше - ГУ (или кабель/Wi-Fi) не успевает принимать. */
        const val LINK_SLOW_MS = 500L

        /** Частота и битрейт за окно; окно короче 500 мс не меряем (-1). */
        fun measure(frames: Long, bytes: Long, windowMs: Long): Pair<Double, Int> =
            if (windowMs < 500) -1.0 to -1
            else frames * 1000.0 / windowMs to (bytes * 8 / windowMs).toInt()
    }
}
