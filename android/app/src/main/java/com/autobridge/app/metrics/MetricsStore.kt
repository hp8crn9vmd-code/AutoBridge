package com.autobridge.app.metrics

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** `session-<time>.json` files next to the logs (ADR 0135): the newest [KEEP] stay, the report zip takes them. */
object MetricsStore {
    const val KEEP = 30

    fun write(dir: File?, s: SessionSummary) {
        dir ?: return
        runCatching {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(s.startedAtMs))
            File(dir, "session-$stamp.json").writeText(s.json())
            files(dir).drop(KEEP).forEach { it.delete() }
        }
    }

    /** Name of the running session's snapshot in the report: `live-<time>.json`, the same stamp its final file will get. */
    fun liveName(s: SessionSummary): String = "live-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(s.startedAtMs)) + ".json"

    /** Session files, newest first. */
    fun files(dir: File?): List<File> =
        dir?.listFiles { f -> f.name.startsWith("session-") && f.name.endsWith(".json") }?.sortedByDescending { it.name } ?: emptyList()
}
