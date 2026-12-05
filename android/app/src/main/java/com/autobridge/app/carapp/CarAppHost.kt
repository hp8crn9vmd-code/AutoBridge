package com.autobridge.app.carapp

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.car.app.model.TemplateWrapper
import com.autobridge.app.AppLog
import com.autobridge.app.R

/**
 * AutoBridge is a Car App Library host for the desktop navigator: the app's map is drawn straight into the surface of the navigator
 * window at its size, templates (maneuver, buttons, lists) are drawn by the launcher, the route from updateTrip goes to the HU
 * as hints ([com.autobridge.app.aa.DesktopNavHints]). Any navigator, as long as it is on the Car App Library
 * ([CarAppCatalog]); a host or app refusal - the navigator opens as a regular window.
 * One session at a time, everything on its own thread; calls - from any thread.
 */
object CarAppHost {
    enum class Status { IDLE, CONNECTING, READY, REFUSED }

    private val thread = HandlerThread("car-app-host").apply { start() }
    private val h = Handler(thread.looper)
    private lateinit var app: Context
    private var session: CarAppSession? = null

    /** Package of the navigator the host works with; null - host off. */
    @Volatile var pkg: String? = null
        private set
    @Volatile var status = Status.IDLE
        private set
    /** The app's last template (drawn by the launcher); null - none yet or the session dropped. */
    @Volatile var template: TemplateWrapper? = null
        private set
    @Volatile var toast: CharSequence? = null
        private set
    /** The last template for the launcher to draw; null - no template. */
    @Volatile var ui: CarUi? = null
        private set
    private var mapper: CarUiMapper? = null

    /** status / template / toast changed. Called on the host thread. */
    @Volatile var onChange: (() -> Unit)? = null
    /** The navigator refused (package): show it as a window. Called on the host thread. */
    @Volatile var onRefused: ((String) -> Unit)? = null

    // what we give the app; thread h only
    private var surface: Surface? = null
    private var sw = 0
    private var sh = 0
    private var scale = 1f
    /**
     * Night for the navigator; null - UI_MODE_NIGHT_UNDEFINED: the navigator decides day/night by its own settings (the owner 04.11:
     * CarLife has no headlights signal, HUs do not send CHANGE_MD_THEME). Stand 04.11: 2GIS with the "auto" theme takes the phone theme on UNDEFINED.
     */
    private var night: Boolean? = null
    private var areas: Triple<Int, Int, Int>? = null

    /** cmd car_host_off / car_host: Car App Library navigators as a regular window (to compare on the stand). */
    @Volatile var enabled = true

    /** The navigator's "Hints on the cluster" (launcher setting, h800): false - this package as a window, like on the phone. */
    @Volatile var allowFor: (String) -> Boolean = { true }

    /** cmd car_dump: write full templates to the log (to study new navigators). */
    @Volatile var dumpTemplates = false

    private fun log(line: String) = AppLog.i("CARAPP $line", false)

    /** Bring up the host for [target]; if the same package is already up - nothing. The previous navigator is closed completely. */
    fun start(ctx: Context, target: CarAppTarget) {
        h.post {
            app = ctx.applicationContext
            val cur = session
            if (cur != null && cur.target.pkg == target.pkg) return@post
            cur?.stop()
            log("старт ${target.pkg}/${target.service}")
            pkg = target.pkg
            scaleFor?.let { scale = it(target.pkg) }
            template = null; toast = null; ui = null
            if (mapper == null) mapper = CarUiMapper(app, units(app)) { r -> h.post(r) }
            setStatus(Status.CONNECTING)
            val s = CarAppSession(app, target, h, events)
            session = s
            s.start()
            s.update(view())
        }
    }

    fun stop() {
        h.post {
            // after a refusal there is no session anymore, but pkg and REFUSED must be cleared
            session?.stop()
            session = null
            pkg = null; template = null; toast = null; ui = null
            setStatus(Status.IDLE)
        }
    }

    /** Navigator window surface in px; null - no window. dpi comes from the scale step, not from the display (CarConfigMath.BASE_DPI). */
    fun setSurface(s: Surface?, w: Int, hgt: Int) {
        h.post { surface = s; sw = w; sh = hgt; push() }
    }

    /**
     * What the launcher draws over the map, in surface px: [leftPx] cards/panel on the left, [rightPx] button strip on the right,
     * [topPx] strip at the top. null - default ([CarAreas.default]).
     */
    fun setAreas(leftPx: Int, rightPx: Int, topPx: Int) { h.post { areas = Triple(leftPx, rightPx, topPx); push() } }

    /**
     * The card on the home screen shows a crop [crop] of the full-screen surface 1:1; null - navigator full screen.
     * The surface size does not change: re-handing the same Surface with a new size hangs 2GIS (its splash
     * takes lockCanvas while the engine in another process still holds EGL on it; stand 04.11).
     */
    fun setCrop(crop: Box?) { h.post { if (this.crop != crop) { this.crop = crop; push() } } }
    private var crop: Box? = null

    /** Our cards inside the home-screen card: [leftPx] on the left or [topPx] at the top, map buttons [rightPx] on the right; crop px. */
    fun setCropAreas(leftPx: Int, topPx: Int, rightPx: Int) {
        h.post { val v = Triple(leftPx, rightPx, topPx); if (cropAreas != v) { cropAreas = v; push() } }
    }
    private var cropAreas = Triple(0, 0, 0)

    /** cmd car_night: true/false - night/day from the host, null - as in the navigator settings. */
    fun setNight(value: Boolean?) { h.post { if (night != value) { night = value; push() } } }

    /** "Map scale" multiplier (1 = "Auto"). */
    fun setScale(value: Float) { h.post { if (scale != value) { scale = value; push() } } }
    /** Saved "Map scale" of the navigator (package -> multiplier); taken at session start. */
    @Volatile var scaleFor: ((String) -> Float)? = null

    /** Touch in the navigator window: all fingers, coordinates already in the surface; [index] - the POINTER_DOWN/UP finger. */
    fun touch(action: Int, index: Int, xs: FloatArray, ys: FloatArray) { h.post { session?.touch(action, index, xs, ys) } }

    /** Host "Back": the app decides itself what to close. */
    fun back() { h.post { session?.back() } }

    /** Intent to the host navigator (route from Alice); host not up - false, and the intent did not go out. */
    fun newIntent(i: android.content.Intent): Boolean {
        if (pkg == null) return false
        h.post { session?.newIntent(i) ?: log("onNewIntent: сессии нет") }
        return true
    }

    /** cmd car_click --ei i N: press the N-th clickable element of the current template. */
    fun click(i: Int) { h.post { CarTemplateDump.click(i) } }

    private fun push() { session?.update(view()) }

    private fun units(c: Context) = CarUnits(
        c.getString(R.string.l_u_m), c.getString(R.string.l_u_km), c.getString(R.string.l_u_ft), c.getString(R.string.l_u_mi),
        c.getString(R.string.l_u_yd), c.getString(R.string.l_u_min), c.getString(R.string.l_u_h),
    )

    private fun view(): CarAppSession.View {
        val c = crop
        val (visible, stable) = when {
            c != null -> CarAreas.of(c, cropAreas.first, cropAreas.second, cropAreas.third) // in the card - maneuver, arrival, map buttons
            else -> areas?.let { (l, r, t) -> CarAreas.of(sw, sh, l, r, t) } ?: CarAreas.default(sw, sh)
        }
        return CarAppSession.View(surface, sw, sh, CarConfigMath.dpi(scale), night, visible, stable)
    }

    private fun setStatus(s: Status) {
        if (status == s) return
        status = s
        onChange?.invoke()
    }

    private val events = object : CarAppSession.Events {
        override fun onReady(s: CarAppSession) { if (s === session) setStatus(Status.READY) }

        override fun onRefused(s: CarAppSession, why: CarAppRefusal) {
            if (s !== session) return
            CarAppCatalog.verdicts.refuse(s.target, why)
            session = null
            s.stop()
            template = null; ui = null
            setStatus(Status.REFUSED)
            onRefused?.invoke(s.target.pkg)
        }

        override fun onTemplate(s: CarAppSession, t: TemplateWrapper?) {
            if (s !== session) return
            template = t
            ui = runCatching { mapper?.map(t?.template) }.onFailure { log("шаблон не разобран: ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
            // reflection over the whole tree - only for study on the stand, NavigationTemplate arrives every second
            if (dumpTemplates) CarTemplateDump.collect(t, ::log)
            onChange?.invoke()
        }

        override fun onToast(s: CarAppSession, text: CharSequence) {
            if (s !== session) return
            log("тост: $text")
            toast = text
            onChange?.invoke()
        }
    }
}
