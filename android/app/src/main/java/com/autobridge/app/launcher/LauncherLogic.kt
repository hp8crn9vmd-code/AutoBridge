package com.autobridge.app.launcher

import kotlin.math.max

/** Pages instead of scrolling: no swipes or scrolling (touch on the HU arrives with a delay). */
object Pager {
    fun pageCount(total: Int, perPage: Int): Int =
        if (perPage <= 0 || total <= 0) 1 else (total + perPage - 1) / perPage

    fun clamp(page: Int, total: Int, perPage: Int): Int = page.coerceIn(0, pageCount(total, perPage) - 1)

    fun <T> slice(items: List<T>, page: Int, perPage: Int): List<T> {
        if (perPage <= 0) return emptyList()
        val from = clamp(page, items.size, perPage) * perPage
        return items.subList(from.coerceAtMost(items.size), (from + perPage).coerceAtMost(items.size))
    }
}

/** How many columns and rows fit into the area at the minimal cell size. */
object GridPlan {
    data class Plan(val cols: Int, val rows: Int) { val perPage: Int get() = cols * rows }

    fun of(availW: Int, availH: Int, minCellW: Int, minCellH: Int, gap: Int): Plan =
        Plan(max(1, (availW + gap) / (minCellW + gap)), max(1, (availH + gap) / (minCellH + gap)))
}

enum class Press { TAP, LONG }

/** Tap or long tap: measured by the time between DOWN and UP, not by a timer (on the HU UP arrives late). */
object PressLogic {
    const val LONG_MS = 600L
    const val DEBOUNCE_MS = 400L
    const val COLD_START_MS = 8000L
    /** Long "Home" - exit to the HU menu: a delayed tap from the HU (UP +200-500 ms) must not throw out of the desktop. */
    const val LONG_HU_EXIT_MS = 1000L

    fun classify(downMs: Long, upMs: Long, allowLong: Boolean, longMs: Long = LONG_MS): Press =
        if (allowLong && upMs - downMs >= longMs) Press.LONG else Press.TAP
}

/** Launch button debounce: a second tap closer than gapMs to the first is ignored. */
class Debounce(private val gapMs: Long = PressLogic.DEBOUNCE_MS) {
    private var last = Long.MIN_VALUE

    fun allow(now: Long): Boolean {
        if (last != Long.MIN_VALUE && now - last in 0 until gapMs) return false
        last = now
        return true
    }
}

/** App cold start: a repeat launch is blocked until it appears or timeoutMs passes. */
class LaunchLock(private val timeoutMs: Long = PressLogic.COLD_START_MS) {
    var key: String? = null
        private set
    private var since = 0L

    fun begin(key: String, now: Long) { this.key = key; since = now }
    fun finish() { key = null }
    fun isLocked(now: Long): Boolean {
        if (key == null) return false
        if (now - since >= timeoutMs) { key = null; return false }
        return true
    }
}

/** A user app in the launcher list: a component, not a package (a package may have several entries). */
data class AppRef(val pkg: String, val cls: String) {
    val key: String get() = "$pkg/$cls"

    companion object {
        fun parse(key: String): AppRef? {
            val i = key.indexOf('/')
            if (i <= 0 || i == key.length - 1) return null
            return AppRef(key.substring(0, i), key.substring(i + 1))
        }
    }
}

/**
 * Double "Back" in an app window - to home. Teams and others swallow Back on their first screen: the task stays
 * on top, and the rail has no "Home" (the owner 04.11). We cannot tell the first screen from an inner one, so a second
 * press within [WINDOW_MS] always goes home; the app stays in the background.
 */
object DoubleBack {
    const val WINDOW_MS = 1500L
    fun isDouble(prevAt: Long, now: Long): Boolean = prevAt > 0 && now - prevAt in 0..WINDOW_MS
}

/** A persistent app list: order matters, no duplicates. */
object AppList {
    fun encode(list: List<AppRef>): String = list.joinToString("\n") { it.key }
    /** No more than four apps on the car screen: the dock also has "Phone" and "Maps" (ADR 0101); they are chosen in the phone settings ("Apps in the car"). */
    const val MAX = 4

    fun decode(raw: String?): List<AppRef> =
        raw.orEmpty().split('\n').mapNotNull { AppRef.parse(it.trim()) }.distinct().take(MAX)

    fun add(list: List<AppRef>, ref: AppRef): List<AppRef> = if (ref in list || list.size >= MAX) list else list + ref

    /** The list is full: "+" is not shown on the car screen, new ones are not checked in settings. */
    fun full(list: List<AppRef>): Boolean = list.size >= MAX

    /** Reordering in the list (arrows in the phone settings); out of bounds - no change. */
    fun move(list: List<AppRef>, ref: AppRef, delta: Int): List<AppRef> {
        val i = list.indexOf(ref)
        val j = i + delta
        if (i < 0 || j !in list.indices) return list
        return list.toMutableList().apply { add(j, removeAt(i)) }
    }
    fun remove(list: List<AppRef>, ref: AppRef): List<AppRef> = list - ref
    /** Home bottom row = the first n apps of the list. */
    fun quick(list: List<AppRef>, n: Int): List<AppRef> = list.take(n)
}

/**
 * App screen lists from the catalog of installed apps (order and our package filter are already done by DesktopAppCatalog).
 * "All apps" - the whole catalog, the choice for the bottom row - the catalog without favorites.
 */
object CatalogLists {
    fun all(catalog: List<AppRef>): List<AppRef> = catalog.distinct()
    fun pickable(catalog: List<AppRef>, favorites: List<AppRef>): List<AppRef> = catalog.distinct().filter { it !in favorites }
}

/** Default navigator choice and validation of the saved one. */
object NavigatorPick {
    const val YANDEX_NAVI = "ru.yandex.yandexnavi"
    const val YANDEX_MAPS = "ru.yandex.yandexmaps"
    const val GOOGLE_MAPS = "com.google.android.apps.maps"
    const val DGIS = "ru.dublgis.dgismobile"
    const val WAZE = "com.waze"
    /** Amap (高德地图), the phone version; idea from the TNTfish/headswap fork. */
    const val AMAP = "com.autonavi.minimap"
    /** Amap Auto (高德地图车机版), the head-unit version; installed on the phone separately from [AMAP]. */
    const val AMAP_AUTO = "com.autonavi.amapauto"
    val KNOWN = listOf(YANDEX_NAVI, YANDEX_MAPS, DGIS,
        GOOGLE_MAPS, WAZE, "app.organicmaps")
    /** Arabic and French UI (h1003): only Google Maps and Waze, Yandex and 2GIS are neither offered nor default. */
    val KNOWN_AR = listOf(GOOGLE_MAPS, WAZE)
    /** Chinese UI: only Amap and Amap Auto, Google and Waze do not work in China (the owner 16.11). */
    val KNOWN_ZH = listOf(AMAP, AMAP_AUTO)

    /** "Navigator" section tiles in display order, two per row; more than four do not fit into five settings rows. */
    val TILES = listOf(YANDEX_NAVI, DGIS, YANDEX_MAPS, GOOGLE_MAPS)

    /** [chinese] - Chinese UI, which is also global ([arabic] is then true too, but [chinese] decides). */
    fun known(arabic: Boolean, chinese: Boolean = false): List<String> = when {
        chinese -> KNOWN_ZH
        arabic -> KNOWN_AR
        else -> KNOWN
    }
    fun tiles(arabic: Boolean, chinese: Boolean = false): List<String> = if (arabic || chinese) known(arabic, chinese) else TILES

    /** The car part only with a Yandex Plus subscription (Maps has the same NavigationCarAppService as Navigator). */
    fun needsPlus(pkg: String?): Boolean = pkg == YANDEX_NAVI || pkg == YANDEX_MAPS

    /**
     * "Hints on the cluster" default (h800, ADR 0028). On - the car part on our own Car App host or shadow AA;
     * off - the navigator as a window, like on the phone. Off for everyone by default (the owner 05.11): the window works without Plus and without AA.
     */
    @Suppress("UNUSED_PARAMETER")
    fun hintsDefault(pkg: String): Boolean = false

    /**
     * No cluster hints at all - window only (h1003, stand 09.11). Waze: does not allow our own Car App host (HostValidator
     * with the gearhead signature list, TEMPLATE_RENDERER counts only on AAOS), and with shadow AA the phone Waze switches
     * to "on the car screen" mode - a maneuver list without a map, and sends no maneuvers to AA (the AA navigator is Google Maps).
     * Amap and Amap Auto: they have no Car App car part, without the toggle our Car App host does not even try them.
     */
    fun noHints(pkg: String?): Boolean = pkg == WAZE || pkg == AMAP || pkg == AMAP_AUTO

    /**
     * Shadow AA is needed only by Google Maps with hints on: it does not allow our own Car App host, and AA gives maneuvers
     * only to its own navigator. Yandex and 2GIS send hints via our host, for them shadow AA only knocks on 5277
     * (h1041: 39 timeouts in 10 minutes). No navigator selected - not kept.
     */
    fun shadowWanted(metaNavi: Boolean, navPkg: String?, hints: (String) -> Boolean): Boolean =
        metaNavi && navPkg == GOOGLE_MAPS && hints(navPkg)

    fun defaultFor(installed: Set<String>, arabic: Boolean = false, chinese: Boolean = false): String? =
        known(arabic, chinese).firstOrNull { it in installed }

    /**
     * The saved one while it is installed (in Arabic - only from [KNOWN_AR], in Chinese - from [KNOWN_ZH]); otherwise the default.
     * null - nothing to choose.
     */
    fun effective(saved: String?, installed: Set<String>, arabic: Boolean = false, chinese: Boolean = false): String? =
        saved?.takeIf { it in installed && (!(arabic || chinese) || it in known(arabic, chinese)) } ?: defaultFor(installed, arabic, chinese)
}

/** Child display taskState answers and decisions based on them (EmbedHost): what to do after Back and on a repeat show. */
object TaskCheck {
    const val UNKNOWN = -1
    const val NONE = 0
    const val BACKGROUND = 1
    const val TOP = 2
    /** The app remained the first task but is not visible: Back from the root did moveTaskToBack. */
    const val MOVED_TO_BACK = 3
    /** The app's task left its display and a visible task of another package is on top there (ADR 0137). */
    const val HANDED_OFF = 4
    /** A relaunch of the same app this soon after its open finished continues that open instead of counting a new one. */
    const val REOPEN_MS = 1000L

    /** Pause before each task check after Back: 300, 700, 1100, 1500 ms from Back. */
    val BACK_CHECKS = longArrayOf(300, 400, 400, 400)
    /** Longer than this after Back touches are not blocked, even if the state is unknown: a black screen without clicks is worse than an extra touch. */
    const val BACK_BLOCK_MS = 1000L

    /** UNKNOWN: all checks unanswered (-1), assume the app left the root; the caller closes the layer, as on CLOSED. */
    enum class AfterBack { CLOSED, STAYED_MORE, STAYED, UNKNOWN_MORE, UNKNOWN }

    /** Result of the next check after Back; [last] - the check was the last one. */
    fun afterBack(state: Int, last: Boolean): AfterBack = when {
        state == NONE || state == BACKGROUND || state == MOVED_TO_BACK -> AfterBack.CLOSED
        state == TOP -> if (last) AfterBack.STAYED else AfterBack.STAYED_MORE
        last -> AfterBack.UNKNOWN
        else -> AfterBack.UNKNOWN_MORE
    }

    /** Touches do not go into the window during the first second after Back ([backAt] - uptime of Back, 0 - no Back). */
    fun blockedAfterBack(now: Long, backAt: Long): Boolean = backAt != 0L && now - backAt in 0 until BACK_BLOCK_MS

    /** The window was shown again: relaunch the app if it is not on top; -1 counts only after Back with an unknown result. */
    fun needsRelaunch(state: Int, stale: Boolean): Boolean =
        state == NONE || state == BACKGROUND || state == MOVED_TO_BACK || (state < 0 && stale)

    /** After our own launch the task needs this long to come up before a refresh may relaunch it (ADR 0139). */
    const val SETTLE_MS = 1500L

    /**
     * A refresh this soon after our own launch ([launchedAt], uptime) sees a task that is still coming up: background (1) or
     * not visible yet (3) is not a reason to launch again. "No task" (0) and unknown (-1) still relaunch, as does anything
     * after Back ([noBack] false): there the app may really have left.
     */
    fun settling(noBack: Boolean, launchedAt: Long, now: Long, state: Int): Boolean =
        noBack && launchedAt > 0L && now - launchedAt in 0 until SETTLE_MS && (state == BACKGROUND || state == MOVED_TO_BACK)

    /** The app disappeared from the display: "no task" after it had already been on top (before that it may simply not have appeared yet). */
    fun vanished(state: Int, seenTop: Boolean): Boolean = state == NONE && seenTop

    /**
     * [HANDED_OFF] counts as the app still on screen when the package on top ([top], the display's first task) is neither the
     * app itself nor the app the slot showed before it ([previous]): a leftover of that app is not a hand-off.
     */
    fun handedOff(top: String?, pkg: String, previous: String?): Boolean = top != null && top != pkg && top != previous

    /** The launch repeats an open of the same app ([sameKey]) that finished at [doneAt] (0 - none) less than [REOPEN_MS] ago. */
    fun continuesOpen(sameKey: Boolean, doneAt: Long, now: Long): Boolean = sameKey && doneAt > 0L && now - doneAt in 0 until REOPEN_MS
}

/**
 * "Back" on launcher screens (no "Home" button): to the previous launcher screen if it was not home, otherwise home.
 * The same rail button that opened the screen (logo, gear) also goes back when pressed again.
 */
object BackNav {
    /** Launcher screens one can go Back to; embedded apps and home are not remembered. */
    fun isScreen(area: Area): Boolean =
        area == Area.AllApps || area == Area.Picker || area == Area.Settings || area == Area.Calls || area == Area.Players

    /** What to remember as "previous" when leaving [from]. */
    fun remembered(from: Area): Area? = from.takeIf(::isScreen)

    /** Where Back leads from screen [current]; [previous] - the remembered previous screen. */
    fun target(current: Area, previous: Area?): Area = previous?.takeIf { isScreen(it) && it != current } ?: Area.Home

    /**
     * A "Back" step inside settings: license text -> license list -> "System". The result is the page and whether the text is open;
     * null - no steps inside settings, "Back" leaves the settings screen.
     */
    fun settingsStep(page: SettingsPage, licenseOpen: Boolean): Pair<SettingsPage, Boolean>? = when {
        page == SettingsPage.COLORS -> SettingsPage.LOOK to false
        page != SettingsPage.ABOUT -> null
        licenseOpen -> SettingsPage.ABOUT to false
        else -> SettingsPage.SYSTEM to false
    }

    /** Gray "Back" - only on home: nowhere to go. */
    fun enabled(current: Area): Boolean = current != Area.Home
}

/**
 * The player pill over a full-screen navigator (ADR 0063, mockup "Player over navigator"): when it is visible and where it sits
 * horizontally. Sizes are px of the 1280x720 mockup ([k] converts to screen px).
 */
object NavPlayerPlate {
    enum class Look { HIDDEN, FULL }

    /**
     * How many times the pill is larger than the 340x72 mockup: on Vezel x1 is small, x2.5 huge (the owner 24.11). x1.4 - width 476
     * exactly in the gap between the navigator's left and right panels on Vezel.
     */
    const val SCALE = 1.4f
    const val W = 476
    const val H = 101
    /** Bottom offset of the default place: to the right of the navigator's lower-left panel (the owner 24.11), the user drags it from there. */
    const val BOTTOM = 19

    /**
     * The place the pill was dragged to (long press and drag): fractions of the free travel along x and y, 0..1, so the place
     * survives a different screen size and rail width. Stored per navigator package: each has its own panels.
     */
    data class Pos(val fx: Float, val fy: Float) {
        fun save(): String = "$fx,$fy"
        companion object {
            fun restore(s: String?): Pos? {
                val p = s?.split(',')?.mapNotNull { it.toFloatOrNull() } ?: return null
                return if (p.size == 2) Pos(p[0].coerceIn(0f, 1f), p[1].coerceIn(0f, 1f)) else null
            }
        }
    }

    /** The pill's top-left corner in the area (screen px): the saved place [pos] or the default at the bottom in the gap. */
    fun origin(pos: Pos?, areaW: Int, areaH: Int, plateW: Int, plateH: Int, k: Float): Pair<Int, Int> {
        val roomX = (areaW - plateW).coerceAtLeast(0)
        val roomY = (areaH - plateH).coerceAtLeast(0)
        if (pos == null) return left(areaW, plateW, k).coerceAtMost(roomX) to (roomY - (BOTTOM * k).toInt()).coerceAtLeast(0)
        return (pos.fx * roomX).toInt() to (pos.fy * roomY).toInt()
    }

    /** The pill was released with its top-left corner at [x], [y] - fractions for [Pos], not beyond the area edge. */
    fun pos(x: Float, y: Float, areaW: Int, areaH: Int, plateW: Int, plateH: Int): Pos {
        val roomX = (areaW - plateW).coerceAtLeast(1)
        val roomY = (areaH - plateH).coerceAtLeast(1)
        return Pos((x / roomX).coerceIn(0f, 1f), (y / roomY).coerceIn(0f, 1f))
    }
    /** The navigators' lower-left panels (YN route, 2GIS, the Google Maps sheet) end ~515 px from the area edge. */
    const val LEFT_PANEL = 515
    /** The Google Maps right button column, "Report" and the 2GIS mini-map take ~145 px from the right edge. */
    const val RIGHT_PANEL = 145

    /** [carMenu] - a navigator on the Car App host shows not a route but a menu / list / search: the pill would cover them. */
    fun look(
        navArea: Boolean, navReady: Boolean, carMenu: Boolean, access: Boolean, hasSession: Boolean,
        ringing: Boolean, alice: Boolean,
    ): Look = if (!navArea || !navReady || carMenu || !access || !hasSession || ringing || alice) Look.HIDDEN else Look.FULL

    /**
     * Default place on the Car App host (h1503, the owner 27.11): on the left above the arrival card, whose top is [cardTop]
     * (null - no card, then in the lower-left corner), with the template gap [gap].
     */
    fun carOrigin(cardTop: Int?, areaH: Int, plateH: Int, gap: Int): Pair<Int, Int> =
        gap to ((cardTop ?: areaH) - gap - plateH).coerceAtLeast(0)

    /**
     * Left edge of a pill of width [plateW] from the start of an area of width [areaW] (screen px): centered in the gap between the left
     * and right navigator panels; if the gap is narrower than the pill - pressed to the right panel, not beyond the area start.
     */
    fun left(areaW: Int, plateW: Int, k: Float): Int {
        val from = (LEFT_PANEL * k).toInt()
        val to = areaW - (RIGHT_PANEL * k).toInt()
        return if (to - from >= plateW) from + (to - from - plateW) / 2 else (to - plateW).coerceAtLeast(0)
    }
}

/**
 * Full-screen YouTube in the app window takes the whole screen, the rail hides; exit via YouTube's own button.
 * YouTube only: an app that always hides the status bar (games) would be left without "Back" and "Home".
 * Doubt (request error, wrong screen, not ready) - the rail is visible.
 */
object FullscreenApp {
    const val YOUTUBE = "com.google.android.youtube"
    private val PACKAGES = setOf(YOUTUBE)
    /** Polling while YouTube is in the window. */
    const val POLL_MS = 500L
    /** Consecutive "full screen" answers needed to hide the rail. */
    const val HIDE_AFTER = 2
    /** After a window resize YouTube relayouts and may show its bars for a moment: "no" is not trusted for that long. */
    const val SETTLE_MS = 1500L

    fun watched(pkg: String?): Boolean = pkg in PACKAGES

    /** The "rail hidden" decision from childFullscreen answers (1 yes, 0 no, -1 unknown). */
    class Tracker {
        var hidden = false
            private set
        private var yes = 0
        private var resizedAt = Long.MIN_VALUE / 2

        fun reset() { hidden = false; yes = 0 }
        fun resized(now: Long) { resizedAt = now }

        fun update(state: Int, now: Long): Boolean {
            if (state == 1) {
                if (++yes >= HIDE_AFTER) hidden = true
            } else {
                yes = 0
                if (now - resizedAt >= SETTLE_MS) hidden = false
            }
            return hidden
        }
    }
}

/**
 * Player chip on the music card: two slots - the phone's own player (any active session) and the last online player
 * (Yandex Music, YouTube Music, VK Music - whichever was listened to last, otherwise the first installed). Other media apps -
 * long tap on the "note" (player list). In settings any phone player can be pinned to both slots (user complaints 09.11).
 */
object PlayerChip {
    const val YANDEX = "ru.yandex.music"
    const val YT_MUSIC = "com.google.android.apps.youtube.music"
    const val VK = "com.uma.musicvk"
    /** Online players of the second slot; the order is the default choice until anything was listened to. */
    val ONLINE = listOf(YANDEX, YT_MUSIC, VK)

    /** Online players for the UI language: in Arabic without Yandex Music (h1003). */
    fun online(arabic: Boolean): List<String> = if (arabic) ONLINE - YANDEX else ONLINE

    /** APP - any other player pinned in the second slot: label and icon are the app's own. */
    enum class Kind { PHONE, YANDEX, YT_MUSIC, VK, APP }
    data class Slot(val kind: Kind, val pkg: String?, val selected: Boolean)

    private fun kindOf(pkg: String): Kind = when (pkg) {
        YANDEX -> Kind.YANDEX
        YT_MUSIC -> Kind.YT_MUSIC
        VK -> Kind.VK
        else -> Kind.APP
    }

    /**
     * @param local the first slot from settings (own player); null - any active session
     * @param fixedOnline the second slot from settings; null - "Last"
     */
    fun slots(installed: Set<String>, chosen: String?, lastOnline: String?, local: String? = null, fixedOnline: String? = null,
              online: List<String> = ONLINE): List<Slot> =
        buildList {
            val hidden = ONLINE - online.toSet()
            val mine = local?.takeIf { it !in hidden }
            add(Slot(Kind.PHONE, mine, chosen == null || chosen in hidden || (mine != null && chosen == mine)))
            val second = onlineSlot(installed, lastOnline, fixedOnline, exclude = mine, online = online)
            if (second != null) add(Slot(kindOf(second), second, chosen == second))
        }

    /**
     * Package of the second slot: pinned in settings (any player), otherwise the last heard online one, otherwise the first
     * installed. [exclude] - the first slot's player: the second does not duplicate it. Online services outside [online] are not taken.
     */
    fun onlineSlot(installed: Set<String>, lastOnline: String?, fixedOnline: String?, exclude: String? = null,
                   online: List<String> = ONLINE): String? {
        val hidden = ONLINE - online.toSet()
        fun ok(pkg: String?) = pkg != null && pkg in installed && pkg != exclude && pkg !in hidden
        return fixedOnline?.takeIf(::ok) ?: lastOnline?.takeIf { ok(it) && it in online } ?: online.firstOrNull(::ok)
    }

    /** Players for the slots in settings: everything found on the phone plus installed online services, without duplicates. */
    fun allPlayers(found: List<String>, installed: Set<String>, online: List<String> = ONLINE): List<String> =
        (found + online.filter { it in installed }).distinct() - (ONLINE - online.toSet())

    /** The second slot list: online services first (its main purpose), then the other players. */
    fun secondSlotPlayers(players: List<String>, online: List<String> = ONLINE): List<String> =
        online.filter { it in players } + players.filter { it !in ONLINE }

    /** The last online player after [pkg] was chosen or heard: changes only if it is an online player. */
    fun lastOnline(previous: String?, pkg: String?): String? = pkg?.takeIf { it in ONLINE } ?: previous

    /** The last own player after [pkg] was chosen or heard: changes only if it is not an online player. */
    fun lastLocal(previous: String?, pkg: String?): String? = pkg?.takeIf { it !in ONLINE } ?: previous
}

/**
 * Settings screen grid: 5 rows over the full height, shared by the section column and the cards on the right - the edges match
 * (the owner's main requirement). A card spanning rows takes from top(start) to bottom(start + span - 1).
 */
object SettingsGrid {
    const val ROWS = 5
    /** Rows in portrait (h921): tabs at the top eat height, ~850 px remain - seven rows of ~110 (mockup: 116). */
    const val PORTRAIT_ROWS = 7
    fun top(row: Int, height: Int, gap: Int, rows: Int = ROWS): Int = Math.round(row * (height + gap).toDouble() / rows).toInt()
    fun bottom(row: Int, height: Int, gap: Int, rows: Int = ROWS): Int = top(row + 1, height, gap, rows) - gap
}

/** Network type label in the rail. Types are TelephonyManager.NETWORK_TYPE_* constants. */
object NetLabel {
    const val NONE = "нет"
    private const val NR = 20
    private const val LTE = 13
    private val G3 = setOf(3, 8, 9, 10, 15, 17)
    private val G2 = setOf(1, 2, 4, 7, 11, 16)

    fun cellular(type: Int?): String = when {
        type == NR -> "5G"
        type == LTE -> "4G"
        type in G3 -> "3G"
        type in G2 -> "2G"
        else -> "4G"
    }
}


/** Sections of the old launcher settings on the car screen; the screen is gone (ADR 0086), the values remain for logic and debugging. */
enum class SettingsPage { LOOK, NAVIGATOR, MUSIC, HOME, SYSTEM, ABOUT, COLORS }
