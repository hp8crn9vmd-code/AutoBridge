package com.autobridge.app.carapp

import java.util.Locale
import kotlin.math.roundToInt

/*
 * What the launcher draws over the navigator map: a Car App Library template translated into simple values
 * (CarUiMapper). Here - only the model and pure rules, no Android types: computed in JVM tests.
 * Layout - as in AA, following the NavHost.dc.html mockup (approved by the owner 04.11).
 */

/** Press on a template element: goes to the app on the host thread. */
fun interface CarClick { fun send() }

/**
 * App icon. [key] - stable key for the image cache, [load] - fetch the image (android.graphics.Bitmap
 * at runtime; not called in tests). [standard] - standard host icon (CarIcon.TYPE_BACK etc.), 0 - custom.
 */
class CarImage(val key: String, val standard: Int, val tint: CarTint?, val load: () -> Any?)

/** CarColor: standard color type or custom (argb day/night). Drawn only in the "as in the app" style. */
data class CarTint(val type: Int, val color: Int, val colorDark: Int)

class CarAction(
    val title: String,
    val icon: CarImage?,
    /** Action.TYPE_*: 65538 APP_ICON, 65539 BACK, 65540 PAN, 1 - custom button. */
    val type: Int,
    val primary: Boolean,
    val enabled: Boolean,
    val background: CarTint?,
    val click: CarClick?,
)

class CarToggle(val checked: Boolean, val enabled: Boolean, val change: ((Boolean) -> Unit)?)

class CarRow(
    val title: String,
    /** Lines under the title, distance and time spans already substituted. */
    val texts: List<String>,
    val image: CarImage?,
    val toggle: CarToggle?,
    val browsable: Boolean,
    /** Map marker number (Row.numericDecoration), 0 - none. */
    val number: Int,
    val click: CarClick?,
)

class CarGridItem(val title: String, val text: String, val image: CarImage?, val loading: Boolean, val click: CarClick?)

class CarManeuver(
    /** Maneuver icon from the app itself (2GIS sends a 64×64 PNG); null - draw our own by [type]. */
    val icon: CarImage?,
    val type: Int,
    val distance: String,
    val road: String,
    val roundaboutExit: Int,
)

class CarEta(val arrival: String, val time: String, val distance: String, val timeColor: CarTint?)

sealed interface CarUi {
    /** Map with or without a route: maneuver top left, arrival bottom left, actions on the right. */
    class Nav(
        val maneuver: CarManeuver?,
        val eta: CarEta?,
        val loading: Boolean,
        /** Top row on the right - actions with icons. */
        val actions: List<CarAction>,
        /** "End": an action without an icon, drawn as a cross in the arrival card. */
        val end: CarAction?,
        val mapActions: List<CarAction>,
        val background: CarTint?,
    ) : CarUi

    /** Panel on the left over the map: place list, route options, place card / settings (Pane). */
    class Panel(
        val title: String,
        val back: CarAction?,
        val rows: List<CarRow>,
        val selected: Int,
        val select: ((Int) -> Unit)?,
        /** Buttons at the bottom of the panel: "Call", "Go" (primary - with accent). */
        val buttons: List<CarAction>,
        val actions: List<CarAction>,
        val mapActions: List<CarAction>,
        val loading: Boolean,
        val empty: String,
    ) : CarUi

    /** Grid over the whole window without a map. */
    /** [actions] - header buttons on the right (Yandex: search icon with an input field, "History"). */
    class Grid(val title: String, val back: CarAction?, val items: List<CarGridItem>, val loading: Boolean,
        val actions: List<CarAction> = emptyList()) : CarUi

    /** Full-window search: input line, history/suggestions as rows, HU keyboard. */
    class Search(
        val hint: String,
        val initial: String,
        val back: CarAction?,
        val rows: List<CarRow>,
        val showKeyboard: Boolean,
        val loading: Boolean,
        val changed: ((String) -> Unit)?,
        val submitted: ((String) -> Unit)?,
    ) : CarUi

    /** A template we do not draw: map without our elements, the name goes to the log. */
    class Unknown(val name: String) : CarUi
}

/** Units for labels; from the launcher resources (ru/en). */
class CarUnits(val m: String, val km: String, val ft: String, val mi: String, val yd: String, val min: String, val h: String)

object CarFormat {
    /**
     * Distance as the app intended: displayDistance in displayUnit (UNIT_KILOMETERS_P1 - with one digit after
     * the decimal point). The fraction uses a comma, as in 2GIS and the mockup ("4,3 km").
     */
    fun distance(value: Double, unit: Int, u: CarUnits): String {
        val (text, name) = when (unit) {
            CarTrip.UNIT_KILOMETERS -> whole(value) to u.km
            CarTrip.UNIT_KILOMETERS_P1 -> oneDecimal(value) to u.km
            CarTrip.UNIT_MILES -> whole(value) to u.mi
            CarTrip.UNIT_MILES_P1 -> oneDecimal(value) to u.mi
            CarTrip.UNIT_FEET -> whole(value) to u.ft
            CarTrip.UNIT_YARDS -> whole(value) to u.yd
            else -> whole(value) to u.m
        }
        return "$text $name"
    }

    private fun whole(v: Double) = v.roundToInt().toString()

    private fun oneDecimal(v: Double): String {
        val tenths = (v * 10).roundToInt()
        return if (tenths % 10 == 0) (tenths / 10).toString() else "${tenths / 10},${kotlin.math.abs(tenths % 10)}"
    }

    /** "10 min", "1 h 5 min", "2 h"; less than a minute - "1 min". Negative (unknown) - empty. */
    fun duration(seconds: Long, u: CarUnits): String {
        if (seconds < 0) return ""
        val minutes = ((seconds + 59) / 60).coerceAtLeast(1)
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0L -> "$m ${u.min}"
            m == 0L -> "$h ${u.h}"
            else -> "$h ${u.h} $m ${u.min}"
        }
    }

    /** Arrival time "HH:MM" (or "H:MM" in 12 h) in the time zone the app sent. */
    fun clock(epochMillis: Long, zoneOffsetSeconds: Int, twelveHour: Boolean = false): String {
        val local = Math.floorMod(epochMillis / 1000 + zoneOffsetSeconds, 86_400L)
        return com.autobridge.app.launcher.ClockFormat.format((local / 3600).toInt(), (local % 3600 / 60).toInt(), twelveHour)
    }
}

/** How to lay out NavigationTemplate actions (the same for any navigator). */
object CarActions {
    const val TYPE_CUSTOM = 1
    const val TYPE_APP_ICON = 65538
    const val TYPE_BACK = 65539
    const val TYPE_PAN = 65540

    /**
     * "End" - the last actionStrip action without an icon but with a label (2GIS: "Завершить"; Google Maps does the same
     * in AA). Drawn as a cross in the arrival card; the others - as circles top right.
     */
    fun <T> splitEnd(actions: List<T>, hasIcon: (T) -> Boolean, title: (T) -> String): Pair<List<T>, T?> {
        val end = actions.lastOrNull { !hasIcon(it) && title(it).isNotBlank() } ?: return actions to null
        return actions.filter { it !== end } to end
    }

    /** PAN (map dragging) is a gesture on the map for us, no button needed. */
    fun <T> visibleMapActions(actions: List<T>, type: (T) -> Int): List<T> = actions.filter { type(it) != TYPE_PAN }
}
