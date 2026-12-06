package com.autobridge.app.metrics

import android.os.SystemClock
import com.autobridge.app.AppLog
import java.util.Locale

/**
 * The measurement line (ADR 0135): `M <area> <event> key=value … t=<ms from the session start>` in the common log (file and
 * logcat only). One format for every area, so tools read numbers without a regex per log wording, and versions can be compared.
 * The Russian log lines stay as they are (ADR 0016); M lines are written next to them.
 *
 * Never in an M line: typed or dictated text (only its length), names, phone numbers, contacts, addresses, Wi-Fi names,
 * song or video titles, keys. Package names are allowed.
 */
object Metrics {
    const val SESSION = "session"
    const val LINK = "link"
    const val VIDEO = "video"
    const val RES = "res"
    const val APP = "app"
    const val UI = "ui"
    const val VOICE = "voice"
    const val UPDATE = "update"

    @Volatile var clock: () -> Long = { SystemClock.elapsedRealtime() }
    @Volatile var sink: (String) -> Unit = { AppLog.i(it, ui = false) }
    @Volatile private var t0 = 0L

    /** Battery level %, temperature °C and charging; set by the service (needs a Context), null - unknown. */
    data class Battery(val level: Int, val tempC: Double, val charging: Boolean, val currentMa: Double? = null)
    @Volatile var battery: () -> Battery? = { null }
    /** Phone memory: available MB and the low-memory flag; set by the service, null - unknown (ADR 0138). */
    @Volatile var memory: () -> Pair<Long, Boolean>? = { null }
    /** AutoBridge exits recorded by Android since the last call (UxLogic.exitName); read once at a session start. */
    @Volatile var exits: () -> List<String> = { emptyList() }
    /** Launcher frame durations (LauncherActivity), taken with each resource sample. */
    val frames = UxLogic.Frames()
    /** The head unit is not reading (LINK WEAK until LINK OK): optional work such as the pre-launch waits (ADR 0141). */
    @Volatile var linkWeak = false

    /** The current car session's summary; null - no session (events are still logged). */
    @Volatile var summary: SessionSummary? = null
        private set

    /** A car session started: t counts from now, a new summary collects it. */
    fun sessionStart(s: SessionSummary) {
        t0 = clock()
        summary = s
        ev(SESSION, "start", "transport" to s.transport, "app" to s.app, "device" to s.device, "sdk" to s.sdk)
        frames.take() // frames from before the session are not its own
        linkWeak = false
        for (e in runCatching { exits() }.getOrDefault(emptyList())) {
            s.exit(e)
            ev(SESSION, "exit", "reason" to e)
        }
    }

    /** The session ended: its summary line; the summary is returned for the JSON file and forgotten. */
    fun sessionEnd(reason: String): SessionSummary? {
        val s = summary ?: return null
        s.end(reason, sinceStart() / 1000)
        sink(s.line())
        summary = null
        return s
    }

    fun sinceStart(): Long = clock() - t0

    /** The running session as JSON with endReason "live" and its name for the report; null - no session. */
    fun live(): Pair<String, String>? {
        val s = summary ?: return null
        return MetricsStore.liveName(s) to s.liveJson(sinceStart() / 1000)
    }

    /** Link congestion changed the frame-rate cap (ADR 0142). */
    fun fpsCap(cap: Int, downs: Int) {
        summary?.fpsCap(cap, downs)
        ev(VIDEO, "fps-cap", "fps" to cap, "downs" to downs)
    }

    fun ev(area: String, event: String, vararg kv: Pair<String, Any?>) {
        sink(format(area, event, sinceStart(), kv.asList()))
    }

    fun format(area: String, event: String, tMs: Long, kv: List<Pair<String, Any?>>): String {
        val sb = StringBuilder("M ").append(area).append(' ').append(event)
        for ((k, v) in kv) sb.append(' ').append(k).append('=').append(value(v))
        return sb.append(" t=").append(tMs).toString()
    }

    /** One word: decimals with a dot, spaces and quotes escaped, a long value cut. */
    fun value(v: Any?): String {
        val s = when (v) {
            null -> "-"
            is Double -> if (v.isNaN()) "-" else String.format(Locale.ROOT, "%.1f", v)
            is Float -> if (v.isNaN()) "-" else String.format(Locale.ROOT, "%.1f", v)
            else -> v.toString()
        }.replace('\n', ' ')
        val cut = if (s.length > MAX_VALUE) s.take(MAX_VALUE) + "…" else s
        return if (cut.isEmpty() || cut.any { it == ' ' || it == '"' || it == '=' }) "\"" + cut.replace("\"", "'") + "\"" else cut
    }

    private const val MAX_VALUE = 120
}
