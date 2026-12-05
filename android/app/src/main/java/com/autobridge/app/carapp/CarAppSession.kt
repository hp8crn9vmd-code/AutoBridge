package com.autobridge.app.carapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Handler
import android.os.IBinder
import android.os.SystemClock
import android.view.Surface
import androidx.car.app.AppInfo
import androidx.car.app.FailureResponse
import androidx.car.app.HandshakeInfo
import androidx.car.app.IAppHost
import androidx.car.app.IAppManager
import androidx.car.app.ICarApp
import androidx.car.app.ICarHost
import androidx.car.app.IOnDoneCallback
import androidx.car.app.ISurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Alert
import androidx.car.app.model.CarText
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.TemplateWrapper
import androidx.car.app.navigation.INavigationHost
import androidx.car.app.navigation.model.Trip
import androidx.car.app.serialization.Bundleable
import androidx.car.app.versioning.CarAppApiLevels
import com.autobridge.app.AppLog
import com.autobridge.app.aa.AaMetaSink
import com.autobridge.app.aa.AaNavDistance
import com.autobridge.app.aa.AaNavTurn
import com.autobridge.app.aa.DesktopNavHints
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One host session with one navigator. Order as in the AA host: bind -> getAppInfo -> onHandshakeCompleted ->
 * onAppCreate -> onAppStart -> onAppResume, each step after the reply to the previous one (otherwise "Lifecycle is not at least
 * created"); getManager("app") -> getTemplate. Surface - via ISurfaceCallback from setSurfaceCallback.
 * Everything on thread [h]; binds reply on binder threads and move the work to [h].
 */
internal class CarAppSession(
    private val app: Context,
    val target: CarAppTarget,
    private val h: Handler,
    private val events: Events,
) {
    interface Events {
        fun onReady(s: CarAppSession)
        fun onRefused(s: CarAppSession, why: CarAppRefusal)
        fun onTemplate(s: CarAppSession, t: TemplateWrapper?)
        fun onToast(s: CarAppSession, text: CharSequence)
    }

    /** What the host is giving the app now (written by CarAppHost, thread h only). */
    class View(
        val surface: Surface?, val w: Int, val h: Int, val dpi: Int, val night: Boolean?,
        val visible: Box, val stable: Box,
    )

    private var view: View? = null
    private var stopped = false
    private var conn: ServiceConnection? = null
    private var carApp: ICarApp? = null
    private var appManager: IAppManager? = null
    private var surfaceCb: ISurfaceCallback? = null
    /** The surface handed to the app, and with what sizes/dpi. */
    private var delivered: SurfaceContainerKey? = null
    private var sentVisible: Box? = null
    private var sentStable: Box? = null
    private var sentConfig: String? = null
    private var ready = false
    private var navigating = false
    private var deaths = ArrayDeque<Long>()
    private val touch = CarTouch()
    /** Bind generation: replies of an old connection after reconnecting are ignored. */
    private var gen = 0
    /** The last logged template (class and message text) - only changes are logged. */
    private var lastTemplateLog: String? = null
    /** What has already been logged from app calls on binder threads: once per session. */
    private val hostTypesLogged = ConcurrentHashMap.newKeySet<String>()
    private val locationLogged = AtomicBoolean(false)

    private data class SurfaceContainerKey(val surface: Surface, val w: Int, val h: Int, val dpi: Int)

    private fun log(line: String) = AppLog.i("CARAPP ${target.pkg}: $line", false)

    // --- control (thread h) ---

    fun start() {
        val c = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                h.post { if (!stopped) connected(ICarApp.Stub.asInterface(binder)) }
            }
            override fun onServiceDisconnected(name: ComponentName) {
                h.post { if (!stopped) disconnected() }
            }
            override fun onBindingDied(name: ComponentName) {
                // force-stop or package update: this bind will not come back, bind again
                h.post { if (!stopped && conn === this) rebind() }
            }
        }
        val intent = Intent(CarAppCatalog.ACTION).setComponent(ComponentName(target.pkg, target.service))
        val ok = try {
            app.bindService(intent, c, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        } catch (e: SecurityException) {
            log("bindService: нет доступа (${e.message})"); refuse(CarAppRefusal.PERMISSION); return
        } catch (e: Exception) {
            log("bindService упал: ${e.javaClass.simpleName}: ${e.message}"); false
        }
        log("bindService ${target.service} -> $ok")
        log("локация: ${CarAppLocation.of(app, target.pkg).describe()}")
        if (ok) conn = c else refuse(CarAppRefusal.BIND)
    }

    /** Order matters: take the surface away first, otherwise the app process outlives the host and draws into a dead
     *  surface, and the new session hangs on the splash (2GIS, 04.11). */
    fun stop() {
        if (stopped) return
        stopped = true
        gen++
        val a = carApp
        releaseSurface()
        if (a != null && ready) {
            runCatching { a.onAppPause(done("onAppPause")) }
            runCatching { a.onAppStop(done("onAppStop")) }
        }
        endNavigation()
        conn?.let { runCatching { app.unbindService(it) } }
        conn = null; carApp = null; appManager = null; surfaceCb = null; ready = false
        log("остановлен")
    }

    fun update(v: View) {
        view = v
        if (stopped || !ready) return
        val a = carApp ?: return
        val cfg = configKey(v)
        if (cfg != sentConfig) {
            sentConfig = cfg
            runCatching { a.onConfigurationChanged(carConfig(v), done("onConfigurationChanged")) }
                .onFailure { log("onConfigurationChanged упал: ${it.javaClass.simpleName}") }
        }
        deliverSurface()
    }

    fun touch(action: Int, index: Int, xs: FloatArray, ys: FloatArray) {
        val cb = surfaceCb ?: return
        try {
            when (val o = touch.feed(action, index, xs, ys)) {
                is CarTouch.Click -> cb.onClick(o.x, o.y)
                is CarTouch.Scroll -> cb.onScroll(o.dx, o.dy)
                is CarTouch.Scale -> cb.onScale(o.x, o.y, o.factor)
                null -> {}
            }
        } catch (e: Exception) { log("касание не ушло: ${e.javaClass.simpleName}") }
    }

    /** Intent to the app (route from the assistant: ACTION_NAVIGATE + geo:); session not up yet - handed over after onAppResume. */
    fun newIntent(i: Intent) {
        val a = carApp
        if (a == null || !ready) { pendingIntent = i; log("onNewIntent отложен до готовности"); return }
        pendingIntent = null
        val g = gen
        runCatching { a.onNewIntent(i, done("onNewIntent")) }
            .onSuccess { log("onNewIntent ${i.action} ${i.dataString}") }
            .onFailure { log("onNewIntent упал: ${it.javaClass.simpleName}") }
        // Yandex Navigator builds the route on the next getTemplate of the root screen (the "screen ready" signal without
        // a repeat, decompiled 05.11), and does not call invalidate itself: ask for the template again.
        for (ms in TEMPLATE_AFTER_INTENT_MS) h.postDelayed({ if (g == gen && !stopped) pullTemplate(g) }, ms)
    }
    private var pendingIntent: Intent? = null

    fun back() {
        val m = appManager ?: return
        runCatching { m.onBackPressed(done("onBackPressed")) }.onFailure { log("назад упал: ${it.javaClass.simpleName}") }
    }

    // --- app lifecycle ---

    private fun connected(a: ICarApp) {
        val g = ++gen
        log("подключён")
        carApp = a; appManager = null; surfaceCb = null; delivered = null; sentVisible = null; sentStable = null
        sentConfig = null; ready = false; lastTemplateLog = null
        var answered = false
        h.postDelayed({ if (g == gen && !answered) { log("getAppInfo: нет ответа"); refuse(CarAppRefusal.NO_APP_INFO) } }, APP_INFO_TIMEOUT_MS)
        // handshake or create/start/resume without a reply - otherwise an empty map forever and the window will not open
        h.postDelayed({ if (g == gen && !ready) { log("не поднялся за ${READY_TIMEOUT_MS / 1000} с"); refuse(CarAppRefusal.CREATE) } }, READY_TIMEOUT_MS)
        try {
            a.getAppInfo(callback(g, "getAppInfo", onFail = { answered = true; refuse(CarAppRefusal.NO_APP_INFO) }) { r ->
                answered = true
                val info = runCatching { r?.get() as? AppInfo }.getOrNull()
                val level = CarAppPick.apiLevel(info?.minCarAppApiLevel, info?.latestCarAppApiLevel, CarAppApiLevels.getLatest())
                log("AppInfo min=${info?.minCarAppApiLevel} latest=${info?.latestCarAppApiLevel} lib=${info?.libraryDisplayVersion}; API $level")
                if (level == null) refuse(CarAppRefusal.API_LEVEL) else handshake(g, a, level)
            })
        } catch (e: Exception) {
            log("getAppInfo упал: ${e.javaClass.simpleName}"); refuse(CarAppRefusal.NO_APP_INFO)
        }
    }

    private fun handshake(g: Int, a: ICarApp, level: Int) {
        try {
            // the app's HostValidator answers here: refusal = the navigator does not allow a foreign host
            a.onHandshakeCompleted(Bundleable.create(HandshakeInfo(app.packageName, level)),
                callback(g, "handshake", onFail = { refuse(CarAppRefusal.HANDSHAKE) }) {
                    val v = view
                    sentConfig = v?.let(::configKey)
                    a.onAppCreate(host, Intent(), carConfig(v), callback(g, "onAppCreate", onFail = { refuse(CarAppRefusal.CREATE) }) {
                        a.onAppStart(callback(g, "onAppStart", onFail = { refuse(CarAppRefusal.CREATE) }) {
                            a.onAppResume(callback(g, "onAppResume", onFail = { refuse(CarAppRefusal.CREATE) }) { resumed(g, a) })
                        })
                    })
                })
        } catch (e: Exception) {
            log("рукопожатие упало: ${e.javaClass.simpleName}: ${e.message}"); refuse(CarAppRefusal.HANDSHAKE)
        }
    }

    private fun resumed(g: Int, a: ICarApp) {
        ready = true
        events.onReady(this)
        deliverSurface()
        pendingIntent?.let(::newIntent)
        a.getManager("app", callback(g, "getManager(app)") { r ->
            val b = runCatching { r?.get() }.getOrNull()
            appManager = (b as? IAppManager) ?: (b as? IBinder)?.let { IAppManager.Stub.asInterface(it) }
            pullTemplate(g)
        })
    }

    /** The app process died (MIUI kills :androidauto_*): BIND_AUTO_CREATE will restart the service, the session - from scratch. */
    private fun disconnected() {
        log("отключён")
        lost()
        noteDeath()
    }

    private fun rebind() {
        log("бинд умер, привязываюсь заново")
        // the death was already counted by onServiceDisconnected; without it (the service did not manage to connect) - count it here
        if (carApp != null) { lost(); if (noteDeath()) return }
        conn?.let { runCatching { app.unbindService(it) } }
        conn = null
        start()
    }

    private fun lost() {
        gen++
        carApp = null; appManager = null; surfaceCb = null; delivered = null; ready = false
        endNavigation()
        events.onTemplate(this, null)
    }

    /** One more app death; true - crashes too often, the session is refused. */
    private fun noteDeath(): Boolean {
        val now = SystemClock.uptimeMillis()
        deaths.addLast(now)
        while (deaths.isNotEmpty() && now - deaths.first() > DEATH_WINDOW_MS) deaths.removeFirst()
        if (deaths.size < MAX_DEATHS) return false
        log("падает ${deaths.size} раз за минуту")
        refuse(CarAppRefusal.DIED)
        return true
    }

    private fun refuse(why: CarAppRefusal) {
        if (stopped) return
        log("отказ: $why")
        events.onRefused(this, why)
    }

    private fun carConfig(v: View?): Configuration = Configuration(app.resources.configuration).apply {
        val dpi = v?.dpi?.takeIf { it > 0 } ?: 160
        if (v != null && v.w > 0 && v.h > 0) {
            screenWidthDp = CarConfigMath.dp(v.w, dpi)
            screenHeightDp = CarConfigMath.dp(v.h, dpi)
            smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
        }
        densityDpi = dpi
        // Day/night: the AutoBridge theme is not copied (2GIS was dark in the daytime). null - UNDEFINED, the navigator decides.
        val night = when (v?.night) {
            true -> Configuration.UI_MODE_NIGHT_YES
            false -> Configuration.UI_MODE_NIGHT_NO
            null -> Configuration.UI_MODE_NIGHT_UNDEFINED
        }
        uiMode = (uiMode and (Configuration.UI_MODE_TYPE_MASK or Configuration.UI_MODE_NIGHT_MASK).inv()) or
            Configuration.UI_MODE_TYPE_CAR or night
    }

    private fun configKey(v: View) = "${v.w}x${v.h}@${v.dpi} night=${v.night}"

    // --- surface and areas ---

    private fun deliverSurface() {
        val cb = surfaceCb ?: return
        if (!ready) return
        val v = view
        val s = v?.surface?.takeIf { it.isValid && v.w > 0 && v.h > 0 }
        val want = s?.let { SurfaceContainerKey(it, v.w, v.h, v.dpi) }
        try {
            // the same Surface with a new size or dpi (card <-> full screen, scale): for the app - as a new one
            if (delivered != null && delivered != want) releaseSurface()
            if (want != null && delivered == null) {
                cb.onSurfaceAvailable(Bundleable.create(SurfaceContainer(want.surface, want.w, want.h, want.dpi)), done("onSurfaceAvailable"))
                delivered = want
                sentVisible = null; sentStable = null
                log("поверхность ${want.w}x${want.h} dpi=${want.dpi} отдана")
            }
            if (want != null) {
                var areas = false
                if (v.visible != sentVisible) { cb.onVisibleAreaChanged(v.visible.rect(), done("onVisibleAreaChanged")); sentVisible = v.visible; areas = true }
                if (v.stable != sentStable) { cb.onStableAreaChanged(v.stable.rect(), done("onStableAreaChanged")); sentStable = v.stable; areas = true }
                if (areas) log("области visible=${v.visible.rect().toShortString()} stable=${v.stable.rect().toShortString()}")
            }
        } catch (e: Exception) {
            log("поверхность не отдана: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun releaseSurface() {
        val d = delivered ?: return
        delivered = null
        log("поверхность ${d.w}x${d.h} забрана")
        runCatching { surfaceCb?.onSurfaceDestroyed(Bundleable.create(SurfaceContainer(d.surface, d.w, d.h, d.dpi)), done("onSurfaceDestroyed")) }
    }

    private fun Box.rect() = Rect(left, top, right, bottom)

    // --- templates ---

    private fun pullTemplate(g: Int) {
        val m = appManager ?: return
        try {
            m.getTemplate(callback(g, "getTemplate", quiet = true) { r ->
                val t = runCatching { r?.get() as? TemplateWrapper }.getOrNull()
                logTemplate(t)
                events.onTemplate(this, t)
            })
        } catch (e: Exception) { log("getTemplate упал: ${e.javaClass.simpleName}") }
    }

    /** Template class logged on change (for MessageTemplate - the text too): visible if the navigator is stuck on "No location access". */
    private fun logTemplate(t: TemplateWrapper?) {
        val tpl = t?.template ?: return
        val line = buildString {
            append(tpl.javaClass.simpleName)
            if (tpl is MessageTemplate) append(": \"").append(text(tpl.message).replace("\n", " ").take(MESSAGE_LOG_CHARS)).append('"')
        }
        if (line == lastTemplateLog) return
        lastTemplateLog = line
        log("шаблон $line")
    }

    // --- navigation -> hints on the HU ---

    private fun endNavigation() {
        if (!navigating) return
        navigating = false
        sink { it.onNavStatus(0) } // otherwise the HU keeps the last arrow
    }

    private var lastTripLog = 0L

    private fun onTrip(t: Trip) {
        val step = t.steps.firstOrNull()
        val est = t.stepTravelEstimates.firstOrNull()
        val dest = t.destinationTravelEstimates.firstOrNull()
        val man = step?.maneuver
        val meters = est?.remainingDistance?.let { CarTrip.meters(it.displayDistance, it.displayUnit) }
        val now = SystemClock.uptimeMillis()
        if (now - lastTripLog > TRIP_LOG_MS) {
            lastTripLog = now
            log("Trip: манёвр ${man?.type} cue=\"${text(step?.cue)}\" дорога=\"${text(step?.road)}\" до манёвра $meters м, loading=${t.isLoading}, " +
                "иконка ${runCatching { man?.icon?.icon?.bitmap?.let { "${it.width}x${it.height}" } }.getOrNull()}")
        }
        if (man == null || meters == null) return
        val road = text(step.road).ifEmpty { text(step.cue) }
        sink {
            it.onNavTurn(AaNavTurn(CarTrip.turnFor(man.type), road, "CARAPP/${man.type}", man.roundaboutExitNumber.takeIf { n -> n > 0 }, null))
            it.onNavDistance(AaNavDistance(meters, est.remainingTimeSeconds.toInt().takeIf { s -> s >= 0 },
                dest?.remainingDistance?.let { d -> CarTrip.meters(d.displayDistance, d.displayUnit) },
                text(t.currentRoad).ifEmpty { null }))
        }
    }

    private inline fun sink(block: (AaMetaSink) -> Unit) {
        val t = DesktopNavHints.target ?: return
        try { block(t) } catch (e: Throwable) { log("в мост не ушло: ${e.javaClass.simpleName}: ${e.message}") }
    }

    private fun text(t: CarText?): String = t?.toCharSequence()?.toString().orEmpty()

    // --- what the app calls on the host (binder threads -> h) ---

    private val host = object : ICarHost.Stub() {
        override fun startCarApp(intent: Intent?) { log("startCarApp $intent - не поддерживаем") }
        override fun getHost(type: String?): IBinder? {
            if (hostTypesLogged.add(type.toString())) log("getHost $type")
            return hostFor(type)
        }
        private fun hostFor(type: String?): IBinder? = when (type) {
            "app" -> appHost
            "navigation" -> navHost
            else -> null
        }
        override fun finish() {
            h.post { if (!stopped) { log("приложение закрывает хост (finish)"); refuse(CarAppRefusal.FINISHED) } }
        }
    }

    private val appHost = object : IAppHost.Stub() {
        override fun invalidate() { h.post { if (!stopped) pullTemplate(gen) } }
        override fun showToast(text: CharSequence?, duration: Int) {
            if (text != null) h.post { if (!stopped) events.onToast(this@CarAppSession, text) }
        }
        override fun setSurfaceCallback(cb: ISurfaceCallback?) {
            h.post {
                if (stopped) return@post
                surfaceCb = cb; delivered = null; sentVisible = null; sentStable = null
                deliverSurface()
            }
        }
        override fun sendLocation(location: android.location.Location?) {
            if (locationLogged.compareAndSet(false, true)) log("sendLocation")
        }
        override fun showAlert(alert: Bundleable?) {
            val a = runCatching { alert?.get() as? Alert }.getOrNull()
            val what = runCatching { a?.let { " id=${it.id} \"${text(it.title)}\"" } }.getOrNull().orEmpty()
            log("showAlert$what - пока не рисуем")
        }
        override fun dismissAlert(id: Int) {}
        override fun openMicrophone(request: Bundleable?): Bundleable? = null
    }

    private val navHost = object : INavigationHost.Stub() {
        override fun navigationStarted() {
            h.post { if (!stopped) { log("navigationStarted"); navigating = true; sink { it.onNavStatus(1) } } }
        }
        override fun navigationEnded() {
            h.post { if (!stopped) { log("navigationEnded"); endNavigation() } }
        }
        override fun updateTrip(b: Bundleable?) {
            val trip = runCatching { b?.get() as? Trip }.onFailure { log("Trip не разобран: ${it.javaClass.simpleName}") }.getOrNull() ?: return
            h.post { if (!stopped) onTrip(trip) }
        }
    }

    // --- app replies ---

    private fun failText(r: Bundleable?): String = runCatching {
        val f = r?.get()
        if (f is FailureResponse) "type=${f.errorType} ${f.stackTrace.lineSequence().take(3).joinToString(" | ")}" else f.toString()
    }.getOrNull() ?: "?"

    /** Reply to a step: continue on thread h and only if the connection is the same ([g]). */
    private fun callback(g: Int, what: String, quiet: Boolean = false, onFail: (() -> Unit)? = null, next: (Bundleable?) -> Unit) =
        object : IOnDoneCallback.Stub() {
            override fun onSuccess(r: Bundleable?) {
                if (!quiet) log("$what: ок")
                h.post { if (g == gen && !stopped) runCatching { next(r) }.onFailure { log("после $what: ${it.javaClass.simpleName}: ${it.message}") } }
            }
            override fun onFailure(r: Bundleable?) {
                log("$what: отказ ${failText(r)}")
                if (onFail != null) h.post { if (g == gen && !stopped) onFail() }
            }
        }

    private fun done(what: String) = object : IOnDoneCallback.Stub() {
        override fun onSuccess(r: Bundleable?) {}
        override fun onFailure(r: Bundleable?) { log("$what: отказ ${failText(r)}") }
    }

    private companion object {
        val TEMPLATE_AFTER_INTENT_MS = longArrayOf(150L, 600L, 1500L)
        const val APP_INFO_TIMEOUT_MS = 5_000L
        const val READY_TIMEOUT_MS = 15_000L
        const val DEATH_WINDOW_MS = 60_000L
        const val MAX_DEATHS = 3
        const val TRIP_LOG_MS = 3_000L
        const val MESSAGE_LOG_CHARS = 120
    }
}
