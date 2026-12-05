package com.autobridge.app

/**
 * Session video in three columns (stage 2 of the plan, ADR 0087): what the head unit asked, what the bridge applied, what actually went out.
 * Pure data: [CarLifeSession] collects it, the phone home screen and the «ПРОВЕРКА» log line show it.
 */
data class VideoReport(
    val reqW: Int = 0, val reqH: Int = 0, val reqFps: Int = 0,
    val appW: Int = 0, val appH: Int = 0, val appFps: Int = 0, val appKbps: Int = 0,
    /** The MediaCodec codec name; null - the encoder is not created yet. */
    val encoder: String? = null,
    /** The placeholder ("AutoBridge" screen) is running now, not the desktop. */
    val placeholder: Boolean = true,
    /** Measured over the last window; -1 - not measured yet. */
    val measFps: Double = -1.0, val measKbps: Int = -1,
    val dropped: Long = 0, val backlogMs: Long = 0,
    /** The longest write to the head unit over the window, ms (stage 4): a long write - the link weakens before it breaks. */
    val maxWriteMs: Long = 0,
    /** Why the desktop stopped (the bridge text); null - no errors. */
    val error: String? = null,
) {
    enum class Note { SIZE_DIFFERS, FPS_CAPPED, FPS_LOW, DROPS, BACKLOG, LINK_SLOW, PLACEHOLDER, ERROR }

    /** Discrepancies worth showing to a person; empty - what was asked was applied and runs so. */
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

    /** One line for the log, in English, so that tools read it too. */
    fun logLine(): String =
        "VIDEO CHECK requested=${reqW}x$reqH@$reqFps applied=${appW}x$appH@$appFps ${appKbps}kbps " +
            "encoder=${encoder ?: "-"} source=${if (placeholder) "placeholder" else "desktop"} " +
            "measured=${if (measFps < 0) "-" else "%.1f".format(java.util.Locale.ROOT, measFps)}fps ${if (measKbps < 0) "-" else measKbps}kbps " +
            "dropped=$dropped backlog=${backlogMs}ms write=${maxWriteMs}ms notes=${notes().joinToString(",")}${error?.let { " error=$it" } ?: ""}"

    companion object {
        /** Below this share of the applied rate - "runs slower than set". */
        const val FPS_LOW_RATIO = 0.8
        const val BACKLOG_MS = 300L
        /** A longer write - the head unit (or the cable/Wi-Fi) cannot keep up receiving. */
        const val LINK_SLOW_MS = 500L

        /** Rate and bitrate over the window; a window shorter than 500 ms is not measured (-1). */
        fun measure(frames: Long, bytes: Long, windowMs: Long): Pair<Double, Int> =
            if (windowMs < 500) -1.0 to -1
            else frames * 1000.0 / windowMs to (bytes * 8 / windowMs).toInt()
    }
}
