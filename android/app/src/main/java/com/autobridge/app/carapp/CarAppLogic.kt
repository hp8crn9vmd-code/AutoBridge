package com.autobridge.app.carapp

import androidx.car.app.navigation.model.Maneuver
import com.autobridge.app.aa.AaMeta
import kotlin.math.roundToInt

/*
 * Pure JVM logic of our own Car App Library host: no Android types, computed in tests.
 * The host itself is CarAppHost / CarAppSession, navigator discovery is CarAppCatalog.
 */

/** Rectangle in navigator surface px (android.graphics.Rect is empty in JVM tests). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Map areas for the app (onVisibleAreaChanged / onStableAreaChanged), like the AA host.
 * visible - the map without our cards (maneuver, arrival, left panels); stable - also without button strips.
 * Invariant: visible != stable. 2GIS (libv4android, MapWidget*::calculatePosition) reads equal areas as
 * "the host draws nothing" and hides the speedometer with cameras and the mini-map.
 */
object CarAreas {
    /** Fraction of the height by which stable is below visible when there are no button strips (verified on the stand 04.11). */
    const val MIN_TOP_SHARE = 0.15f

    /**
     * [leftPx] - how many px on the left are taken by our cards/panel, [rightPx] - button strip on the right,
     * [topPx] - strip above the map. All in surface px; the excess is clipped to the size.
     */
    fun of(w: Int, h: Int, leftPx: Int, rightPx: Int, topPx: Int): Pair<Box, Box> =
        of(Box(0, 0, w, h), leftPx, rightPx, topPx)

    /** The same inside [frame] - the visible part of the surface (the card shows a crop of the full-screen map). */
    fun of(frame: Box, leftPx: Int, rightPx: Int, topPx: Int): Pair<Box, Box> {
        val w = frame.width
        val h = frame.height
        if (w <= 0 || h <= 0) return Box(0, 0, 0, 0) to Box(0, 0, 0, 0)
        val left = leftPx.coerceIn(0, w - 1)
        val right = (w - rightPx.coerceAtLeast(0)).coerceIn(left + 1, w)
        val top = topPx.coerceIn(0, h - 2)
        // stable below visible: 2GIS reads equal areas as "the host draws nothing"
        val stableTop = (top + (h * MIN_TOP_SHARE).roundToInt()).coerceIn(top + 1, h - 1)
        val x = frame.left
        val y = frame.top
        // buttons are always on screen: outside visible too (otherwise the 2GIS limit and mini-map go under them, stand 04.11)
        return Box(x + left, y + top, x + right, y + h) to Box(x + left, y + stableTop, x + right, y + h)
    }

    /** Crop of card size [cw]x[ch] from the center of surface [w]x[h]; card larger - the whole surface. */
    fun crop(w: Int, h: Int, cw: Int, ch: Int): Box {
        val x = ((w - cw) / 2).coerceAtLeast(0)
        val y = ((h - ch) / 2).coerceAtLeast(0)
        return Box(x, y, x + minOf(cw, w), y + minOf(ch, h))
    }

    /**
     * Touch in navigator window [viewW]x[viewH] to surface coordinates [w]x[h]: full screen the window stretches
     * the surface, in the home-screen card it shows the crop [crop] 1:1 (h1045: the tile became live, like YouTube's).
     */
    fun touch(x: Float, y: Float, viewW: Int, viewH: Int, w: Int, h: Int, crop: Box?): Pair<Float, Float> =
        if (crop == null || crop.width <= 0 || crop.height <= 0) x * w / viewW to y * h / viewH
        else crop.left + x * crop.width / viewW to crop.top + y * crop.height / viewH

    /** Until the renderer reports its geometry: as in the probe (cards on the left 36 %, buttons on the right 10 %, stable 15 % lower). */
    fun default(w: Int, h: Int): Pair<Box, Box> =
        of(w, h, (w * 0.36f).roundToInt(), (w * 0.10f).roundToInt(), 0)
}

/**
 * Maneuver and arrival cards in the navigator tile on the home screen (h1045: in 2- and 4-window modes they were missing entirely).
 * Multiplier to the full-screen sizes: cards take no more than [SHARE] of the tile width on the left. If the text gets
 * smaller than [MIN_SCALE] that way (narrow 2:1 tile), the cards take the full tile width at the top and bottom.
 */
object CarTileFit {
    const val SHARE = 0.55f
    const val MIN_SCALE = 0.6f

    /** [tileW] - tile width, [cardW] - the widest card, [gap] - spacing, both at multiplier 1. (multiplier, narrow) */
    fun scale(tileW: Int, cardW: Int, gap: Int): Pair<Float, Boolean> {
        if (tileW <= 0 || cardW <= 0) return 1f to false
        val side = minOf(1f, tileW * SHARE / cardW)
        if (side >= MIN_SCALE) return side to false
        return minOf(1f, tileW.toFloat() / (cardW + 2 * gap)) to true
    }
}

/** Configuration numbers for the app: size in dp, density. */
object CarConfigMath {
    const val MIN_DPI = 80
    const val MAX_DPI = 640

    /**
     * Base for the "Map scale" steps, constant. Not the desktop display density: that grows with its height
     * (200 at 720 so the keyboard does not split), and the step chosen by the user would drift.
     */
    const val BASE_DPI = 160

    /** Navigator surface dpi: BASE_DPI × map scale step. */
    fun dpi(scale: Float): Int =
        (BASE_DPI * (if (scale > 0f) scale else 1f)).roundToInt().coerceIn(MIN_DPI, MAX_DPI)

    fun dp(px: Int, dpi: Int): Int = if (px <= 0 || dpi <= 0) 0 else px * 160 / dpi

    /**
     * "Map scale" steps to window density: Smaller / Auto / Larger / Even larger (SettingsNav mockup: ×0.75 / ×1 /
     * ×1.25 / ×1.5 of "Auto"). The "Even larger" ceiling is BASE_DPI (160 dpi at 1280×720, the owner 04.11 on the stand),
     * "Auto" = 160 / 1.5 ≈ 107.
     */
    val STEPS = floatArrayOf(0.5f, 2f / 3f, 5f / 6f, 1f)
    const val AUTO_STEP = 1

    fun step(i: Int): Float = STEPS[i.coerceIn(0, STEPS.size - 1)]
}

/**
 * Navigators that read dpi ("Map scale") only at session start: the session is restarted when the step changes.
 * Yandex Navigator and Yandex Maps: stand 04.11, dpi 107 -> 160 -> 80 (Maps 107 -> 240 -> 80 -> 240) within one session
 * did not change the map, after a restart - they did.
 */
object CarScaleRestart {
    val PACKAGES = setOf("ru.yandex.yandexnavi", "ru.yandex.yandexmaps")
    fun needed(pkg: String?): Boolean = pkg != null && pkg in PACKAGES
}

/** Host or app refusal: show the navigator as a regular window. */
enum class CarAppRefusal { BIND, PERMISSION, NO_APP_INFO, API_LEVEL, HANDSHAKE, CREATE, FINISHED, DIED }

/** What we know about a Car App Library navigator. */
data class CarAppTarget(val pkg: String, val service: String, val versionCode: Long, val permission: String?)

/**
 * "Not supported" verdict per package and its versionCode: without it the window reconcile would rebind the app on
 * every pass. An app update (new versionCode) gives it another try.
 */
class CarAppVerdicts {
    private val refused = HashMap<String, Pair<Long, CarAppRefusal>>()

    @Synchronized fun refuse(t: CarAppTarget, why: CarAppRefusal) { refused[t.pkg] = t.versionCode to why }
    @Synchronized fun refusal(t: CarAppTarget): CarAppRefusal? = refused[t.pkg]?.takeIf { it.first == t.versionCode }?.second
    @Synchronized fun clear(pkg: String) { refused.remove(pkg) }
}

/** Picking the navigator service from the queryIntentServices answer (action CarAppService + category NAVIGATION). */
object CarAppPick {
    /** The first service of each package; our own package is skipped (we are the host, not the app). */
    fun targets(found: List<CarAppTarget>, ownPkg: String): Map<String, CarAppTarget> =
        found.filter { it.pkg != ownPkg }.groupBy { it.pkg }.mapValues { it.value.first() }

    /** The API we speak to the app with: its latest, but no higher than ours; null - its min is higher than ours. */
    fun apiLevel(appMin: Int?, appLatest: Int?, hostLatest: Int): Int? {
        if (appMin != null && appMin > hostLatest) return null
        return minOf(appLatest ?: appMin ?: 1, hostLatest).coerceAtLeast(1)
    }
}

/** Car App Library Trip -> CarLife hints (the same table as for AA 0x8006). */
object CarTrip {
    // Distance.UNIT_*: Car App Library constants, duplicated to compute without its classes
    const val UNIT_METERS = 1
    const val UNIT_KILOMETERS = 2
    const val UNIT_KILOMETERS_P1 = 3
    const val UNIT_MILES = 4
    const val UNIT_MILES_P1 = 5
    const val UNIT_FEET = 6
    const val UNIT_YARDS = 7

    fun meters(value: Double, unit: Int): Int = when (unit) {
        UNIT_KILOMETERS, UNIT_KILOMETERS_P1 -> value * 1000
        UNIT_MILES, UNIT_MILES_P1 -> value * 1609.344
        UNIT_FEET -> value * 0.3048
        UNIT_YARDS -> value * 0.9144
        else -> value
    }.roundToInt()

    fun turnFor(type: Int): Int = when (type) {
        Maneuver.TYPE_DEPART -> AaMeta.T_START
        Maneuver.TYPE_KEEP_LEFT -> AaMeta.T_BRANCH_LEFT_STRAIGHT
        Maneuver.TYPE_KEEP_RIGHT -> AaMeta.T_BRANCH_RIGHT_STRAIGHT
        Maneuver.TYPE_TURN_SLIGHT_LEFT -> AaMeta.T_LEFT_FRONT
        Maneuver.TYPE_TURN_SLIGHT_RIGHT -> AaMeta.T_RIGHT_FRONT
        Maneuver.TYPE_TURN_NORMAL_LEFT -> AaMeta.T_LEFT
        Maneuver.TYPE_TURN_NORMAL_RIGHT -> AaMeta.T_RIGHT
        Maneuver.TYPE_TURN_SHARP_LEFT -> AaMeta.T_LEFT_BACK
        Maneuver.TYPE_TURN_SHARP_RIGHT -> AaMeta.T_RIGHT_BACK
        Maneuver.TYPE_U_TURN_LEFT, Maneuver.TYPE_U_TURN_RIGHT,
        Maneuver.TYPE_ON_RAMP_U_TURN_LEFT, Maneuver.TYPE_ON_RAMP_U_TURN_RIGHT -> AaMeta.T_BACK
        Maneuver.TYPE_ON_RAMP_SLIGHT_LEFT, Maneuver.TYPE_ON_RAMP_NORMAL_LEFT, Maneuver.TYPE_ON_RAMP_SHARP_LEFT -> AaMeta.T_LEFT_SIDE_IC
        Maneuver.TYPE_ON_RAMP_SLIGHT_RIGHT, Maneuver.TYPE_ON_RAMP_NORMAL_RIGHT, Maneuver.TYPE_ON_RAMP_SHARP_RIGHT -> AaMeta.T_RIGHT_SIDE_IC
        Maneuver.TYPE_OFF_RAMP_SLIGHT_LEFT, Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT -> AaMeta.T_LEFT_SIDE
        Maneuver.TYPE_OFF_RAMP_SLIGHT_RIGHT, Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT -> AaMeta.T_RIGHT_SIDE
        Maneuver.TYPE_FORK_LEFT -> AaMeta.T_BRANCH_LEFT
        Maneuver.TYPE_FORK_RIGHT -> AaMeta.T_BRANCH_RIGHT
        Maneuver.TYPE_MERGE_LEFT -> AaMeta.T_LEFT_SIDE_MAIN
        Maneuver.TYPE_MERGE_RIGHT -> AaMeta.T_RIGHT_SIDE_MAIN
        Maneuver.TYPE_ROUNDABOUT_ENTER_CW, Maneuver.TYPE_ROUNDABOUT_ENTER_CCW,
        Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW, Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW_WITH_ANGLE,
        Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW, Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW_WITH_ANGLE -> AaMeta.T_RING
        Maneuver.TYPE_ROUNDABOUT_EXIT_CW, Maneuver.TYPE_ROUNDABOUT_EXIT_CCW -> AaMeta.T_RING_OUT
        Maneuver.TYPE_FERRY_BOAT, Maneuver.TYPE_FERRY_TRAIN, Maneuver.TYPE_FERRY_BOAT_LEFT, Maneuver.TYPE_FERRY_BOAT_RIGHT,
        Maneuver.TYPE_FERRY_TRAIN_LEFT, Maneuver.TYPE_FERRY_TRAIN_RIGHT -> AaMeta.T_IN_FERRY
        Maneuver.TYPE_DESTINATION, Maneuver.TYPE_DESTINATION_STRAIGHT, Maneuver.TYPE_DESTINATION_LEFT,
        Maneuver.TYPE_DESTINATION_RIGHT -> AaMeta.T_DEST
        else -> AaMeta.T_FRONT
    }
}

/**
 * Touch in the navigator window -> the app's onClick / onScroll / onScale (h1216). A drag starts after [SLOP] px;
 * two fingers - pinch: onScale with the ratio of the finger distance to the previous event (like ScaleGestureDetector);
 * double tap - zoom in by [DOUBLE_TAP_ZOOM] at the tap point. A tap after a pinch does not count.
 */
class CarTouch(private val now: () -> Long = System::currentTimeMillis) {
    sealed interface Out
    data class Click(val x: Float, val y: Float) : Out
    data class Scroll(val dx: Float, val dy: Float) : Out
    data class Scale(val x: Float, val y: Float, val factor: Float) : Out

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var down = false
    /** The gesture had two fingers: there will be no tap. */
    private var pinched = false
    /** Distance between fingers at the previous pinch event; 0 - not set yet (fingers too close). */
    private var span = 0f
    private var lastTapAt = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    /** One finger (action as in MotionEvent: 0 DOWN, 1 UP, 2 MOVE, 3 CANCEL). */
    fun feed(action: Int, x: Float, y: Float): Out? = feed(action, 0, floatArrayOf(x), floatArrayOf(y))

    /** action as in MotionEvent (0/1/2/3, 5 POINTER_DOWN, 6 POINTER_UP), [index] - finger for 5/6, coordinates of all fingers. */
    fun feed(action: Int, index: Int, xs: FloatArray, ys: FloatArray): Out? {
        if (xs.isEmpty() || xs.size != ys.size) return null
        return when (action) {
            0 -> { anchor(xs[0], ys[0]); down = true; pinched = false; span = 0f; null }
            5 -> { if (down) { pinched = true; dragging = false; span = spanOf(xs, ys) }; null }
            2 -> when {
                !down -> null
                xs.size >= 2 -> { pinched = true; dragging = false; scale(xs, ys) }
                else -> one(xs[0], ys[0])
            }
            6 -> {
                if (down) {
                    // the finger that remains: the next MOVE must not jerk the map
                    val keep = if (xs.size >= 2 && index == 0) 1 else 0
                    anchor(xs[keep], ys[keep]); span = 0f
                }
                null
            }
            1 -> {
                val tap = down && !dragging && !pinched
                down = false; dragging = false
                if (tap) tap(xs[0], ys[0]) else null
            }
            3 -> { down = false; dragging = false; pinched = false; span = 0f; null }
            else -> null
        }
    }

    private fun anchor(x: Float, y: Float) { downX = x; downY = y; lastX = x; lastY = y; dragging = false }

    private fun one(x: Float, y: Float): Out? {
        if (!dragging && (kotlin.math.abs(x - downX) > SLOP || kotlin.math.abs(y - downY) > SLOP)) dragging = true
        return if (dragging) Scroll(lastX - x, lastY - y).also { lastX = x; lastY = y } else null
    }

    private fun scale(xs: FloatArray, ys: FloatArray): Out? {
        val s = spanOf(xs, ys)
        val prev = span
        span = s
        if (s <= 0f || prev <= 0f || s == prev) return null
        return Scale((xs[0] + xs[1]) / 2, (ys[0] + ys[1]) / 2, s / prev)
    }

    /** Distance between the first two fingers; closer than [MIN_SPAN] (the HU puts the second finger at the first one's point) - 0. */
    private fun spanOf(xs: FloatArray, ys: FloatArray): Float {
        if (xs.size < 2) return 0f
        val s = kotlin.math.hypot(xs[1] - xs[0], ys[1] - ys[0])
        return if (s >= MIN_SPAN) s else 0f
    }

    private fun tap(x: Float, y: Float): Out {
        val t = now()
        val double = lastTapAt > 0 && t - lastTapAt in 0..DOUBLE_TAP_MS &&
            kotlin.math.abs(x - lastTapX) <= DOUBLE_TAP_SLOP && kotlin.math.abs(y - lastTapY) <= DOUBLE_TAP_SLOP
        if (double) { lastTapAt = 0; return Scale(x, y, DOUBLE_TAP_ZOOM) }
        lastTapAt = t; lastTapX = x; lastTapY = y
        return Click(x, y)
    }

    companion object {
        const val SLOP = 12f
        const val MIN_SPAN = 20f
        const val DOUBLE_TAP_MS = 300L
        const val DOUBLE_TAP_SLOP = 60f
        /** Double tap is passed as a regular onScale ×2: any app understands it that way, no agreements about -1. */
        const val DOUBLE_TAP_ZOOM = 2f
    }
}
