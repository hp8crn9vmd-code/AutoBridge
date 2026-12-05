package com.autobridge.app.dex

import android.app.KeyguardManager
import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.MotionEvent
import com.autobridge.app.AppLog
import java.util.concurrent.Executors

/**
 * h1007 (Android 13–15): desktop touch with the phone screen off. While the phone is interactive, touch goes as
 * before (injectInputEvent); for a touch with the screen off the whole gesture goes to the touchscreen of the shell host
 * [UinputHostMain]. The path is chosen on ACTION_DOWN and does not change until the gesture ends. No host - everything as before.
 * The desktop screen and every child screen have a touchscreen (h1081: full-screen app).
 */
internal object UinputTouch {
    const val METHOD = "uinput_host"
    val supported: Boolean get() = VdmHostPolicy.uinputSdk(Build.VERSION.SDK_INT)

    private val client = Binder()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "headswap-uinput").apply { isDaemon = true } }
    @Volatile private var host: IUinputHost? = null
    @Volatile private var appContext: Context? = null
    private val wanted = HashMap<Int, Pair<Int, Int>>()
    private val opened = HashSet<Int>()
    /** Path of the current gesture per display: true - uinput. */
    private val gestures = HashMap<Int, Boolean>()
    private val converters = HashMap<Int, UinputTouchEvents>()
    private var describedDowns = 0
    @Volatile private var lastHostError = ""

    /** From [VdmHostProvider.call]; the caller is already verified as uid 2000. */
    fun accept(context: Context, extras: Bundle?): Bundle {
        val binder = extras?.getBinder(VdmDesktop.EXTRA_HOST)
        val status = extras?.getString(VdmDesktop.EXTRA_STATUS) ?: "?"
        if (binder == null || !supported || !DelegatedDesktopAccess.isReady(context)) {
            log("хост отклонён (активация не готова или Android не 13–15): $status")
            return Bundle().apply { putBoolean(VdmDesktop.EXTRA_ACCEPTED, false) }
        }
        appContext = context.applicationContext
        val next = IUinputHost.Stub.asInterface(binder)
        val pending = synchronized(this) {
            host = next
            opened.clear()
            runCatching { binder.linkToDeath({ onHostDied(next) }, 0) }
            wanted.keys.toList()
        }
        log("хост подключён: $status")
        pending.forEach(::openAsync)
        return Bundle().apply { putBoolean(VdmDesktop.EXTRA_ACCEPTED, true); putBinder(VdmDesktop.EXTRA_CLIENT, client) }
    }

    private fun onHostDied(dead: IUinputHost) {
        synchronized(this) { if (host === dead) { host = null; opened.clear() } }
        log("хост завершился: тач при погашенном экране снова не работает (${screenState()})")
    }

    /** The desktop screen was registered or changed size. */
    fun want(context: Context, displayId: Int, width: Int, height: Int) {
        if (!supported) return
        appContext = context.applicationContext
        synchronized(this) { wanted[displayId] = width to height; opened.remove(displayId) }
        if (host == null) log("дисплей $displayId ${width}x$height: жду хост")
        openAsync(displayId)
    }

    fun drop(displayId: Int) {
        if (!supported) return
        val h = synchronized(this) {
            wanted.remove(displayId); opened.remove(displayId); gestures.remove(displayId); converters.remove(displayId)
            host
        } ?: return
        worker.execute { runCatching { h.close(displayId) } }
    }

    fun dropAll() { synchronized(this) { wanted.keys.toList() }.forEach(::drop) }

    private fun openAsync(displayId: Int) = worker.execute {
        val (h, size) = synchronized(this) { host to wanted[displayId] }
        if (h == null || size == null) return@execute
        val ok = runCatching { h.open(displayId, size.first, size.second) }
        synchronized(this) { if (ok.getOrNull() == true && host === h && wanted[displayId] == size) opened += displayId }
        val reason = ok.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" }
            ?: if (ok.getOrNull() == true) null else runCatching { h.lastError() }.getOrNull()
        log("тачскрин дисплея $displayId ${size.first}x${size.second}: ${if (reason == null) "создан" else "не создан ($reason)"}")
        if (reason == null) {
            Thread.sleep(1_000)
            log("тачскрин дисплея $displayId через 1 с: ${runCatching { h.describe(displayId) }.getOrElse { it.message }}")
        }
    }

    /**
     * Desktop touch (already checked by the gateway). true - the event went to uinput, false - the caller injects as before.
     */
    fun route(displayId: Int, event: MotionEvent, width: Int, height: Int): Boolean {
        if (!supported) return false
        val action = event.actionMasked
        val h: IUinputHost
        synchronized(this) {
            val use = if (action == MotionEvent.ACTION_DOWN) {
                val ready = host?.asBinder()?.isBinderAlive == true && displayId in opened
                val interactive = interactive()
                (ready && interactive == false).also { gestures[displayId] = it; logDown(displayId, it, ready, interactive) }
            } else gestures[displayId] ?: false
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) gestures.remove(displayId)
            if (!use) return false
            h = host ?: return true // the host died mid-gesture: the event is lost, half a gesture is not injected
        }
        val n = event.pointerCount
        val triplets = synchronized(this) {
            converters.getOrPut(displayId) { UinputTouchEvents() }.convert(action, event.actionIndex,
                IntArray(n) { event.getPointerId(it) }, FloatArray(n) { event.getX(it) }, FloatArray(n) { event.getY(it) }, width, height)
        }
        if (triplets.isNotEmpty()) runCatching { h.events(displayId, triplets) }
            .onFailure { log("событие не отправлено: ${it.javaClass.simpleName}: ${it.message}") }
        // events() is oneway: a write error in the host is visible only via lastError (h1025: test1 silently did not write on A15).
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) worker.execute {
            val error = runCatching { h.lastError() }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
            if (error.isNotEmpty() && error != lastHostError) { lastHostError = error; log("ошибка хоста: $error") }
        }
        return true
    }

    private fun logDown(displayId: Int, uinput: Boolean, ready: Boolean, interactive: Boolean?) {
        log("тач DOWN дисплей $displayId -> ${if (uinput) "uinput" else "inject"} (тачскрин ${if (ready) "готов" else "нет"}, ${screenState(interactive)})")
        val h = host
        if (uinput && h != null && describedDowns++ < 3) worker.execute {
            log("тачскрин дисплея $displayId на касании: ${runCatching { h.describe(displayId) }.getOrElse { it.message }}")
        }
    }

    private fun interactive(): Boolean? = runCatching { appContext?.getSystemService(PowerManager::class.java)?.isInteractive }.getOrNull()

    private fun screenState(interactive: Boolean? = interactive()): String {
        val locked = runCatching { appContext?.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked }.getOrNull()
        return "экран телефона ${when (interactive) { true -> "вкл"; false -> "выкл"; null -> "?" }}, keyguard=$locked"
    }

    private fun log(text: String) = AppLog.i("UINPUT $text", false)
}
