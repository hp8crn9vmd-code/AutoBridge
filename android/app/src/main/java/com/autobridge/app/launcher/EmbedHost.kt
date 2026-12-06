package com.autobridge.app.launcher

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autobridge.app.AppLog
import com.autobridge.app.aa.TouchPoint
import com.autobridge.app.carapp.CarAppCatalog
import com.autobridge.app.carapp.CarAppHost
import com.autobridge.app.carapp.CarAppTarget
import com.autobridge.app.dex.DexState
import com.autobridge.app.embed.EmbeddedSessionRegistry

internal enum class EmbedStatus { IDLE, CONNECTING, STARTING, READY, FAILED }

/** One child screen: navigator, "current app" or the Alice panel. The registry limit is 3 windows, so there are exactly three slots. */
internal class EmbedSlot(val name: String) {
    private var statusValue by mutableStateOf(EmbedStatus.IDLE)

    /** State for the UI; written from the worker thread. Changes go to the log: they show what the layer was displaying. */
    var status: EmbedStatus
        get() = statusValue
        set(value) {
            if (value == statusValue) return
            AppLog.i("EMBED $name: статус $statusValue -> $value", false)
            statusValue = value
        }

    /** Desired content "package/class" and display size in px; null - no window needed. */
    @Volatile var wantKey: String? = null
    @Volatile var wantW = 0
    @Volatile var wantH = 0
    /** Full-screen size: the surface of our own Car App host is always like that, the card shows a crop of it. */
    @Volatile var fullW = 0
    @Volatile var fullH = 0
    private var carHostValue by mutableStateOf(false)
    /** The window is drawn by our own Car App host (nav only). Written from the worker thread. */
    var carHost: Boolean
        get() = carHostValue
        set(value) { if (value != carHostValue) carHostValue = value }
    /** Touches are forwarded into the window (not in the navigator card: tap = expand). */
    @Volatile var interactive = false

    // The surface belongs to the slot, not to the TextureView: when the Activity is recreated the texture stays
    // alive under a running producer (onSurfaceTextureDestroyed returns false).
    val lock = Any()
    var texture: SurfaceTexture? = null
    var textureDisplay = -1
    /** Changing the value recreates the layer's TextureView: a fresh texture without the old producer (restart button). */
    var textureGen by mutableIntStateOf(0)

    // Worker thread only.
    var surface: Surface? = null
    var handle = -1
    var token: Binder? = null
    var leaseDisplay = -1
    @Volatile var geomW = 0
    @Volatile var geomH = 0
    /** Child display density; geomW x geomH - its buffer, larger than the window for maps (EmbedRenderPolicy). */
    var geomDpi = 0
    var launchedKey: String? = null
    var launchedAt = 0L
    /** One open as the user sees it (ADR 0135): from the first launch of [openKey] to "on screen", across relaunches. */
    var openKey: String? = null
    var openAt = 0L
    var openLaunches = 0
    var openFrom: String? = null
    var createdAt = 0L
    var attempts = 0
    var recheck = false
    var touchDown = false
    var lastPacket: TouchPacket? = null
    var scheduled = false

    /** Last taskState answer: 2 - on top, 1 - in background, 0 - no task, -1 - unknown; -2 - not asked yet. */
    @Volatile var lastState = -2
    /** The app has been seen on top at least once since launch: only then "no task" means "closed" rather than "not there yet". */
    var seenTop = false
    /** uptime when the last open of [openKey] was finished (recorded), 0 - none: a quick relaunch continues it. */
    var openDoneAt = 0L
    /** The wanted key is a pre-launch (ADR 0140): started hidden, not an open by the user. */
    @Volatile var wantPrewarm = false
    /** The current launch is a pre-launch. */
    var prewarm = false
    /** The current open found the app's task already there. */
    var openWarm = false
    /** uptime the current open started, while its first frame in the window is awaited; 0 - not waiting (ADR 0138). */
    @Volatile var frameWaitAt = 0L
    /** The package last seen on top after a hand-off (log once per change). */
    var handOffTo: String? = null
    /** The current open continues one already recorded: its confirmation is logged, not counted again. */
    var openRepeat = false
    /** Touches are not forwarded after "task closed". Cleared by a launch or state 2. */
    @Volatile var touchBlocked = false
    /** uptime of the last Back: touches do not go during the first second after it (TaskCheck.BACK_BLOCK_MS), then again in any state. */
    @Volatile var backAt = 0L
    /** After Back the state stayed unknown (-1): on the next show the app is relaunched. */
    var stale = false
    var dropped = 0
    val watchToken = Any()
    val fullscreenToken = Any()
    val fullscreenTracker = FullscreenApp.Tracker()
    private var fullscreenValue by mutableStateOf(false)
    /** The app in the window is in full-screen mode ([FullscreenApp]): the rail is hidden. Written from the worker thread. */
    var fullscreen: Boolean
        get() = fullscreenValue
        set(value) {
            if (value == fullscreenValue) return
            AppLog.i("EMBED $name: полноэкранный режим ${if (value) "включён" else "выключен"} pkg=$pkg", false)
            fullscreenValue = value
        }

    val touchQueue = ArrayDeque<TouchPacket>()

    val pkg: String? get() = wantKey?.substringBefore('/')
}

internal class TouchPacket(
    val action: Int, val index: Int, val ids: IntArray, val xs: FloatArray, val ys: FloatArray,
    val at: Long = SystemClock.uptimeMillis(),
) {
    fun cancel() = TouchPacket(3, 0, ids, xs, ys, at)
}

/**
 * Launcher child windows. All registry calls are blocking (up to 30 s on the parent's Binder), so they live on one
 * worker thread and are not called from the main one. Touches come from the main thread into a queue, MOVEs are coalesced.
 */
internal object EmbedHost {
    private const val RETRY_MS = 500L
    private const val MAX_ATTEMPTS = 40
    private const val CREATE_BUDGET_MS = 20_000L
    /** A registry call longer than this goes to the log: it shows that the worker thread is stuck on Binder. */
    private const val SLOW_MS = 300L
    private const val WATCH_MS = 2000L
    /** A touch that sat in the queue longer (the worker thread was waiting on Binder) is no longer needed. */
    private const val STALE_TOUCH_MS = 1000L

    val nav = EmbedSlot("nav")
    val app = EmbedSlot("app")
    val alice = EmbedSlot("alice")
    private val slots = listOf(nav, app, alice)

    private val thread = HandlerThread("headswap-launcher-embed").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(android.os.Looper.getMainLooper())
    private val uid = Process.myUid()

    /** Parent display density: child windows live with the same. */
    @Volatile var densityDpi = 160

    /** The navigator's "Map scale" step per package (LauncherPrefs.mapScale); set by LauncherModel. */
    @Volatile var mapScaleFor: (String) -> Int = { EmbedRenderPolicy.AUTO_STEP }

    /** The app's task on the child display disappeared (Back from the root, process killed). Called on the main thread. */
    @Volatile var onGone: ((EmbedSlot) -> Unit)? = null
    /** A pre-launch finished (ADR 0140): package, its task came up. Main thread. */
    @Volatile var onPrewarmed: ((String, Boolean) -> Unit)? = null
    /** An app handed its screen to another package (ADR 0137). Main thread. */
    @Volatile var onHandOff: ((String) -> Unit)? = null
    /** Another app's task opened in the Alice panel. Main thread. */
    @Volatile var onAssistantOpened: ((android.app.ActivityManager.RunningTaskInfo) -> Unit)? = null

    /** Child display of the navigator window; 0 - none. */
    fun aliceDisplayId(): Int = if (alice.handle <= 0) 0 else runCatching { EmbeddedSessionRegistry.childDisplayId(uid, alice.handle) }.getOrDefault(0)

    fun navDisplayId(): Int = if (nav.handle <= 0) 0 else runCatching { EmbeddedSessionRegistry.childDisplayId(uid, nav.handle) }.getOrDefault(0)

    // --- calls from the main thread ---

    /** The required content and size of the slot. Same key and size - nothing happens. [fullW]x[fullH] - full screen. */
    fun want(slot: EmbedSlot, key: String?, w: Int, h: Int, fullW: Int = w, fullH: Int = h, prewarm: Boolean = false) {
        slot.wantPrewarm = prewarm
        if (fullW > 0 && fullH > 0) { slot.fullW = fullW; slot.fullH = fullH }
        // another app into the same window: "launching" right away, without flashing the previous one
        if (key != slot.wantKey) {
            slot.status = if (key == null) EmbedStatus.IDLE else EmbedStatus.STARTING
            slot.fullscreen = false // the tracker will be reset by the worker thread: the next tick will see STARTING
        }
        slot.wantKey = key
        if (w > 0 && h > 0) { slot.wantW = w; slot.wantH = h }
        schedule(slot, 0)
    }

    /**
     * The window was shown again or an already open one was tapped: if the app has no task (Back from the root, process killed)
     * or the state after Back stayed unknown, relaunch.
     */
    fun refresh(slot: EmbedSlot) {
        worker.post { slot.recheck = true; reconcile(slot) }
    }

    /** Task packages of the slot's child display (newest first) for "Recents"; [onResult] on the main thread, null - unknown. */
    fun taskPackages(slot: EmbedSlot, onResult: (List<String>?) -> Unit) {
        worker.post {
            val result = if (slot.handle <= 0) null else try {
                timed(slot, "taskPackages") { EmbeddedSessionRegistry.taskPackages(uid, slot.handle) }
            } catch (e: Exception) {
                AppLog.i("EMBED ${slot.name}: taskPackages не удался: ${e.javaClass.simpleName}: ${e.message}", false)
                if (leaseGone(e)) lostLease(slot)
                null
            }
            main.post { onResult(result) }
        }
    }

    fun retry(slot: EmbedSlot) {
        worker.post { slot.attempts = 0; slot.createdAt = SystemClock.uptimeMillis(); reconcile(slot) }
    }

    /** Rebuild the navigator window (after a change of navigator or host settings). */
    fun reproject() {
        worker.post { reconcile(nav) }
    }



    /** The surface handed to the AA decoder or our own Car App host (worker thread only). */
    private var projSurface: Surface? = null
    /** The navigator window is drawn by our own Car App host: touches go to it, not to the registry. */
    @Volatile private var projCar = false
    @Volatile private var projW = 0
    @Volatile private var projH = 0
    /** Crop of our host's surface shown by the card on home; null - full screen. */
    @Volatile var navCrop: com.autobridge.app.carapp.Box? = null

    @Volatile var appContext: Context? = null

    /** The nav slot navigator on the Car App Library, the catalog's last answer (worker thread only). */
    private var carPkg: String? = null
    private var carTarget: CarAppTarget? = null

    init {
        // the navigator refused the host: the next pass will open it as a regular window
        CarAppHost.onRefused = { pkg -> worker.post { if (carPkg == pkg) carPkg = null; reconcile(nav) } }
    }

    private fun unproject() {
        if (projSurface == null) return
        if (projCar) CarAppHost.setSurface(null, 0, 0)
        projSurface = null
        projCar = false
    }

    /** Navigator [pkg] on the Car App Library that has not refused the host yet; null - show as a window. Worker thread only. */
    private fun carTargetFor(pkg: String?): CarAppTarget? {
        val ctx = appContext
        if (pkg == null || ctx == null || !CarAppHost.enabled) return null
        if (!CarAppHost.allowFor(pkg)) {
            if (carPkg == pkg) { carPkg = null; AppLog.i("EMBED nav: $pkg - подсказки на приборке выключены, окном", false) }
            return null
        }
        if (pkg != carPkg) {
            carPkg = pkg
            carTarget = CarAppCatalog.usable(ctx, pkg)
            AppLog.i("EMBED nav: $pkg ${if (carTarget != null) "на Car App Library - свой хост" else "- окном"}", false)
        }
        return carTarget
    }

    fun textureAvailable(slot: EmbedSlot, texture: SurfaceTexture) {
        worker.post {
            val old = synchronized(slot.lock) {
                val previous = slot.texture
                if (previous !== texture) {
                    slot.texture = texture
                    slot.textureDisplay = DexState.displayId
                }
                previous.takeIf { it !== texture }
            }
            if (old != null) {
                if (slot === nav) unproject()
                // the window lived on the previous surface: park its display (ADR 0144), reconcile creates a window on this
                // surface and gets the display and the app's task back; not eligible - released for real as before
                if (slot.handle > 0) releaseLease(slot, park = slot !== alice) else dropSurface(slot)
                runCatching { old.release() }
            }
            reconcile(slot)
        }
    }

    /** A texture left over from the previous desktop is discarded: its producer is already dead. */
    /** The TextureView offered a fresh texture and was given the slot's own back: the window and its app live on. */
    fun textureKept(slot: EmbedSlot) {
        AppLog.i("EMBED ${slot.name}: новая текстура от TextureView — возвращаю прежнюю, окно сохранено", false)
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "texture-kept", "slot" to slot.name, "pkg" to slot.pkg)
    }

    fun adoptable(slot: EmbedSlot): SurfaceTexture? = synchronized(slot.lock) {
        val t = slot.texture
        if (t != null && !t.isReleased && slot.textureDisplay == DexState.displayId) t else null
    }

    fun touch(slot: EmbedSlot, ev: MotionEvent, viewW: Int, viewH: Int) {
        val action = ev.actionMasked
        if (action !in intArrayOf(0, 1, 2, 3, 5, 6)) return
        val count = ev.pointerCount
        if (count > 2 || viewW <= 0 || viewH <= 0) return
        if (slot === nav && projCar) {
            val w = projW
            val h = projH
            if (w > 0 && h > 0 && slot.interactive) {
                // all fingers: navigator map pinch (h1216)
                val crop = navCrop
                val xs = FloatArray(count)
                val ys = FloatArray(count)
                for (i in 0 until count) {
                    val (x, y) = com.autobridge.app.carapp.CarAreas.touch(ev.getX(i), ev.getY(i), viewW, viewH, w, h, crop)
                    xs[i] = x; ys[i] = y
                }
                CarAppHost.touch(action, if (action == 5 || action == 6) ev.actionIndex else 0, xs, ys)
            }
            return
        }
        val gw = slot.geomW
        val gh = slot.geomH
        if (gw <= 0 || gh <= 0) return
        val sx = gw.toFloat() / viewW
        val sy = gh.toFloat() / viewH
        val ids = IntArray(count) { ev.getPointerId(it) }
        val xs = FloatArray(count) { (ev.getX(it) * sx).coerceIn(0f, gw - 1f) }
        val ys = FloatArray(count) { (ev.getY(it) * sy).coerceIn(0f, gh - 1f) }
        val packet = TouchPacket(action, if (action == 5 || action == 6) ev.actionIndex else 0, ids, xs, ys)
        synchronized(slot.touchQueue) {
            val last = slot.touchQueue.lastOrNull()
            if (action == 2 && last != null && last.action == 2 && last.ids.size == count) slot.touchQueue.removeLast()
            slot.touchQueue.addLast(packet)
        }
        worker.post { drainTouch(slot) }
    }

    /** HU knob into the window: a navigation key press on the child display. false - no window, the key did not go out. */
    fun key(slot: EmbedSlot, keycode: Int): Boolean {
        if (slot.status != EmbedStatus.READY) return false
        worker.post {
            if (slot.handle <= 0) return@post
            try {
                timed(slot, "key") { EmbeddedSessionRegistry.key(uid, slot.handle, keycode) }
            } catch (e: Exception) {
                AppLog.i("EMBED ${slot.name}: клавиша $keycode отклонена: ${e.javaClass.simpleName}: ${e.message}", false)
                if (leaseGone(e)) lostLease(slot)
            }
        }
        return true
    }

    /**
     * Back into the window; if the app left the root (its task is no longer on top), onClosed is called on the main thread.
     * The task is checked several times: a closing activity still holds top, and a -1 answer (task list
     * unavailable) used to leave the layer over an empty display forever.
     */
    fun back(slot: EmbedSlot, onClosed: () -> Unit) {
        if (slot === nav && projCar) {
            // our own host: on the map with a route "Back" goes home, on other screens the navigator goes back by itself
            if (CarAppHost.template?.template is androidx.car.app.navigation.model.NavigationTemplate) onClosed() else CarAppHost.back()
            return
        }
        worker.post {
            AppLog.i("EMBED ${slot.name}: Back handle=${slot.handle} pkg=${slot.pkg} статус=${slot.status} " +
                "state=${slot.lastState} касаний отброшено=${slot.dropped}", false)
            if (slot.handle <= 0) {
                AppLog.i("EMBED ${slot.name}: окна нет, Back = на главный", false)
                main.post(onClosed)
                return@post
            }
            slot.backAt = SystemClock.uptimeMillis()
            try {
                cancelTouch(slot)
                timed(slot, "back") { EmbeddedSessionRegistry.back(uid, slot.handle) }
            } catch (e: Exception) {
                AppLog.i("EMBED ${slot.name}: Back отклонён: ${e.javaClass.simpleName}: ${e.message}", false)
                if (leaseGone(e)) {
                    lostLease(slot)
                    AppLog.i("EMBED ${slot.name}: окно закрыто реестром, Back = на главный", false)
                    main.post(onClosed)
                    return@post
                }
            }
            worker.postDelayed({ checkAfterBack(slot, 0, onClosed) }, TaskCheck.BACK_CHECKS[0])
        }
    }

    private fun checkAfterBack(slot: EmbedSlot, attempt: Int, onClosed: () -> Unit) {
        val state = queryState(slot, "back#$attempt", strict = true)
        val last = attempt >= TaskCheck.BACK_CHECKS.size - 1
        when (TaskCheck.afterBack(state, last)) {
            TaskCheck.AfterBack.CLOSED -> {
                AppLog.i("EMBED ${slot.name}: после Back задачи на экране нет (state=$state), возврат на главный", false)
                slot.launchedKey = null
                slot.seenTop = false
                slot.backAt = 0L
                main.post(onClosed)
            }
            TaskCheck.AfterBack.STAYED_MORE -> {
                slot.backAt = 0L // the app took Back internally, touches go again
                worker.postDelayed({ checkAfterBack(slot, attempt + 1, onClosed) }, TaskCheck.BACK_CHECKS[attempt + 1])
            }
            TaskCheck.AfterBack.STAYED -> {
                slot.backAt = 0L
                AppLog.i("EMBED ${slot.name}: после Back приложение осталось сверху", false)
            }
            TaskCheck.AfterBack.UNKNOWN_MORE ->
                worker.postDelayed({ checkAfterBack(slot, attempt + 1, onClosed) }, TaskCheck.BACK_CHECKS[attempt + 1])
            TaskCheck.AfterBack.UNKNOWN -> {
                // could not find out within 1.5 s: assume the app left the root; the next show will relaunch it
                AppLog.i("EMBED ${slot.name}: после Back состояние неизвестно (state=$state), считаю закрытым, возврат на главный", false)
                slot.stale = true
                slot.launchedKey = null
                slot.seenTop = false
                slot.backAt = 0L
                main.post(onClosed)
            }
        }
    }

    /** Ask the registry about the slot's task. A window the registry has already closed counts as "no task" (0). Worker thread only. */
    private fun queryState(slot: EmbedSlot, source: String, strict: Boolean = false): Int {
        val pkg = slot.pkg
        val raw = if (pkg == null || slot.handle <= 0) 0 else try {
            timed(slot, "taskState") { EmbeddedSessionRegistry.taskState(uid, slot.handle, pkg) }
        } catch (e: Exception) {
            AppLog.i("EMBED ${slot.name}: taskState ($source) не удался: ${e.javaClass.simpleName}: ${e.message}", false)
            if (leaseGone(e)) { lostLease(slot); 0 } else -1
        }
        // "not visible" (3) is distinguished only by Back and a repeat show; the launch and the watcher treat such an app as on top
        var state = if (raw == TaskCheck.MOVED_TO_BACK && !strict) TaskCheck.TOP else raw
        if (raw == TaskCheck.HANDED_OFF) state = handOff(slot, pkg)
        if (raw == TaskCheck.TOP || raw == TaskCheck.MOVED_TO_BACK) slot.seenTop = true
        if (state != slot.lastState || raw != state || source.startsWith("back")) {
            AppLog.i("EMBED ${slot.name}: taskState=$raw ($source) pkg=$pkg статус=${slot.status}", false)
        }
        slot.lastState = state
        return state
    }

    /**
     * The app's task left the display and another package's visible task is on top: the app handed the screen over
     * (Gemini -> the Google app's assistant, ADR 0137). Counts as on top unless it is the slot's previous app; otherwise "no task".
     */
    private fun handOff(slot: EmbedSlot, pkg: String?): Int {
        val top = if (pkg == null) null else try {
            timed(slot, "taskPackages") { EmbeddedSessionRegistry.taskPackages(uid, slot.handle) }?.firstOrNull()
        } catch (e: Exception) { null }
        val previous = slot.openFrom
        val ok = pkg != null && TaskCheck.handedOff(top, pkg, previous)
        if (top != slot.handOffTo) {
            slot.handOffTo = top
            AppLog.i("EMBED ${slot.name}: задачи $pkg нет, сверху $top — ${if (ok) "передача экрана, приложение на экране" else "не передача (прежнее приложение)"}", false)
            if (ok) com.autobridge.app.metrics.Metrics.summary?.handedOff()
            if (ok && pkg != null) main.post { onHandOff?.invoke(pkg) }
            if (ok) com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "handoff", "pkg" to pkg, "slot" to slot.name, "to" to top)
        }
        return if (ok) TaskCheck.TOP else TaskCheck.NONE
    }

    /**
     * A frame of the car window arrived (TextureView, main thread): the first one after an open is "open -> first frame",
     * the time the user waits to see the app (ADR 0138). One volatile read per frame otherwise.
     */
    fun frameArrived(slot: EmbedSlot) {
        val at = slot.frameWaitAt
        if (at == 0L) return
        slot.frameWaitAt = 0L
        val ms = SystemClock.uptimeMillis() - at
        com.autobridge.app.metrics.Metrics.summary?.firstFrame(ms)
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "first-frame", "pkg" to slot.openKey?.substringBefore('/'),
            "slot" to slot.name, "ms" to ms, "warm" to slot.openWarm)
    }

    /** A registry call; if it took longer than [SLOW_MS], a log line. */
    private inline fun <T> timed(slot: EmbedSlot, what: String, block: () -> T): T {
        val t0 = SystemClock.uptimeMillis()
        try {
            return block()
        } finally {
            val dt = SystemClock.uptimeMillis() - t0
            if (dt >= SLOW_MS) AppLog.i("EMBED ${slot.name}: $what занял $dt мс", false)
        }
    }

    /** The app disappeared from the child display: the layer must be removed from the screen, touches must not be sent into the void. */
    private fun gone(slot: EmbedSlot, why: String) {
        AppLog.i("EMBED ${slot.name}: задача приложения исчезла ($why), pkg=${slot.pkg}", false)
        slot.pkg?.let { com.autobridge.app.metrics.Metrics.summary?.appGone(it) }
        slot.openAt = 0L // the next show is a new open
        slot.openDoneAt = 0L
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "gone", "pkg" to slot.pkg, "slot" to slot.name, "why" to why)
        slot.launchedKey = null
        slot.seenTop = false
        slot.touchBlocked = true
        resetFullscreen(slot)
        main.post { onGone?.invoke(slot) }
    }

    /** While the layer is on screen and accepts touches, check every 2 s that the task is in place (process killed, Back from the root). */
    private fun watchTick(slot: EmbedSlot) {
        if (slot.wantKey == null || slot.handle <= 0 || slot.status != EmbedStatus.READY) return
        if (slot.interactive && !slot.touchBlocked && slot.backAt == 0L) { // checks after Back run on their own
            val state = queryState(slot, "watch")
            // the registry lost the window (the car session ended), not the app its task: reconcile handles the window
            if (slot.handle <= 0) return
            if (TaskCheck.vanished(state, slot.seenTop)) { gone(slot, "watch"); return }
        }
        worker.postAtTime({ watchTick(slot) }, slot.watchToken, SystemClock.uptimeMillis() + WATCH_MS)
    }

    private fun startWatch(slot: EmbedSlot) {
        worker.removeCallbacksAndMessages(slot.watchToken)
        worker.postAtTime({ watchTick(slot) }, slot.watchToken, SystemClock.uptimeMillis() + WATCH_MS)
        if (slot === app && FullscreenApp.watched(slot.pkg)) {
            worker.removeCallbacksAndMessages(slot.fullscreenToken)
            worker.postAtTime({ fullscreenTick(slot) }, slot.fullscreenToken, SystemClock.uptimeMillis() + FullscreenApp.POLL_MS)
        }
    }

    /** While YouTube is in the app window, every 0.5 s: did it switch to full-screen mode. Any doubt - the rail is visible. */
    private fun fullscreenTick(slot: EmbedSlot) {
        val pkg = slot.pkg
        if (pkg == null || !FullscreenApp.watched(pkg) || slot.handle <= 0 || slot.status != EmbedStatus.READY) {
            resetFullscreen(slot)
            return
        }
        if (slot.interactive && !slot.touchBlocked && slot.backAt == 0L) {
            val state = try {
                timed(slot, "fullscreen") { EmbeddedSessionRegistry.fullscreen(uid, slot.handle, pkg) }
            } catch (e: Exception) {
                AppLog.i("EMBED ${slot.name}: fullscreen не удался: ${e.javaClass.simpleName}: ${e.message}", false)
                if (leaseGone(e)) { lostLease(slot); return }
                -1
            }
            slot.fullscreen = slot.fullscreenTracker.update(state, SystemClock.uptimeMillis())
        } else resetFullscreen(slot)
        worker.postAtTime({ fullscreenTick(slot) }, slot.fullscreenToken, SystemClock.uptimeMillis() + FullscreenApp.POLL_MS)
    }

    private fun resetFullscreen(slot: EmbedSlot) {
        slot.fullscreenTracker.reset()
        slot.fullscreen = false
    }

    // --- worker thread ---

    private fun schedule(slot: EmbedSlot, delayMs: Long) {
        worker.removeCallbacksAndMessages(slot)
        worker.postAtTime({ reconcile(slot) }, slot, SystemClock.uptimeMillis() + delayMs)
    }

    private fun reconcile(slot: EmbedSlot) {
        try {
            reconcileInternal(slot)
        } catch (e: Exception) {
            AppLog.i("EMBED ${slot.name}: reconcile не удался: ${e.javaClass.simpleName}: ${e.message}", false)
            if (slot.handle > 0 && leaseGone(e)) lostLease(slot)
            retryLater(slot)
        }
    }

    /** The registry says the window is gone (closed, the desktop session ended). */
    private fun leaseGone(e: Exception): Boolean {
        val m = e.message.orEmpty()
        return e is android.os.DeadObjectException || m.contains("закрыто") || m.contains("завершился")
    }

    /** The registry answers "not ready" in the first seconds of a session: retry up to 40 times and 20 s, like the reference client. */
    private fun retryLater(slot: EmbedSlot) {
        if (slot.wantKey == null) return
        val now = SystemClock.uptimeMillis()
        if (slot.createdAt == 0L) slot.createdAt = now
        if (slot.attempts++ >= MAX_ATTEMPTS || now - slot.createdAt > CREATE_BUDGET_MS) {
            AppLog.i("EMBED ${slot.name}: попытки исчерпаны (${slot.attempts}), окно не открылось", false)
            slot.status = EmbedStatus.FAILED
            return
        }
        schedule(slot, RETRY_MS)
    }

    private fun reconcileInternal(slot: EmbedSlot) {
        val key = slot.wantKey
        if (key == null) { if (slot === nav) unproject(); releaseLease(slot); slot.status = EmbedStatus.IDLE; return }
        val display = DexState.displayId
        if (display <= 0) { slot.status = EmbedStatus.CONNECTING; schedule(slot, 1000); return }
        if (slot.handle > 0 && slot.leaseDisplay != display) lostLease(slot) // new desktop session
        val texture = synchronized(slot.lock) { slot.texture }
        if (texture == null || texture.isReleased) { slot.status = EmbedStatus.CONNECTING; return }
        if (slot === nav) {
            val car = carTargetFor(slot.pkg)
            if (car != null) {
                // Our own Car App host: the navigator map straight into this surface; the phone part of the navigator is not launched -
                // otherwise it holds its engine and the car part hangs on the splash. The surface is always full screen,
                // the card shows a crop of it (CarAppHost.setCrop): resizing the same Surface hangs 2GIS.
                val w = slot.fullW
                val h = slot.fullH
                if (w < 128 || h < 128) return
                if (projSurface != null && !projCar) unproject()
                if (slot.handle > 0) { releaseLease(slot); AppLog.i("EMBED nav: окно отдано своему хосту Car App", false) }
                CarAppHost.start(appContext ?: return, car)
                val surface = slot.surface ?: Surface(texture).also { slot.surface = it }
                texture.setDefaultBufferSize(w, h)
                if (projSurface !== surface || projW != w || projH != h) {
                    projSurface = surface; projCar = true; projW = w; projH = h
                    CarAppHost.setSurface(surface, w, h)
                }
                slot.carHost = true
                slot.status = EmbedStatus.READY
                return
            }
            slot.carHost = false
            if (projCar) { unproject(); dropSurface(slot) }
            if (CarAppHost.pkg != null) CarAppHost.stop() // the navigator was switched to a windowed one or the host was refused
            if (projSurface != null) { unproject(); dropSurface(slot) } // back to the registry window on a fresh surface
        }
        if (slot.wantW < 128 || slot.wantH < 128) return
        // the Yandex Maps buffer is larger than the window, TextureView shrinks it; touches are recomputed by geomW/geomH
        // other windows get a density lower than the desktop: short side from 600 dp, otherwise a portrait app runs as a column
        // navigators - desktop density × "Map scale" (ADR 0055)
        val g = EmbedRenderPolicy.geometry(slot.pkg, slot.wantW, slot.wantH, densityDpi, wide = slot !== alice,
            step = slot.pkg?.let { mapScaleFor(it) } ?: EmbedRenderPolicy.AUTO_STEP)
        val w = g.width
        val h = g.height
        val dpi = g.density
        val scaled = if (w != slot.wantW) " (окно ${slot.wantW}x${slot.wantH}, крупнее для карты)"
            else if (dpi != densityDpi) " (стол $densityDpi, окну ниже: ${minOf(w, h) * 160 / dpi} dp)" else ""
        if (slot.handle <= 0) {
            slot.status = EmbedStatus.CONNECTING
            val surface = slot.surface ?: Surface(texture).also { slot.surface = it }
            texture.setDefaultBufferSize(w, h)
            val token = Binder()
            slot.handle = timed(slot, "create") { EmbeddedSessionRegistry.create(uid, surface, token, display, w, h, dpi, slot.name) }
            AppLog.i("EMBED ${slot.name}: окно создано handle=${slot.handle} display=$display ${w}x$h dpi=$dpi$scaled", false)
            noteParking(slot)
            slot.token = token
            slot.leaseDisplay = display
            slot.geomW = w
            slot.geomH = h
            slot.geomDpi = dpi
            slot.launchedKey = null
        } else if (slot.geomW != w || slot.geomH != h || slot.geomDpi != dpi) {
            cancelTouch(slot)
            AppLog.i("EMBED ${slot.name}: размер ${slot.geomW}x${slot.geomH} dpi=${slot.geomDpi} -> ${w}x$h dpi=$dpi$scaled", false)
            slot.fullscreenTracker.resized(SystemClock.uptimeMillis())
            val r0 = SystemClock.uptimeMillis()
            timed(slot, "resize") { EmbeddedSessionRegistry.resize(uid, slot.handle, w, h, dpi) }
            val rMs = SystemClock.uptimeMillis() - r0
            com.autobridge.app.metrics.Metrics.summary?.resized(rMs)
            com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "resize", "slot" to slot.name, "pkg" to slot.pkg,
                "size" to "${w}x$h", "ms" to rMs)
            texture.setDefaultBufferSize(w, h)
            slot.geomW = w
            slot.geomH = h
            slot.geomDpi = dpi
        }
        var launch = slot.launchedKey != key
        if (!launch && slot.recheck) {
            // -1 (task list unavailable) triggers a relaunch only after Back with an unknown outcome
            val state = queryState(slot, "refresh", strict = true)
            launch = TaskCheck.needsRelaunch(state, slot.stale)
            if (state == 2) slot.touchBlocked = false
            // the tap that opened the app also asks for a refresh: right after our own launch the task is still coming up
            // (1 = behind the old one, 3 = not visible yet); launching again restarts it for nothing (ADR 0139)
            if (launch && TaskCheck.settling(slot.backAt == 0L, slot.launchedAt, SystemClock.uptimeMillis(), state)) {
                AppLog.i("EMBED ${slot.name}: taskState=$state (refresh) через ${SystemClock.uptimeMillis() - slot.launchedAt} мс после запуска — не перезапускаю", false)
                com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "relaunch-skipped", "pkg" to slot.pkg, "slot" to slot.name,
                    "state" to state, "sinceLaunchMs" to SystemClock.uptimeMillis() - slot.launchedAt)
                launch = false
            }
        }
        slot.recheck = false
        if (launch) {
            slot.status = EmbedStatus.STARTING
            val pkg = key.substringBefore('/')
            val cls = key.substringAfter('/')
            AppLog.i("EMBED ${slot.name}: запуск $key handle=${slot.handle} (state=${slot.lastState} stale=${slot.stale})", false)
            // the app's task was already there (background / not visible / on top): a warm open keeps its state (ADR 0138)
            val warm = slot.lastState in TaskCheck.BACKGROUND..TaskCheck.MOVED_TO_BACK
            // The same window mode decision the host will make (DelegatedDesktopRuntime): its log does not go into the file
            appContext?.packageManager?.let { pm ->
                val orientation = runCatching {
                    pm.getActivityInfo(android.content.ComponentName(pkg, if (cls.startsWith('.')) pkg + cls else cls), 0).screenOrientation
                }.getOrDefault(-1)
                val all = com.autobridge.app.dex.EmbeddedDisplayPolicy.packageOrientations(pm, pkg)
                AppLog.i("EMBED ${slot.name}: окно ${com.autobridge.app.dex.EmbeddedDisplayPolicy.describeLaunch(pkg, orientation, all)}", false)
            }
            if (slot === alice) AppLog.i("ASSIST помощник -> дочерний дисплей, окно ${slot.geomW}x${slot.geomH}", false)
            // tasks before the assistant's launch: only its new ones may be moved off the phone (ADR 0127)
            val before = if (slot === alice) appContext?.let { com.autobridge.app.dex.PhoneAssistant.snapshot(it) } else null
            // vivo A16: the app splash goes to the desktop display over the launcher (h1635): return it to the window for 8 s,
            // the catcher starts before the launch - launch is blocking, the task manages to leave earlier
            if (slot === app) {
                val handle = slot.handle
                slot.lastState = -2 // catcher diagnostics wait for "app on top" from exactly this launch
                appContext?.let { com.autobridge.app.dex.PhoneAssistant.pullBackApp(it, display, pkg,
                    { EmbeddedSessionRegistry.childDisplayId(uid, handle) }, { slot.lastState }) }
            }
            // the same app's copy in a work profile / Private Space: the car window keeps it when the app is opened on the phone
            // (ADR 0129); if it does not start, the main copy as before
            val copy = if (slot !== alice) appContext?.let { com.autobridge.app.dex.SpaceProbe.copyOf(it, pkg) } else null
            val spaceErr = copy?.let { c -> timed(slot, "launch") { EmbeddedSessionRegistry.launchInProfile(uid, slot.handle, pkg, c.id) } }
            if (copy != null && spaceErr == null) {
                com.autobridge.app.metrics.Metrics.summary?.spaceCopy()
                com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "space-copy", "pkg" to pkg, "slot" to slot.name, "type" to copy.type)
            }
            if (copy != null) AppLog.i(if (spaceErr == null) "SPACE ${slot.name}: $pkg — копия из профиля ${copy.id} (${copy.type}), ADR 0129"
                else "SPACE ${slot.name}: копия $pkg из профиля ${copy.id} не запустилась ($spaceErr), основная копия", false)
            if (copy == null || spaceErr != null) timed(slot, "launch") { EmbeddedSessionRegistry.launch(uid, slot.handle, pkg, cls) }
            // the default Yandex assistant relaunches itself via MainActivity on the phone screen: catch and move it
            // another app in the panel (Alice opened Navigator with a route) - to the launcher
            if (slot === alice) appContext?.let { com.autobridge.app.dex.PhoneAssistant.watch(it,
                EmbeddedSessionRegistry.childDisplayId(uid, slot.handle), pkg, display, before) { t -> main.post { onAssistantOpened?.invoke(t) } } }
            val now = SystemClock.uptimeMillis()
            slot.prewarm = slot.wantPrewarm
            if (slot.prewarm) {
                AppLog.i("EMBED ${slot.name}: предзапуск $pkg (скрыто), ADR 0140", false)
            } else if (slot.openAt == 0L && TaskCheck.continuesOpen(slot.openKey == key, slot.openDoneAt, now)) {
                slot.openRepeat = true // a refresh relaunch right after the open (taskState=3): the same open, not a new one
            } else if (slot.openKey != key || slot.openAt == 0L) { // a new app, or the same one again after its open finished
                slot.openFrom = slot.openKey?.substringBefore('/')
                slot.openKey = key
                slot.openAt = now
                slot.openLaunches = 0
                slot.openRepeat = false
                slot.openWarm = warm
                slot.frameWaitAt = now
            }
            slot.handOffTo = null
            slot.openLaunches++
            slot.launchedKey = key
            slot.launchedAt = SystemClock.uptimeMillis()
            slot.stale = false
            slot.seenTop = false
            slot.touchBlocked = false
            slot.backAt = 0L
        }
        slot.attempts = 0
        slot.createdAt = 0L
        if (slot.status == EmbedStatus.STARTING) pollStarted(slot)
        else {
            if (slot.status != EmbedStatus.READY) slot.status = EmbedStatus.READY
            startWatch(slot)
        }
    }

    /** Cold start: wait until the app becomes top on the child display, but no longer than 8 s. */
    private fun pollStarted(slot: EmbedSlot) {
        val key = slot.launchedKey ?: return
        val elapsed = SystemClock.uptimeMillis() - slot.launchedAt
        val state = queryState(slot, "start")
        // safety net for the skipped refresh relaunch (ADR 0139): still behind another task after the settle time - launch once more
        if (state == TaskCheck.BACKGROUND && elapsed >= TaskCheck.SETTLE_MS && slot.openLaunches < 2) {
            AppLog.i("EMBED ${slot.name}: через $elapsed мс приложение всё ещё в фоне — повторный запуск", false)
            slot.launchedKey = null
            reconcile(slot)
            return
        }
        if (state == 2 || elapsed >= PressLogic.COLD_START_MS || (state < 0 && elapsed >= 1500)) {
            if (state != 2) AppLog.i("EMBED ${slot.name}: готовым считаю без подтверждения (state=$state, ${elapsed} мс после запуска)", false)
            // app open time for tools/carmetrics.py (format is a contract, ADR 0016)
            else AppLog.i("EMBED ${slot.name}: приложение на экране через $elapsed мс ($key)", false)
            val pkg = key.substringBefore('/')
            if (slot.prewarm) {
                slot.prewarm = false
                com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "prewarm", "pkg" to pkg, "slot" to slot.name,
                    "ms" to elapsed, "confirmed" to (state == 2), "state" to state)
                slot.status = EmbedStatus.READY
                startWatch(slot)
                main.post { onPrewarmed?.invoke(pkg, state == 2) }
                return
            }
            val total = SystemClock.uptimeMillis() - (if (slot.openKey == key && slot.openAt > 0) slot.openAt else slot.launchedAt)
            slot.openAt = 0L // this open is finished
            val repeat = slot.openRepeat
            slot.openRepeat = false
            if (repeat) {
                com.autobridge.app.metrics.Metrics.summary?.reopened()
                // the refresh relaunch of an open already counted: logged as "reopen", not a second open
                com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "reopen", "pkg" to pkg, "slot" to slot.name,
                    "lastLaunchMs" to elapsed, "launches" to slot.openLaunches, "confirmed" to (state == 2), "state" to state)
            } else {
                slot.openDoneAt = SystemClock.uptimeMillis()
                if (state == 2) com.autobridge.app.metrics.Metrics.summary?.appOpen(pkg, total, slot.openLaunches)
                com.autobridge.app.metrics.Metrics.summary?.openKind(slot.openWarm)
                com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "open", "pkg" to pkg, "slot" to slot.name, "ms" to total, "lastLaunchMs" to elapsed,
                    "launches" to slot.openLaunches, "from" to slot.openFrom, "confirmed" to (state == 2), "state" to state, "warm" to slot.openWarm)
            }
            slot.status = EmbedStatus.READY
            startWatch(slot)
            return
        }
        worker.postAtTime({ if (slot.status == EmbedStatus.STARTING) reconcile(slot) }, slot, SystemClock.uptimeMillis() + 400)
    }

    private fun drainTouch(slot: EmbedSlot) {
        while (true) {
            val p = synchronized(slot.touchQueue) { slot.touchQueue.removeFirstOrNull() } ?: return
            if (slot.handle <= 0 || !slot.interactive) continue
            // touches do not go to a display without a live task: after Back until confirmed, after "task closed", until ready
            val reason = when {
                slot.touchBlocked -> "заблокированы (задача закрыта)"
                TaskCheck.blockedAfterBack(SystemClock.uptimeMillis(), slot.backAt) -> "заблокированы (сразу после Back)"
                slot.status != EmbedStatus.READY -> "окно ещё не готово (${slot.status})"
                p.action == 0 && SystemClock.uptimeMillis() - p.at > STALE_TOUCH_MS -> "устарели в очереди"
                else -> null
            }
            if (reason != null) {
                if (p.action == 0) {
                    noteDropped(slot, reason)
                    // the same cases as short keys for the session summary (ADR 0138)
                    com.autobridge.app.metrics.Metrics.summary?.touchDropped(when {
                        slot.touchBlocked -> "closed"
                        slot.backAt != 0L && slot.status == EmbedStatus.READY -> "after-back"
                        slot.status != EmbedStatus.READY -> "not-ready"
                        else -> "stale"
                    })
                }
                continue
            }
            if (p.action == 0) slot.touchDown = true
            if (!slot.touchDown) continue
            slot.lastPacket = p
            try {
                timed(slot, "touch") { EmbeddedSessionRegistry.touchPoints(uid, slot.handle, p.action, p.index, p.ids, p.xs, p.ys) }
            } catch (e: Exception) {
                AppLog.i("EMBED ${slot.name}: касание отклонено: ${e.javaClass.simpleName}: ${e.message}", false)
                if (leaseGone(e)) { lostLease(slot); gone(slot, "касание") }
            }
            if (p.action == 1 || p.action == 3) { slot.touchDown = false; slot.lastPacket = null }
        }
    }

    /** Dropped touches: a line for the first one and then every 20th, so the log does not get clogged. */
    private fun noteDropped(slot: EmbedSlot, reason: String) {
        slot.dropped++
        if (slot.dropped == 1 || slot.dropped % 20 == 0) {
            AppLog.i("EMBED ${slot.name}: касание отброшено, $reason (всего отброшено ${slot.dropped})", false)
        }
    }

    private fun cancelTouch(slot: EmbedSlot) {
        synchronized(slot.touchQueue) { slot.touchQueue.clear() }
        val last = slot.lastPacket
        if (!slot.touchDown || last == null) return
        slot.touchDown = false
        slot.lastPacket = null
        val c = last.cancel()
        runCatching { EmbeddedSessionRegistry.touchPoints(uid, slot.handle, c.action, c.index, c.ids, c.xs, c.ys) }
    }

    /** The registry has already lost the window (the desktop session ended): forget it without calling release. */
    private fun lostLease(slot: EmbedSlot) {
        AppLog.i("EMBED ${slot.name}: окно потеряно (handle=${slot.handle})", false)
        slot.handle = -1
        slot.token = null
        slot.launchedKey = null
        slot.touchDown = false
        slot.lastPacket = null
        slot.geomW = 0
        slot.geomH = 0
        slot.geomDpi = 0
        resetFullscreen(slot)
    }

    /**
     * ADR 0144: did the window get back the display parked at the last disconnect? "adopted" - the app keeps its screen;
     * "none" with the same helper pid - nothing was parked; a new pid - Android ended the helper and the parked display with it.
     */
    private fun noteParking(slot: EmbedSlot) {
        if (slot === alice) return
        val info = EmbeddedSessionRegistry.parkInfo(uid, slot.handle) ?: return
        AppLog.i("EMBED ${slot.name}: парковка: $info", false)
        val kind = info.substringBefore(' ')
        val pid = Regex("pid=(\\d+)").find(info)?.groupValues?.get(1)
        val samePid = pid != null && pid == lastHelperPid
        if (pid != null) lastHelperPid = pid
        if (kind == "adopted") com.autobridge.app.metrics.Metrics.summary?.parkAdopted()
        else if (kind != "fresh") com.autobridge.app.metrics.Metrics.summary?.parkMissed()
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.APP, "park", "slot" to slot.name, "result" to kind,
            "pkg" to Regex("pkg=(\\S+)").find(info)?.groupValues?.get(1), "ageS" to Regex("age=(\\d+)s").find(info)?.groupValues?.get(1),
            "helper" to if (pid == null) "-" else if (samePid) "same" else "new")
    }

    /** The helper process pid seen at the last window creation: a new one means the helper was restarted. Worker thread. */
    private var lastHelperPid: String? = null

    private fun releaseLease(slot: EmbedSlot, park: Boolean = false) {
        val handle = slot.handle
        if (handle > 0) {
            cancelTouch(slot)
            AppLog.i("EMBED ${slot.name}: release handle=$handle${if (park) " (парковка)" else ""}", false)
            runCatching { timed(slot, "release") {
                if (park) EmbeddedSessionRegistry.park(uid, handle) else EmbeddedSessionRegistry.release(uid, handle)
            } }
                .onFailure { AppLog.i("EMBED ${slot.name}: release не удался: ${it.javaClass.simpleName}", false) }
        }
        lostLease(slot)
        // The surface is released only after a confirmed release: the producer may still be alive.
        dropSurface(slot)
    }

    private fun dropSurface(slot: EmbedSlot) {
        slot.surface?.let { runCatching { it.release() } }
        slot.surface = null
    }
}
