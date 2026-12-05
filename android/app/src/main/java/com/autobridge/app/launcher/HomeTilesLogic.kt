package com.autobridge.app.launcher

/**
 * What the home tile shows. Names are prefs values: "card_view" (large) and "small_view" (small).
 * [APP] - an app in the embedded window (which one - [HomeTiles.app]); before the "Layers" setting this was always YouTube,
 * the old value "YOUTUBE" is read as [APP].
 */
enum class CardView { NAVIGATOR, APP, MUSIC, CLOCK;
    companion object {
        fun restore(name: String?, default: CardView = NAVIGATOR): CardView =
            if (name == "YOUTUBE") APP else entries.firstOrNull { it.name == name } ?: default
    }
}

/** Home layout: four tiles or two at full height - 2:1 (large on the left) and 1:2 (large on the right). */
enum class HomeLayout { QUAD, WIDE_LEFT, WIDE_RIGHT;
    val two: Boolean get() = this != QUAD

    companion object {
        fun restore(name: String?): HomeLayout = entries.firstOrNull { it.name == name } ?: QUAD
    }
}

/** A layer - what can go into the large tile: a built-in view (navigator, music, clock) or any app. */
sealed interface Layer {
    data class View(val view: CardView) : Layer
    /** An app by package: the launch key comes from the catalog, so an activity change on update does not break the layer. */
    data class App(val pkg: String) : Layer
}

/**
 * What "Layers" cycle through (settings "Screen", the block under "Layout"): up to [MAX] layers in the user's order, at least one.
 * "+" opens the choice: first the removed built-in views, then installed apps (ADR 0030).
 */
object LayerList {
    const val MAX = 5
    /** Built-in views that can be layers (APP is any app, it is never a separate view). */
    val BUILTIN = listOf(CardView.NAVIGATOR, CardView.MUSIC, CardView.CLOCK)
    /** As before the setting: navigator, YouTube, music, clock. */
    val DEFAULT: List<Layer> =
        listOf(Layer.View(CardView.NAVIGATOR), Layer.App(FullscreenApp.YOUTUBE), Layer.View(CardView.MUSIC), Layer.View(CardView.CLOCK))
    private const val APP = "app:"

    fun decode(s: String?): List<Layer> {
        if (s == null) return DEFAULT
        val list = s.split('\n').mapNotNull { item ->
            when {
                item.startsWith(APP) -> item.removePrefix(APP).takeIf { it.isNotBlank() }?.let { Layer.App(it) }
                item == "YOUTUBE" -> Layer.App(FullscreenApp.YOUTUBE)
                else -> BUILTIN.firstOrNull { it.name == item }?.let { Layer.View(it) }
            }
        }.distinct().take(MAX)
        return list.ifEmpty { DEFAULT }
    }

    fun encode(list: List<Layer>): String = list.joinToString("\n") {
        when (it) {
            is Layer.View -> it.view.name
            is Layer.App -> APP + it.pkg
        }
    }

    /** Built-in views not in the list: they come first in the "+" choice. */
    fun freeBuiltins(list: List<Layer>): List<CardView> =
        if (list.size >= MAX) emptyList() else BUILTIN.filter { Layer.View(it) !in list }

    /** Apps for the "+" choice: without already chosen ones and without the navigator (its package lives in its own window). */
    fun pickableApps(installed: List<String>, list: List<Layer>, navigatorPkg: String?): List<String> =
        if (list.size >= MAX) emptyList()
        else installed.distinct().filter { pkg -> pkg != navigatorPkg && Layer.App(pkg) !in list }

    fun add(list: List<Layer>, l: Layer): List<Layer> = if (l in list || list.size >= MAX) list else list + l

    /** The last one cannot be removed: there would be nothing to cycle. */
    fun remove(list: List<Layer>, l: Layer): List<Layer> = if (list.size <= 1) list else list - l
}

/** Contents of the large and small tile; [app] - the app package of the [CardView.APP] tile. */
data class HomeTiles(val big: CardView, val small: CardView, val app: String = FullscreenApp.YOUTUBE)

/**
 * Home tile rules. "Layers" cycle the large tile and skip what is in the small one; ⇄ swaps the tiles.
 * In four tiles the small one is always music. There is one app window (slot EmbedHost.app), so only one app tile can be
 * on screen. An app is not placed if it is not on the phone ([appOk] / [installed] false).
 */
object HomeTilesLogic {
    fun normalize(t: HomeTiles, layout: HomeLayout, appOk: Boolean): HomeTiles {
        val big = t.big.takeIf { appOk || it != CardView.APP } ?: CardView.NAVIGATOR
        if (!layout.two) return HomeTiles(if (big == CardView.MUSIC) CardView.NAVIGATOR else big, CardView.MUSIC, t.app)
        var small = t.small.takeIf { appOk || it != CardView.APP } ?: CardView.MUSIC
        if (small == big) small = if (big == CardView.MUSIC) CardView.NAVIGATOR else CardView.MUSIC
        return HomeTiles(big, small, t.app)
    }

    /**
     * "Layers": the next one from [layers] (the user's order). Skips what is in the small tile (an app - if the small one is
     * an app tile: there is one window), uninstalled apps and music in four tiles. If the large one is not in the list -
     * the first suitable one takes its place.
     */
    fun nextBig(t: HomeTiles, layout: HomeLayout, installed: (String) -> Boolean, layers: List<Layer> = LayerList.DEFAULT): HomeTiles {
        val n = normalize(t, layout, installed(t.app))
        val current: Layer = if (n.big == CardView.APP) Layer.App(n.app) else Layer.View(n.big)
        val order = layers.filter { l ->
            l == current || when (l) {
                is Layer.View -> l.view != n.small && (layout.two || l.view != CardView.MUSIC)
                is Layer.App -> n.small != CardView.APP && installed(l.pkg)
            }
        }
        if (order.isEmpty()) return n
        val i = order.indexOf(current)
        return when (val next = if (i < 0) order[0] else order[(i + 1) % order.size]) {
            is Layer.View -> n.copy(big = next.view)
            is Layer.App -> n.copy(big = CardView.APP, app = next.pkg)
        }
    }

    fun swap(t: HomeTiles, layout: HomeLayout, appOk: Boolean): HomeTiles {
        val n = normalize(t, layout, appOk)
        return if (layout.two) n.copy(big = n.small, small = n.big) else n
    }
}
