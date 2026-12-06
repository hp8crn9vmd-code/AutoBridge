// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.dex

/** Permission adoption changes permission checks, never Linux identity or display ownership. */
internal object DelegatedDesktopPolicy {
    const val ADD_TRUSTED_DISPLAY = "android.permission.ADD_TRUSTED_DISPLAY"
    const val INJECT_EVENTS = "android.permission.INJECT_EVENTS"
    const val REAL_GET_TASKS = "android.permission.REAL_GET_TASKS"

    fun requireOwner(processUid: Int, appUid: Int, callerUid: Int) {
        if (appUid % 100000 < 10000 || processUid != appUid || callerUid != appUid) {
            throw SecurityException("Служба рабочего стола доступна только собственному приложению")
        }
    }

    fun requirePermissions(trustedDisplay: Boolean, input: Boolean) {
        if (!trustedDisplay || !input) throw SecurityException("Доступ рабочего стола завершён; повторно запустите службу доступа")
    }

    fun requireMode(mode: Int) {
        DesktopModePolicy.requireMode(mode)
        require(mode != DesktopModePolicy.SAMSUNG_DEX) { "Эта служба поддерживает только Android Desktop; Samsung DeX не поддерживается" }
    }

    data class Component(val packageName: String, val className: String, val ownActivity: Boolean)

    fun desktopComponent(mode: Int, displayId: Int, appPackage: String): Component {
        requireMode(mode)
        require(displayId > 0) { "Запуск на основном экране запрещён" }
        EmbeddedDisplayPolicy.requirePackage(appPackage)
        return Component(appPackage, DesktopModePolicy.ANDROID_HOME_CLASS, true)
    }

    /**
     * [visible]: the task is on screen (TaskInfo.isVisible, API 32+); after moveTaskToBack it stays first in the list but is not visible.
     * [displayId]/[userId] = [UNKNOWN] if Android did not give them to the app (hidden TaskInfo fields).
     */
    data class Task(val displayId: Int, val userId: Int, val basePackage: String?, val topPackage: String?, val visible: Boolean = true,
        val visibleTypes: Int? = null)

    const val UNKNOWN = -1
    /** taskState: the app's task is gone from its display, a visible task of another package is on top there. */
    const val HANDED_OFF = 4
    /** WindowInsets.Type.statusBars(): the status bar bit in requestedVisibleTypes. */
    const val STATUS_BARS = 1

    /**
     * The top window of screen [id] is a visible task [packageName], and it hides the status bar (full-screen video):
     * 1 yes, 0 no, -1 unknown. Only for its own screen: a task with an unknown screen could be on the phone.
     */
    fun fullscreen(id: Int, userId: Int, packageName: String, permitted: Boolean, tasks: List<Task>?): Int {
        require(id > 0) { "Проверка основного экрана запрещена" }
        EmbeddedDisplayPolicy.requirePackage(packageName)
        if (!permitted || tasks == null) return -1
        val top = tasks.firstOrNull { it.displayId == id && it.userId == userId }
            ?: return if (tasks.any { it.displayId == UNKNOWN || it.userId == UNKNOWN }) -1 else 0
        if (top.topPackage != packageName || !top.visible) return 0
        val types = top.visibleTypes ?: return -1
        return if (types and STATUS_BARS == 0) 1 else 0
    }

    /**
     * null means unavailable/filtered, not an empty display. Never examine another display or user.
     * A task with an unknown display counts only by package: in practice an app has one task (a relaunch
     * reuses it), so the estimate holds as long as the same app is not also open on the phone screen.
     */
    fun taskState(id: Int, userId: Int, packageName: String, permitted: Boolean, tasks: List<Task>?): Int {
        require(id > 0) { "Проверка основного экрана запрещена" }
        EmbeddedDisplayPolicy.requirePackage(packageName)
        if (!permitted || tasks == null) return -1
        val owned = tasks.filter {
            if (it.displayId == UNKNOWN || it.userId == UNKNOWN) it.basePackage == packageName || it.topPackage == packageName
            else it.displayId == id && it.userId == userId
        }
        val first = owned.firstOrNull()
        return when {
            first?.topPackage == packageName -> if (first.visible) 2 else 3
            // the app's own task is visible on top with another package's activity over its root (the trampoline started
            // the Google app's assistant inside it): the app is what the user sees, not a background app to relaunch (ADR 0137)
            first != null && first.visible && first.displayId != UNKNOWN && first.basePackage == packageName -> 2
            owned.any { it.basePackage == packageName || it.topPackage == packageName } -> 1
            // own display, none of the app's tasks left, but a visible foreign task on top: the app handed its screen over
            // (Gemini's trampoline starts the Google app's assistant in a task of its own, ADR 0137); EmbedHost decides
            first != null && first.visible && first.displayId != UNKNOWN && first.topPackage != null -> HANDED_OFF
            else -> 0
        }
    }

    /**
     * Task packages of screen [id] for "Recents", newest first, without duplicates. null if permissions or the list are unavailable, or
     * if at least one task's screen or user was not recognized: otherwise phone screen packages would get into the list.
     */
    fun childPackages(id: Int, userId: Int, permitted: Boolean, tasks: List<Task>?): List<String>? {
        require(id > 0) { "Проверка основного экрана запрещена" }
        if (!permitted || tasks == null) return null
        if (tasks.any { it.displayId == UNKNOWN || it.userId == UNKNOWN }) return null
        return tasks.filter { it.displayId == id && it.userId == userId }
            .mapNotNull { it.basePackage ?: it.topPackage }.distinct()
    }
}

/** Every successful caller receives producer-release ACK, including concurrent/repeated destroy. */
internal class DelegatedShutdownGate {
    @Volatile var started = false
        private set
    private var failure: Throwable? = null

    fun requireOpen() {
        check(!started) { "Служба рабочего стола уже завершена" }
    }

    @Synchronized fun close(release: () -> Unit) {
        if (started) {
            failure?.let { throw it }
            return
        }
        started = true
        try { release() }
        catch (error: Throwable) {
            failure = error
            throw error
        }
    }
}
