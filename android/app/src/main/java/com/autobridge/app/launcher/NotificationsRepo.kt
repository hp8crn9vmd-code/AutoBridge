package com.autobridge.app.launcher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.autobridge.app.AppLog
import com.autobridge.app.notify.HeadswapNotificationListener
import kotlin.math.max

/** A list entry with images: [avatar] - the sender (circle), [appIcon] - the app icon. */
class NotifItem(
    val entry: NotifEntry,
    val appLabel: String,
    val avatar: ImageBitmap?,
    val appIcon: ImageBitmap?,
) {
    val key: String get() = entry.key
}

/** The tab currently on screen; [seq] tells one appearance from another (the timer starts by it). */
class HeadsUp(val item: NotifItem, val seq: Int)

/**
 * Phone notifications for the HU screen. Written by the listener ([HeadswapNotificationListener]) and the user (UI), all from the main
 * thread. Only the package and count go to the log: no text, senders or keys.
 */
internal object NotificationsRepo {
    /** Newest on top. */
    var items by mutableStateOf<List<NotifItem>>(emptyList())
        private set
    var headsUp by mutableStateOf<HeadsUp?>(null)
        private set
    var shadeOpen by mutableStateOf(false)
        private set
    /** The shade row expanded in full; one. */
    var expandedKey by mutableStateOf<String?>(null)
        private set

    /** "Notifications" in settings. Also read by the listener, for which the launcher may not have started yet: [configure]. */
    @Volatile var enabled = true
        private set
    private var seq = 0
    /**
     * How many notification overlays are in the composition now (activity instances overlap on recreation, hence a counter).
     * The listener is bound even without a car, while the tab timer and shade live in the overlay: while there is none, the tab is not released,
     * and when the last one goes away the tab and shade are reset, so old items do not slide out on the next connection.
     */
    private var screens = 0


    /** Turn reception on or off; turning off erases everything accumulated. Main thread. */
    fun setEnabled(on: Boolean) {
        if (enabled == on) return
        enabled = on
        if (on) HeadswapNotificationListener.resync()
        else { items = emptyList(); headsUp = null; shadeOpen = false; expandedKey = null }
    }

    /** From the listener, before the launcher has read the settings. */
    fun configure(ctx: Context) { setEnabled(LauncherPrefs(ctx).notifications) }

    /** Initial fill (listener connection): no tab. Entries the system no longer has are removed. */
    fun sync(fresh: List<NotifItem>) {
        if (!enabled) return
        val byKey = fresh.associateBy { it.key }
        items = NotificationsLogic.sorted(fresh.map { it.entry }).take(NotificationsLogic.MAX_ITEMS).mapNotNull { byKey[it.key] }
        if (headsUp != null && items.none { it.key == headsUp?.item?.key }) headsUp = null
        if (expandedKey != null && items.none { it.key == expandedKey }) expandedKey = null
        if (items.isEmpty()) shadeOpen = false
        AppLog.i("NOTIFY список: ${items.size}", false)
    }

    /** A notification arrived or was updated. */
    fun post(item: NotifItem) {
        if (!enabled) return
        val prev = items.firstOrNull { it.key == item.key }
        val byKey = (items + item).associateBy { it.key }
        items = NotificationsLogic.upsert(items.map { it.entry }, item.entry).mapNotNull { byKey[it.key] }
        if (NotificationsLogic.shouldHeadsUp(prev?.entry, item.entry, initial = false, shadeOpen = shadeOpen, onScreen = screens > 0)) {
            headsUp = HeadsUp(item, ++seq)
            AppLog.i("NOTIFY язычок: ${item.entry.pkg}", false)
        } else if (headsUp?.item?.key == item.key) {
            headsUp = HeadsUp(item, headsUp!!.seq) // the same show, fresh content
        }
    }

    /** The system removed the notification (or we did ourselves via [dismiss]). */
    fun removed(key: String) {
        if (items.none { it.key == key }) return
        items = items.filter { it.key != key }
        if (headsUp?.item?.key == key) headsUp = null
        if (expandedKey == key) expandedKey = null
        if (items.isEmpty()) shadeOpen = false
    }

    /** × or swipe: remove on the phone too. */
    fun dismiss(key: String) {
        HeadswapNotificationListener.cancel(listOf(key))
        removed(key)
    }



    /** Open the shade; [expand] - the row to expand right away (tap on the tab). */
    fun openShade(expand: String? = null) {
        if (items.isEmpty()) return
        shadeOpen = true
        headsUp = null
        expandedKey = expand?.takeIf { k -> items.any { it.key == k } }
    }

    fun closeShade() { shadeOpen = false; expandedKey = null }


    /** "Open in <App>": the package's launcher entry from the launcher catalog; no entry - null and no button. */
    fun launchRef(pkg: String): AppRef? =
        LauncherModel.catalog.firstOrNull { it.packageName == pkg }?.let { AppRef(it.packageName, it.className) }

    fun open(item: NotifItem) {
        val ref = launchRef(item.entry.pkg) ?: return
        dismiss(item.key)
        closeShade()
        LauncherActions.openApp(ref)
    }
}
