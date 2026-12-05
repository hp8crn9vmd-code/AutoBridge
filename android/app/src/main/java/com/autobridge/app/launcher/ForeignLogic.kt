package com.autobridge.app.launcher

import com.autobridge.app.desktop.DesktopAppCatalog

/**
 * A third-party launcher (DexPrefs.desktopComponent) in a child window above our "Back / Home / Recents" panel:
 * desktop choice, button actions, protection against a relaunch loop and the contents of "Recents". No Android and Compose.
 */
internal object ForeignDesktop {
    /** How many packages the session history remembers. */
    const val HISTORY_MAX = 30

    enum class NavKey { BACK, HOME, RECENTS }

    enum class NavStep {
        /** Back into the child window (the launcher's task closed - the caller relaunches it, once). */
        BACK_IN_WINDOW,
        CLOSE_RECENTS,
        /** Bring the launcher above everything open in the window; "Recents" closes. */
        RAISE_LAUNCHER,
        OPEN_RECENTS,
    }

    /** What to do on a panel button; [recentsOpen] - the "Recents" overlay is on screen now. */
    fun press(key: NavKey, recentsOpen: Boolean): NavStep = when (key) {
        NavKey.BACK -> if (recentsOpen) NavStep.CLOSE_RECENTS else NavStep.BACK_IN_WINDOW
        NavKey.HOME -> NavStep.RAISE_LAUNCHER
        NavKey.RECENTS -> if (recentsOpen) NavStep.CLOSE_RECENTS else NavStep.OPEN_RECENTS
    }

    /**
     * The effective third-party launcher: the choice from settings while its entry is usable ([usable]) and rollback is not on for this same HU screen.
     * null - our desktop runs (launcher not chosen, gone, disabled or rolled back).
     */
    fun resolve(component: String?, usable: Boolean, brokenKey: String?, displayId: Int): AppRef? {
        val ref = AppRef.parse(component ?: return null) ?: return null
        if (!usable || brokenKey == brokenKey(ref, displayId)) return null
        return ref
    }

    /** Rollback mark: the same launcher on the same HU screen is not tried again; a new session or a new choice - try. */
    fun brokenKey(ref: AppRef, displayId: Int): String = "${ref.key}@$displayId"

    /**
     * Rollback to our desktop is needed only if the launcher did not start: the window went to FAILED while the launcher was in it.
     * A launcher that crashed after start is not replaced: ● and ◀ relaunch it. FAILED of an app from "Recents" is not a rollback,
     * we just bring up the launcher.
     */
    fun afterWindowFailed(trackedIsLauncher: Boolean): Failed = if (trackedIsLauncher) Failed.FALLBACK else Failed.RAISE_LAUNCHER

    enum class Failed { FALLBACK, RAISE_LAUNCHER }

    /** Session history: a fresh snapshot of the screen tasks ([current], null - unknown) first, then the previous one. */
    fun mergeHistory(history: List<String>, current: List<String>?): List<String> =
        ((current ?: emptyList()) + history).distinct().take(HISTORY_MAX)

    /**
     * "Recents": session history packages that have an entry in the catalog, without the launcher itself (the catalog already
     * filtered out our package). [known] - the screen task list was obtained: then an empty result is honestly empty. If not and
     * there is no history - a fallback: all catalog apps (one entry per package).
     */
    fun recents(history: List<String>, known: Boolean, launcherPkg: String, catalog: List<DesktopAppCatalog.Entry>): List<AppRef> {
        val entries = catalog.filter { it.packageName != launcherPkg }.distinctBy { it.packageName }
        val byPackage = entries.associateBy { it.packageName }
        val used = history.mapNotNull { byPackage[it] }
        val list = if (known || used.isNotEmpty()) used else entries
        return list.map { AppRef(it.packageName, it.className) }
    }
}
