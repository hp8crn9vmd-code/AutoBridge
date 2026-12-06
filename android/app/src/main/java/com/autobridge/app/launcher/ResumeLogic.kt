package com.autobridge.app.launcher

/**
 * "Resume after reconnect" (ADR 0131): the car screen opens again on the map or app it showed when the
 * session ended, if the break was short. Pure logic; storage is [LauncherPrefs.resumeArea]/[LauncherPrefs.resumeAtMs].
 */
internal object ResumeLogic {
    /** A longer break is a new trip: start from home. */
    const val MAX_GAP_MS = 30 * 60 * 1000L

    private const val NAV = "nav"
    private const val APP = "app:"

    /** Stored form of [area]; null - nothing to resume (home and launcher screens such as settings). */
    fun encode(area: Area): String? = when (area) {
        Area.Navigator -> NAV
        is Area.App -> APP + area.ref.key
        else -> null
    }

    /**
     * The area to open on a fresh start, or null to stay home. [saved] and [savedAtMs] come from the last session,
     * [nowMs] is wall-clock time; [navigator] is the effective navigator package, [apps] the launchable components ("pkg/cls" keys).
     */
    fun decide(saved: String?, savedAtMs: Long, nowMs: Long, navigator: String?, apps: Set<String>): Area? {
        if (saved == null || savedAtMs <= 0L) return null
        val gap = nowMs - savedAtMs
        if (gap < 0 || gap > MAX_GAP_MS) return null
        if (saved == NAV) return if (navigator != null && apps.any { it.startsWith("$navigator/") }) Area.Navigator else null
        if (!saved.startsWith(APP)) return null
        val ref = AppRef.parse(saved.removePrefix(APP)) ?: return null
        if (ref.key !in apps) return null
        return if (ref.pkg == navigator) Area.Navigator else Area.App(ref)
    }
}
