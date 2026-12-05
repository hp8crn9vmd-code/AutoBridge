package com.autobridge.app.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.autobridge.app.AppLog
import com.autobridge.app.dex.DexPrefs

/**
 * Third-party launcher mode: the [EmbedHost.app] window above our navigation panel. The HU display still belongs to
 * LauncherActivity, so a choice change and the HOME button reach it as onNewIntent. Everything on the main thread.
 */
internal object ForeignActions {
    private val model get() = LauncherModel

    /**
     * Re-read DexPrefs.desktopComponent (onCreate, onNewIntent, onResume, stand). [goHome] also means "Home"
     * (HU HOME, choice change in settings); without it the launcher of an already running mode is left alone.
     * [displayId] - the HU display: rollback and history apply within one session.
     */
    fun reload(ctx: Context, displayId: Int, goHome: Boolean) {
        if (displayId != model.foreignDisplay) {
            model.foreignDisplay = displayId
            model.recentsHistory = emptyList()
            model.recentsOpen = false
        }
        val component = DexPrefs(ctx).desktopComponent
        val changed = component != model.foreignSeen
        if (changed) {
            model.foreignSeen = component
            model.foreignBroken = null // new choice: try again
            model.recentsHistory = emptyList()
        }
        val ref = component?.let(AppRef::parse)
        val usable = ref != null && desktopUsable(ctx, ref)
        val resolved = ForeignDesktop.resolve(component, usable, model.foreignBroken, displayId)
        if (changed && component != null && resolved == null) {
            AppLog.i("LAUNCHER чужой лаунчер $component: ${if (usable) "уже не стартовал на этом экране" else "пакета или входа нет"}, " +
                "показываю свой рабочий стол", false)
        }
        val previous = model.foreign
        if (resolved == null) {
            if (previous != null) leave(if (component == null) "выбран AutoBridge" else "лаунчер недоступен")
            return
        }
        if (resolved != previous) {
            AppLog.i("LAUNCHER чужой лаунчер ${resolved.key} в окне над панелью навигации", false)
            model.foreign = resolved
            model.areaRect = null // the window is recomputed for the new layout
            model.area = Area.Home
            home()
        } else if (goHome) home()
    }

    /** The package exists, is enabled and opens the same way the window registry will launch it: an exported LAUNCHER entry of exactly this class. */
    private fun desktopUsable(ctx: Context, ref: AppRef): Boolean = runCatching {
        ctx.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ref.pkg), 0,
        ).any {
            val a = it.activityInfo
            a != null && ComponentName(a.packageName, a.name).flattenToString() == ComponentName(ref.pkg, ref.cls).flattenToString() &&
                a.exported && a.applicationInfo.enabled // a.enabled - from the manifest, false for an alias enabled at runtime
        }
    }.getOrDefault(false)

    /**
     * ● : the launcher over everything open in the window. If another app is in the window now, the window key changes and the launch
     * goes the regular way (the slot already tracks the launcher); if the launcher is already in the window - check its task, relaunch
     * only when it is not on top. refresh is not called together with the key change: on the worker thread it would read the old key.
     */
    fun home() {
        val ref = model.foreign ?: return
        model.recentsOpen = false
        if (EmbedHost.app.status == EmbedStatus.FAILED) {
            // a previous FAILED must not immediately roll back a new attempt: the status is reset before the layer sees it
            EmbedHost.app.status = EmbedStatus.CONNECTING
            EmbedHost.retry(EmbedHost.app)
        }
        if (model.appKey != ref.key) {
            model.starting = model.packageLabel(ref.pkg)
            model.appKey = ref.key
        } else EmbedHost.refresh(EmbedHost.app)
    }

    /** A panel button press or the HU hardware Back. */
    fun press(key: ForeignDesktop.NavKey) {
        AppLog.i("LAUNCHER панель: $key, недавние=${model.recentsOpen}, окно=${EmbedHost.app.pkg}", false)
        when (ForeignDesktop.press(key, model.recentsOpen)) {
            ForeignDesktop.NavStep.BACK_IN_WINDOW -> EmbedHost.back(EmbedHost.app) { backClosed() }
            ForeignDesktop.NavStep.CLOSE_RECENTS -> model.recentsOpen = false
            ForeignDesktop.NavStep.RAISE_LAUNCHER -> if (model.launchDebounce.allow(model.now())) home()
            ForeignDesktop.NavStep.OPEN_RECENTS -> openRecents()
        }
    }

    /** Back took the task out of the root: if it was the launcher or an app opened from "Recents" - the launcher again, once per press. */
    fun backClosed() {
        model.launchLock.finish()
        model.starting = null
        home()
    }

    /** The task in the window disappeared by itself (process killed, Back not ours): the launcher is relaunched, no rollback needed. */
    fun gone() {
        AppLog.i("LAUNCHER задача в окне пропала (${EmbedHost.app.pkg}), поднимаю лаунчер", false)
        home()
    }


    /** Go to our desktop: the third-party launcher window is released (it holds one of two leases). */
    private fun leave(why: String) {
        AppLog.i("LAUNCHER выход из режима чужого лаунчера: $why", false)
        model.foreign = null
        model.areaRect = null
        model.recentsOpen = false
        model.recents = null
        model.starting = null
        model.launchLock.finish()
        model.appKey = null
        model.home()
    }

    // --- "Recents" ---

    private fun openRecents() {
        val ref = model.foreign ?: return
        model.recents = null
        model.recentsOpen = true
        EmbedHost.taskPackages(EmbedHost.app) { packages ->
            if (packages != null) model.recentsHistory = ForeignDesktop.mergeHistory(model.recentsHistory, packages)
            model.recents = ForeignDesktop.recents(model.recentsHistory, packages != null, ref.pkg, model.catalog)
            AppLog.i("LAUNCHER недавние: задач на экране=${packages?.size ?: "неизвестно"}, в списке=${model.recents?.size}", false)
        }
    }

}
