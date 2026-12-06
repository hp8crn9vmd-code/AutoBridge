// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.dex

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.autobridge.app.AppLog

/** TestApi calls stay in the already instrumented main process, not in ordinary helper ART. */
internal class DelegatedInputGateway(context: Context) : IDelegatedInputGateway.Stub() {
    private val context = context.applicationContext
    private val registry = DelegatedInputRegistry()
    @Volatile private var liveDisplayIds: Set<Int> = emptySet()
    private val displays = checkNotNull(context.getSystemService(DisplayManager::class.java))
    private val inputManager = checkNotNull(context.getSystemService(InputManager::class.java))
    private val inject by lazy { InputManager::class.java.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType) }
    private val displayEvents = DisplayEventAccess()
    private val wakeLocks = DisplayWakeLocks(context)
    private val imeRoutes = DelegatedImeRoutes()
    private val setActionButton by lazy { MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType) }

    fun preflight() {
        try { inject; displayEvents.preflight(); setActionButton }
        catch (error: ReflectiveOperationException) {
            throw IllegalStateException("Android не разрешил управление отдельным экраном в процессе активации: ${error.message}", error)
        }
    }

    @Synchronized fun beginGeneration(generation: Long, token: IBinder) {
        registry.begin(generation, token)
        imeRoutes.clear()
        liveDisplayIds = emptySet()
        activeGateway.set(this)
    }
    @Synchronized fun deactivate() {
        VdmHostLink.releaseAll()
        UinputTouch.dropAll()
        wakeLocks.releaseAll()
        imeRoutes.clear()
        liveDisplayIds = emptySet()
        activeGateway.compareAndSet(this, null)
        registry.deactivate()
    }

    @Synchronized override fun registerParent(displayId: Int, token: IBinder, width: Int, height: Int) {
        requireActive(); requireTrustedDisplay(displayId)
        registry.registerParent(displayId, token, width, height)
        liveDisplayIds = registry.registeredDisplayIds()
        holdAwake(displayId)
        UinputTouch.want(context, displayId, width, height) // h1007
        localIme(registry.requireDisplay(displayId, token))
    }

    @Synchronized override fun registerChild(parentId: Int, displayId: Int, token: IBinder, width: Int, height: Int) {
        requireActive(); requireTrustedDisplay(parentId); requireTrustedDisplay(displayId)
        registry.registerChild(parentId, displayId, token, width, height)
        liveDisplayIds = registry.registeredDisplayIds()
        holdAwake(displayId)
        // h1081: a full-screen app lives on a child display, the desktop forwards touches there.
        // Without its own touchscreen forwarding went through inject, and Android 13–15 dropped it while the screen was off.
        UinputTouch.want(context, displayId, width, height)
        localIme(registry.requireDisplay(displayId, token))
    }

    /** Keyboard on this same HU screen, not on the phone. Right after registration, before apps are launched. */
    private fun localIme(entry: DelegatedInputRegistry.Entry) {
        if (!applyIme(entry)) imeRoutes.add(entry)
    }

    private fun applyIme(entry: DelegatedInputRegistry.Entry): Boolean {
        val ok = try {
            check(runCatching { registry.requireDisplay(entry.id, entry.token) }.getOrNull() === entry) { "Экран уже закрыт" }
            requireTrustedDisplay(entry.id)
            check(DisplayIme.available(context)) { "нет ${DisplayIme.PERMISSION}" }
            DisplayIme.enable(entry.id, imePolicy(entry))
            true
        } catch (e: Exception) {
            AppLog.i("DESKTOP IME: дисплей ${entry.id} — LOCAL не применён (${e.javaClass.simpleName}: ${e.message}), повтор", false)
            false
        } catch (e: LinkageError) {
            AppLog.i("DESKTOP IME: дисплей ${entry.id} — скрытый API недоступен: ${e.message}", false)
            false
        }
        if (ok) AppLog.i("DESKTOP IME: дисплей ${entry.id} — ${if (imePolicy(entry) == DisplayIme.HIDE) "без клавиатуры (голосовой ввод)" else "LOCAL"} подтверждён", false)
        return ok
    }

    /** The user's choice "Typing in app windows" (Settings → Car apps, ADR 0128). */
    private fun imePolicy(entry: DelegatedInputRegistry.Entry): Int =
        DisplayIme.policyFor(entry.parent != null, com.autobridge.app.launcher.LauncherPrefs(context).voiceOnlyTyping)

    @Synchronized private fun refreshIme() {
        if (activeGateway.get() !== this || !DelegatedDesktopAccess.isReady(context)) return
        imeRoutes.refresh(SystemClock.elapsedRealtime(), ::applyIme)
    }

    @Synchronized override fun resizeDisplay(displayId: Int, token: IBinder, width: Int, height: Int) {
        requireActive(); requireTrustedDisplay(displayId)
        registry.resize(displayId, token, width, height)
        UinputTouch.want(context, displayId, width, height)
    }

    @Synchronized override fun unregisterDisplay(displayId: Int, token: IBinder) {
        requireCaller() // Cleanup remains possible after activation has ended.
        registry.unregister(displayId, token)
        UinputTouch.drop(displayId)
        liveDisplayIds = registry.registeredDisplayIds()
        imeRoutes.retain(liveDisplayIds)
        wakeLocks.retain(liveDisplayIds)
    }

    /**
     * Actual display flags to the log (shows whether Android accepted ALWAYS_UNLOCKED); a display in its own DisplayGroup must not
     * turn off on screen timeout, the power button does not put it to sleep (goToSleep touches only the default group).
     */
    private fun holdAwake(displayId: Int) {
        val display = displays.getDisplay(displayId) ?: return
        val group = VdmDesktop.groupId(display)
        AppLog.i("WAKE экран $displayId: ${DisplayWakeLocks.describe(display.flags)} группа=$group", false)
        if (DisplayWakeLocks.shouldHold(display.flags, group)) wakeLocks.hold(displayId)
    }

    override fun createDeviceDisplay(surface: android.view.Surface, name: String, width: Int, height: Int,
        density: Int, flags: Int, owner: IBinder): Int {
        // The host may have died when the HU connected (Samsung restarts adbd): wait for the restart outside the gateway monitor.
        VdmHostLink.awaitHost(VdmHostRestart.WAIT_MS)
        return createDeviceDisplayLocked(surface, name, width, height, density, flags, owner)
    }

    @Synchronized private fun createDeviceDisplayLocked(surface: android.view.Surface, name: String, width: Int, height: Int,
        density: Int, flags: Int, owner: IBinder): Int {
        requireActive()
        return VdmHostLink.create(surface, name, width, height, density, flags, owner)
    }

    @Synchronized override fun resizeDeviceDisplay(displayId: Int, width: Int, height: Int, density: Int) {
        requireActive()
        VdmHostLink.resize(displayId, width, height, density)
    }

    @Synchronized override fun releaseDeviceDisplay(displayId: Int) {
        requireCaller() // release also after activation ends
        VdmHostLink.release(displayId)
    }

    /** ADR 0144: parking comes right before deactivate, re-attaching in the next session; both by the producer only. */
    @Synchronized override fun setDeviceDisplaySurface(displayId: Int, surface: android.view.Surface?) {
        requireCaller()
        VdmHostLink.setSurface(displayId, surface)
    }

    @Synchronized override fun injectInput(displayId: Int, token: IBinder, event: InputEvent, actionButton: Int) {
        try {
            requireActive()
            val owned = registry.requireDisplay(displayId, token)
            requireTrustedDisplay(displayId)
            when (event) {
                is MotionEvent -> {
                    require(event.source == InputDevice.SOURCE_MOUSE || event.source == InputDevice.SOURCE_TOUCHSCREEN)
                    require(event.pointerCount in 1..2 &&
                        (event.source != InputDevice.SOURCE_MOUSE || event.pointerCount == 1))
                    require((0 until event.pointerCount).all { i ->
                        event.getX(i).isFinite() && event.getY(i).isFinite() &&
                            event.getX(i) >= 0 && event.getX(i) < owned.width &&
                            event.getY(i) >= 0 && event.getY(i) < owned.height
                    })
                    if (event.source == InputDevice.SOURCE_TOUCHSCREEN) {
                        require(actionButton == 0 && event.buttonState == 0)
                        DesktopTouchState.validate(event.actionMasked, event.actionIndex,
                            IntArray(event.pointerCount) { event.getPointerId(it) },
                            FloatArray(event.pointerCount) { event.getX(it) },
                            FloatArray(event.pointerCount) { event.getY(it) })
                        // h1007: with the phone screen off Android 13–15 drops inject - the gesture goes to the uinput touchscreen.
                        if (UinputTouch.route(displayId, event, owned.width, owned.height)) return
                        // h1151: no uinput touchscreen (A13) - wake the phone, otherwise the inject below is dropped.
                        wakeForTouch(displayId, event.actionMasked == MotionEvent.ACTION_DOWN)
                    }
                    require(actionButton == 0 || actionButton == MotionEvent.BUTTON_PRIMARY)
                    if (actionButton != 0) setActionButton.invoke(event, actionButton)
                }
                is KeyEvent -> require(actionButton == 0 && event.keyCode in 0..1000 &&
                    event.action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
                else -> error("Недопустимый тип ввода")
            }
            displayEvents.setDisplayId(event, displayId)
            check(inject.invoke(inputManager, event, 0) == true) { "Android отклонил ввод на отдельный экран" }
        } finally { (event as? MotionEvent)?.recycle() }
    }

    /** [TouchWakePolicy]: KEYCODE_WAKEUP to the phone and wait for wake-up; the gesture is held, following events wait on the monitor. */
    private fun wakeForTouch(displayId: Int, isDown: Boolean) {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        val interactive = runCatching { power.isInteractive }.getOrNull()
        if (!TouchWakePolicy.shouldWake(Build.VERSION.SDK_INT, isDown, interactive, Build.MANUFACTURER)) return
        val start = SystemClock.uptimeMillis()
        val sent = runCatching {
            for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                val now = SystemClock.uptimeMillis()
                val key = KeyEvent(now, now, action, KeyEvent.KEYCODE_WAKEUP, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
                check(inject.invoke(inputManager, key, 0) == true) { "отклонён" }
            }
        }
        while (!power.isInteractive && SystemClock.uptimeMillis() - start < TouchWakePolicy.WAIT_MS) SystemClock.sleep(20)
        val awake = power.isInteractive
        if (awake) SystemClock.sleep(TouchWakePolicy.SETTLE_MS)
        AppLog.i("WAKE тач при погашенном экране телефона, дисплей $displayId: KEYCODE_WAKEUP " +
            "${sent.exceptionOrNull()?.let { "не отправлен (${it.javaClass.simpleName}: ${it.message})" } ?: "отправлен"}, " +
            "экран ${if (awake) "вкл" else "выкл"} через ${SystemClock.uptimeMillis() - start} мс", false)
    }

    // ADR 0145: the three task polls check the caller under the lock but read the task list outside it. The read can
    // take seconds inside Android (5.7 s on Honor), and injectInput needs the same lock: every touch used to wait.
    override fun childTaskState(displayId: Int, token: IBinder, packageName: String): Int {
        synchronized(this) {
            requireActive()
            check(registry.requireDisplay(displayId, token).parent != null) { "Ожидался экран виджета" }
            requireTrustedDisplay(displayId)
        }
        EmbeddedDisplayPolicy.requirePackage(packageName)
        val permitted = DelegatedDesktopAccess.hasPermissions(context)
        return DelegatedDesktopPolicy.taskState(displayId, context.applicationInfo.uid / 100000, packageName, permitted, readTasks(permitted))
    }

    /** Task packages of the child screen for "Recents": only this screen and this user, null - unknown. */
    override fun childTaskPackages(displayId: Int, token: IBinder): Array<String>? {
        synchronized(this) {
            requireActive()
            check(registry.requireDisplay(displayId, token).parent != null) { "Ожидался экран виджета" }
            requireTrustedDisplay(displayId)
        }
        val permitted = DelegatedDesktopAccess.hasPermissions(context)
        return DelegatedDesktopPolicy.childPackages(displayId, context.applicationInfo.uid / 100000, permitted, readTasks(permitted))
            ?.toTypedArray()
    }

    /** The app of this child screen is in full-screen mode: 1 yes, 0 no, -1 unknown. */
    override fun childFullscreen(displayId: Int, token: IBinder, packageName: String): Int {
        synchronized(this) {
            requireActive()
            check(registry.requireDisplay(displayId, token).parent != null) { "Ожидался экран виджета" }
            requireTrustedDisplay(displayId)
        }
        EmbeddedDisplayPolicy.requirePackage(packageName)
        val permitted = DelegatedDesktopAccess.hasPermissions(context)
        val tasks = readTasks(permitted)
        // raw value to the log on change: the first run on an HU shows whether Android provides the field
        val raw = tasks?.firstOrNull { it.displayId == displayId }?.let { "${it.topPackage}:${it.visibleTypes}" }
        val changed = synchronized(pollLock) { (raw != lastVisibleTypes).also { if (it) lastVisibleTypes = raw } }
        if (changed) AppLog.i("TASKS экран $displayId: requestedVisibleTypes $raw", false)
        return DelegatedDesktopPolicy.fullscreen(displayId, context.applicationInfo.uid / 100000, packageName, permitted, tasks)
    }
    private var lastVisibleTypes: String? = null
    /** Guards the poll-only log state, which is read and written outside the gateway lock. */
    private val pollLock = Any()

    @Suppress("DEPRECATION")
    private fun readTasks(permitted: Boolean): List<DelegatedDesktopPolicy.Task>? {
        var tasks: List<DelegatedDesktopPolicy.Task>? = null
        if (!permitted) diag("прав", "нет прав рабочего стола в процессе ${Process.myPid()}")
        else try {
            val running = context.getSystemService(ActivityManager::class.java).getRunningTasks(100)
            var unreadable = 0
            tasks = running.map {
                val identity = FrameworkTaskIdentityReader.read(it)
                if (identity == null && unreadable++ == 0) diag("displayId", "displayId/userId задачи ${it.taskId} не прочитаны: " +
                    FrameworkTaskIdentityReader.diagnose(it) + "; дальше по пакету")
                DelegatedDesktopPolicy.Task(identity?.displayId ?: DelegatedDesktopPolicy.UNKNOWN,
                    identity?.userId ?: DelegatedDesktopPolicy.UNKNOWN,
                    it.baseActivity?.packageName, it.topActivity?.packageName,
                    visible = it.isVisible,
                    visibleTypes = FrameworkTaskIdentityReader.requestedVisibleTypes(it))
            }
            if (unreadable == 0) diag("ok", "задачи читаются: ${running.size}, displayId/userId доступны")
        } catch (e: Exception) {
            diag("исключение", "getRunningTasks: ${e.javaClass.simpleName}: ${e.message}")
        }
        return tasks
    }

    /** Reason why task state is detected poorly: logged once per reason change. */
    private var lastDiag: String? = null
    private fun diag(key: String, text: String) {
        synchronized(pollLock) {
            if (key == lastDiag) return
            lastDiag = key
        }
        AppLog.i("TASKS $text", false)
    }

    private fun requireCaller() {
        check(Binder.getCallingUid() == Process.myUid()) { "Шлюз ввода доступен только AutoBridge" }
    }
    private fun requireActive() { requireCaller(); check(DelegatedDesktopAccess.isReady(context)) { "Доступ завершён" } }
    private fun requireTrustedDisplay(id: Int) {
        require(id > 0) { "Ввод на основной экран телефона запрещён" }
        check(!VdmHostLink.isLost(id)) { VdmHostLink.HOST_RESTARTING } // h1598: the host died, the desktop will be recreated on the new one
        val display = checkNotNull(displays.getDisplay(id)) { "Экран уже закрыт" }
        check(display.isValid && display.flags and 128 != 0) { "Ожидался доверенный отдельный экран" }
    }

    companion object {
        const val EXTRA_BINDER = "headswap_delegated_input_gateway"
        private val activeGateway = java.util.concurrent.atomic.AtomicReference<DelegatedInputGateway?>()
        /** Activation pulse: retry LOCAL for displays where Android did not apply it right away. */
        fun refreshImeRoutes() { activeGateway.get()?.refreshIme() }
    }
}
