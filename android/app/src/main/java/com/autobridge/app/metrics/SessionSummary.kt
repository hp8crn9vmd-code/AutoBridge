package com.autobridge.app.metrics

import java.util.Locale

/**
 * Numbers of one car session (ADR 0135), collected from M events: written as the `M session summary` line and as
 * `session-<time>.json` next to the logs (shared in the report zip). Pure, thread-safe; no text the user typed or said.
 */
class SessionSummary(
    /** Wall-clock start, ms. */
    val startedAtMs: Long,
    val transport: String,
    val app: String,
    val device: String,
    val sdk: Int,
) {
    private var hu = "-"
    private var size = "-"
    private var huFps = 0
    private var firstVideoMs = -1L
    private val fps = ArrayList<Double>()
    private val kbps = ArrayList<Int>()
    private var dropped = 0L
    private var maxBacklogMs = 0L
    private var maxWriteMs = 0L
    private var encoder = "-"
    private var cpuMax = 0
    private var heapMaxMb = 0L
    private var nativeMaxMb = 0L
    private var touchP50 = -1L
    private var touchP95 = -1L
    private var thermalMax = "-"
    private val opens = LinkedHashMap<String, MutableList<Long>>()
    private val gone = LinkedHashMap<String, Int>()
    private val relaunched = LinkedHashMap<String, Int>()
    private var batteryFirst = -1
    private var batteryFirstS = 0L
    private var batteryLast = -1
    private var batteryLastS = 0L
    private var batteryTempMax = -1.0
    private var batterySamples = 0
    private var chargingSamples = 0
    private val screens = LinkedHashMap<String, Int>()
    private var resumes = 0
    private var voiceTries = 0
    private var voiceOk = 0
    private val voiceErrors = LinkedHashMap<Int, Int>()
    private var reason = "-"
    private var durationS = 0L
    // user experience (ADR 0138)
    private var layout = "-"
    private val navMs = ArrayList<Double>()
    private val dockTaps = LinkedHashMap<String, Int>()
    private var splitToggles = 0
    private val resizeMs = ArrayList<Double>()
    private val firstFrameMs = ArrayList<Double>()
    private var warmOpens = 0
    private var coldOpens = 0
    private var reopens = 0
    private var handoffs = 0
    private val touchDropped = LinkedHashMap<String, Int>()
    private var touchSlow = 0
    private var touchSamples = 0
    private var uiFrames = 0L
    private var uiJank = 0
    private var uiFreezes = 0
    private var uiFrameMaxMs = 0L
    private val exits = LinkedHashMap<String, Int>()
    private var memAvailMinMb = -1L
    private var memLowSamples = 0
    private val trims = LinkedHashMap<String, Int>()
    private val currentMa = ArrayList<Double>()
    private var phoneUnlocks = 0
    private var phoneScreenOnS = 0L
    private var conflicts = 0
    private var spaceCopies = 0
    private var prewarms = 0
    private var prewarmsOk = 0
    private var fpsDowns = 0
    private var parkAdopts = 0
    private var parkMisses = 0
    private var fpsCapMin = -1

    @Synchronized fun headUnit(name: String) { hu = name }
    @Synchronized fun videoInit(w: Int, h: Int, fps: Int) { size = "${w}x$h"; huFps = fps }
    @Synchronized fun firstVideo(ms: Long) { if (firstVideoMs < 0) firstVideoMs = ms }

    /** One video window (every 5 s). */
    @Synchronized fun video(fps: Double, kbps: Int, dropped: Long, backlogMs: Long, writeMs: Long, encoder: String?) {
        if (fps >= 0) this.fps.add(fps)
        if (kbps >= 0) this.kbps.add(kbps)
        this.dropped = maxOf(this.dropped, dropped)
        maxBacklogMs = maxOf(maxBacklogMs, backlogMs)
        maxWriteMs = maxOf(maxWriteMs, writeMs)
        if (encoder != null) this.encoder = encoder
    }

    /** ADR 0144: a car window got back (or did not) the display parked at the last disconnect. */
    @Synchronized fun parkAdopted() { parkAdopts++ }
    @Synchronized fun parkMissed() { parkMisses++ }

    /** The frame rate was capped for link congestion (ADR 0142): [cap] the new cap, [downs] steps down so far. */
    @Synchronized fun fpsCap(cap: Int, downs: Int) {
        fpsDowns = downs
        if (fpsCapMin < 0 || cap < fpsCapMin) fpsCapMin = cap
    }

    /** One resource sample (every 30 s); touch -> frame is the session's running median/p95, -1 - none yet. */
    @Synchronized fun resources(cpu: Int, heapMb: Long, nativeMb: Long, touchP50: Long, touchP95: Long, thermal: String) {
        cpuMax = maxOf(cpuMax, cpu)
        heapMaxMb = maxOf(heapMaxMb, heapMb)
        nativeMaxMb = maxOf(nativeMaxMb, nativeMb)
        if (touchP50 >= 0) { this.touchP50 = touchP50; this.touchP95 = touchP95 }
        if (THERMAL.indexOf(thermal) > THERMAL.indexOf(thermalMax)) thermalMax = thermal
    }

    /** A confirmed open: [ms] from the first launch to "on screen", [launches] - launches it took (2+ - the app needed a relaunch). */
    @Synchronized fun appOpen(pkg: String, ms: Long, launches: Int = 1) {
        opens.getOrPut(pkg) { ArrayList() }.add(ms)
        if (launches > 1) relaunched[pkg] = (relaunched[pkg] ?: 0) + 1
    }

    /** A battery sample: level %, temperature °C, charging. */
    @Synchronized fun battery(level: Int, tempC: Double, charging: Boolean, atS: Long) {
        if (level < 0) return
        if (batteryFirst < 0) { batteryFirst = level; batteryFirstS = atS }
        batteryLast = level; batteryLastS = atS
        if (tempC > batteryTempMax) batteryTempMax = tempC
        if (charging) chargingSamples++
        batterySamples++
    }

    /** Battery percent lost per hour while not charging most of the time; null - too short or charging. */
    private fun drainPerHour(): Double? {
        val dt = batteryLastS - batteryFirstS
        if (batteryFirst < 0 || dt < 600 || chargingSamples * 2 > batterySamples) return null
        return (batteryFirst - batteryLast) * 3600.0 / dt
    }
    @Synchronized fun appGone(pkg: String) { gone[pkg] = (gone[pkg] ?: 0) + 1 }
    @Synchronized fun screen(name: String) { screens[name] = (screens[name] ?: 0) + 1 }
    @Synchronized fun resumed() { resumes++ }

    @Synchronized fun voice(ok: Boolean, error: Int) {
        voiceTries++
        if (ok) voiceOk++ else voiceErrors[error] = (voiceErrors[error] ?: 0) + 1
    }

    // --- user experience (ADR 0138) ---

    /** Car screen geometry and dock as `WxH@dpi side icon=…`; the last one counts. */
    @Synchronized fun layout(value: String) { layout = value }
    /** Tap/go -> the new launcher screen drawn. */
    @Synchronized fun nav(ms: Long) { if (ms >= 0) navMs.add(ms.toDouble()) }
    @Synchronized fun dockTap(kind: String) { dockTaps[kind] = (dockTaps[kind] ?: 0) + 1 }
    @Synchronized fun splitToggled() { splitToggles++ }
    /** One car window resize call (split on/off, dock side), ms. */
    @Synchronized fun resized(ms: Long) { if (ms >= 0) resizeMs.add(ms.toDouble()) }
    /** Open -> the first frame of the app in the car window, ms. */
    @Synchronized fun firstFrame(ms: Long) { if (ms >= 0) firstFrameMs.add(ms.toDouble()) }
    /** The app's task already existed when it was launched (warm) or not (cold). */
    @Synchronized fun openKind(warm: Boolean) { if (warm) warmOpens++ else coldOpens++ }
    @Synchronized fun reopened() { reopens++ }
    @Synchronized fun handedOff() { handoffs++ }
    @Synchronized fun touchDropped(why: String) { touchDropped[why] = (touchDropped[why] ?: 0) + 1 }
    /** Running touch -> frame counts: [slow] of [samples] took over a second. */
    @Synchronized fun touches(slow: Int, samples: Int) { touchSlow = slow; touchSamples = samples }
    /** Launcher frames since the last sample: [jank] over 50 ms, [freezes] over 700 ms, the longest [maxMs]. */
    @Synchronized fun uiFrames(frames: Long, jank: Int, freezes: Int, maxMs: Long) {
        uiFrames += frames; uiJank += jank; uiFreezes += freezes; uiFrameMaxMs = maxOf(uiFrameMaxMs, maxMs)
    }
    /** A process exit of AutoBridge recorded by Android since the last session (crash, anr, low-memory, …). */
    @Synchronized fun exit(reason: String) { exits[reason] = (exits[reason] ?: 0) + 1 }
    /** Phone memory: available MB and Android's low-memory flag. */
    @Synchronized fun memory(availMb: Long, low: Boolean) {
        if (availMb >= 0 && (memAvailMinMb < 0 || availMb < memAvailMinMb)) memAvailMinMb = availMb
        if (low) memLowSamples++
    }
    @Synchronized fun trim(level: String) { trims[level] = (trims[level] ?: 0) + 1 }
    /** Battery current, mA, positive while discharging (normalised by the caller). */
    @Synchronized fun current(ma: Double) { currentMa.add(ma) }
    /** The phone was unlocked during the car session (it is being used in the hand). */
    @Synchronized fun phoneUnlocked() { phoneUnlocks++ }
    @Synchronized fun phoneScreenOn(seconds: Long) { if (seconds > 0) phoneScreenOnS += seconds }
    /** A car app's task turned up on the phone screen and was brought back. */
    @Synchronized fun conflict() { conflicts++ }
    /** A car window used the app's copy from a work profile / Private Space (ADR 0129). */
    @Synchronized fun spaceCopy() { spaceCopies++ }
    /** A dock app pre-launched at connection (ADR 0140), [ok] - its task came up. */
    @Synchronized fun prewarmed(ok: Boolean) { prewarms++; if (ok) prewarmsOk++ }

    /**
     * One number per session for quick comparison, 0..100, higher is better: starts at 100 and loses points for freezes,
     * slow touches, apps that vanished, relaunches, slow opens and crashes. Only a trend indicator; the parts are in "ux".
     */
    @Synchronized fun uxScore(): Int {
        var score = 100.0
        score -= minOf(25.0, uiFreezes * 5.0)
        if (touchSamples > 0) score -= minOf(20.0, touchSlow * 100.0 / touchSamples)
        score -= minOf(20.0, gone.values.sum() * 4.0)
        score -= minOf(10.0, relaunched.values.sum() * 2.0)
        val open = pct(opens.values.flatten().map { it.toDouble() }, 50)
        if (open != null && open > 1000) score -= minOf(10.0, (open - 1000) / 200)
        score -= minOf(15.0, (exits["crash"] ?: 0) * 10.0 + (exits["anr"] ?: 0) * 10.0 + (exits["crash-native"] ?: 0) * 10.0)
        return score.coerceIn(0.0, 100.0).toInt()
    }

    @Synchronized fun end(reason: String, durationS: Long) { this.reason = reason; this.durationS = durationS }

    /** JSON of a session still running, as if it ended now with reason "live" (the report's live-*.json); the session goes on. */
    @Synchronized fun liveJson(durationS: Long): String {
        val r = reason
        val d = this.durationS
        end(LIVE, durationS)
        try { return json() } finally { reason = r; this.durationS = d }
    }

    /** The `M session summary` line: the numbers a version comparison needs first. */
    @Synchronized fun line(): String = Metrics.format(Metrics.SESSION, "summary", durationS * 1000, listOf(
        "durS" to durationS, "why" to reason, "transport" to transport, "hu" to hu, "size" to size,
        "firstVideoMs" to firstVideoMs, "fpsP50" to pct(fps, 50), "fpsP5" to pct(fps, 5), "kbpsP50" to pct(kbps.map { it.toDouble() }, 50),
        "dropped" to dropped, "backlogMaxMs" to maxBacklogMs, "writeMaxMs" to maxWriteMs, "fpsDowns" to fpsDowns, "fpsCapMin" to fpsCapMin,
        "touchP50" to touchP50, "touchP95" to touchP95, "cpuMax" to cpuMax, "heapMaxMb" to heapMaxMb, "thermalMax" to thermalMax,
        "appOpens" to opens.values.sumOf { it.size }, "appOpenP50" to pct(opens.values.flatten().map { it.toDouble() }, 50),
        "appGone" to gone.values.sum(), "appRelaunched" to relaunched.values.sum(), "resumes" to resumes, "voice" to "$voiceOk/$voiceTries",
        "battStart" to batteryFirst, "battEnd" to batteryLast, "battTempMax" to batteryTempMax.takeIf { it >= 0 }, "drainPerH" to drainPerHour(),
        "ux" to uxScore(), "navP50" to pct(navMs, 50), "firstFrameP50" to pct(firstFrameMs, 50), "uiFreezes" to uiFreezes, "uiJank" to uiJank,
        "touchSlow" to touchSlow, "touchDropped" to touchDropped.values.sum(), "exits" to exits.values.sum(), "memAvailMinMb" to memAvailMinMb,
        "currentMa" to currentMa.takeIf { it.isNotEmpty() }?.average(), "phoneUnlocks" to phoneUnlocks, "conflicts" to conflicts,
        "parkAdopts" to parkAdopts, "parkMisses" to parkMisses,
    ))

    @Synchronized fun json(): String {
        val sb = StringBuilder("{\n")
        fun field(k: String, v: Any?, last: Boolean = false) {
            sb.append("  \"").append(k).append("\": ").append(jsonValue(v)).append(if (last) "\n" else ",\n")
        }
        field("schema", SCHEMA)
        field("app", app); field("device", device); field("sdk", sdk)
        field("startedAtMs", startedAtMs); field("durationS", durationS); field("endReason", reason)
        field("transport", transport); field("headUnit", hu); field("videoSize", size); field("headUnitFps", huFps)
        field("firstVideoMs", firstVideoMs)
        field("video", linkedMapOf("encoder" to encoder, "samples" to fps.size,
            "fpsP50" to pct(fps, 50), "fpsP5" to pct(fps, 5), "fpsMin" to fps.minOrNull(),
            "kbpsP50" to pct(kbps.map { it.toDouble() }, 50), "kbpsMax" to kbps.maxOrNull(),
            "dropped" to dropped, "backlogMaxMs" to maxBacklogMs, "writeMaxMs" to maxWriteMs,
            "fpsDowns" to fpsDowns, "fpsCapMin" to fpsCapMin))
        field("resources", linkedMapOf("cpuMaxPct" to cpuMax, "heapMaxMb" to heapMaxMb, "nativeMaxMb" to nativeMaxMb,
            "touchToFrameP50Ms" to touchP50, "touchToFrameP95Ms" to touchP95, "thermalMax" to thermalMax))
        field("apps", opens.keys.union(gone.keys).associateWith { pkg ->
            val t = opens[pkg].orEmpty().map { it.toDouble() }
            linkedMapOf("opens" to t.size, "openP50Ms" to pct(t, 50), "openMaxMs" to t.maxOrNull(), "gone" to (gone[pkg] ?: 0),
                "relaunched" to (relaunched[pkg] ?: 0))
        })
        field("battery", linkedMapOf("startPct" to batteryFirst, "endPct" to batteryLast, "tempMaxC" to batteryTempMax.takeIf { it >= 0 },
            "chargingShare" to if (batterySamples == 0) null else chargingSamples.toDouble() / batterySamples, "drainPctPerHour" to drainPerHour()))
        field("screens", screens)
        field("resumes", resumes)
        field("voice", linkedMapOf("tries" to voiceTries, "ok" to voiceOk, "errors" to voiceErrors.mapKeys { it.key.toString() }))
        field("ux", linkedMapOf("score" to uxScore(), "layout" to layout,
            "navP50Ms" to pct(navMs, 50), "navP95Ms" to pct(navMs, 95), "navs" to navMs.size, "dockTaps" to dockTaps,
            "splitToggles" to splitToggles, "resizeP50Ms" to pct(resizeMs, 50), "resizeMaxMs" to resizeMs.maxOrNull(),
            "firstFrameP50Ms" to pct(firstFrameMs, 50), "firstFrameP95Ms" to pct(firstFrameMs, 95),
            "warmOpens" to warmOpens, "coldOpens" to coldOpens, "reopens" to reopens, "handoffs" to handoffs,
            "touchSlow" to touchSlow, "touchSamples" to touchSamples, "touchDropped" to touchDropped,
            "uiFrames" to uiFrames, "uiJank" to uiJank, "uiFreezes" to uiFreezes, "uiFrameMaxMs" to uiFrameMaxMs,
            "exits" to exits, "memAvailMinMb" to memAvailMinMb.takeIf { it >= 0 }, "memLowSamples" to memLowSamples, "trims" to trims,
            "currentAvgMa" to currentMa.takeIf { it.isNotEmpty() }?.average(), "phoneUnlocks" to phoneUnlocks,
            "phoneScreenOnS" to phoneScreenOnS, "conflicts" to conflicts, "spaceCopies" to spaceCopies,
            "prewarms" to prewarms, "prewarmsOk" to prewarmsOk, "parkAdopts" to parkAdopts, "parkMisses" to parkMisses), last = true)
        return sb.append("}\n").toString()
    }

    companion object {
        const val SCHEMA = 2
        /** endReason of a live snapshot (the session had not ended when the report was made). */
        const val LIVE = "live"
        /** ThermalThrottle / SessionThermal names from cool to hot; unknown names do not raise the maximum. */
        private val THERMAL = listOf("-", "NONE", "NORMAL", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")

        /** Nearest-rank percentile; null - no samples. */
        fun pct(values: List<Double>, p: Int): Double? {
            if (values.isEmpty()) return null
            val s = values.sorted()
            val rank = Math.ceil(p / 100.0 * s.size).toInt().coerceIn(1, s.size)
            return s[rank - 1]
        }

        fun jsonValue(v: Any?): String = when (v) {
            null -> "null"
            is Double -> if (v.isNaN() || v.isInfinite()) "null" else String.format(Locale.ROOT, "%.1f", v)
            is Number, is Boolean -> v.toString()
            is Map<*, *> -> v.entries.joinToString(", ", "{", "}") { (k, x) -> quote(k.toString()) + ": " + jsonValue(x) }
            else -> quote(v.toString())
        }

        private fun quote(s: String): String {
            val sb = StringBuilder("\"")
            for (c in s) when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c < ' ' -> sb.append(String.format(Locale.ROOT, "\\u%04x", c.code))
                else -> sb.append(c)
            }
            return sb.append('"').toString()
        }
    }
}
