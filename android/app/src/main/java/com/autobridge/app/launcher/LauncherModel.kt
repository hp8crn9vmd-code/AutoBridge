package com.autobridge.app.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autobridge.app.carapp.CarAppHost
import com.autobridge.app.carapp.CarConfigMath
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.autobridge.app.AppLog
import com.autobridge.app.desktop.DesktopAppCatalog
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** What is shown in the area to the right of the rail. The rail always stays: it is the way home. */
sealed interface Area {
    data object Home : Area
    data object AllApps : Area
    data object Picker : Area
    data object Settings : Area
    data object Calls : Area
    /** Media app list (player switcher on the music card). */
    data object Players : Area
    /** The navigator expanded over the whole area. */
    data object Navigator : Area
    /** A third-party app in a child window. */
    data class App(val ref: AppRef) : Area
}

/**
 * Launcher state lives in the process, not in the Activity: child windows and the app list survive
 * Activity recreation (rotation, HU configuration change).
 */
internal object LauncherModel {
    private lateinit var appCtx: Context
    private lateinit var prefs: LauncherPrefs
    private var ready = false
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "headswap-launcher-io").apply { isDaemon = true } }

    val context: Context get() = appCtx

    var area by mutableStateOf<Area>(Area.Home)
    var theme by mutableStateOf(ThemeChoice.DARK)
    var railSize by mutableStateOf(RailSize.NORMAL)
    /** Shared "Style" ([LauncherPrefs.railStyle]): side rail (bottom in portrait), home tiles and wallpaper. */
    var railStyle by mutableStateOf(RailStyle.SOLID)
    /** Desktop wallpaper ([LauncherPrefs.wallpaper]): drawn only in the "Glass" style ([WallpaperLayer]). */
    var wallpaper by mutableStateOf(WallpaperId.NONE)
    var wallpaperBlur by mutableIntStateOf(WallpaperLogic.BLUR_DEFAULT)
    var wallpaperDim by mutableIntStateOf(WallpaperLogic.DIM_DEFAULT)
    /** Version number of the custom photo: changes when the phone wrote a new file. */
    var wallpaperVer by mutableIntStateOf(0)
    var mapLeft by mutableStateOf(false)
    var animations by mutableStateOf(true)
    /** Phone charge in the status line ([LauncherPrefs.showBattery]). */
    var showBattery by mutableStateOf(true)
    /** "Hide numbers": no caller name in "Phone" and the call bar ([LauncherPrefs.hideCaller]). */
    var hideCaller by mutableStateOf(false)
    /** 12-hour clock ([LauncherPrefs.clock12h]). */
    var clock12h by mutableStateOf(false)
    /** Date "MM.DD" ([LauncherPrefs.dateMdy]). */
    var dateMdy by mutableStateOf(false)
    var autoplay by mutableStateOf(true)
    /** Phone "Notifications" on the HU screen (listener - [NotificationsRepo]). */
    var notifications by mutableStateOf(true)
    /** "Alice voice only" ([LauncherPrefs.aliceVoiceOnly]). */
    var aliceVoiceOnly by mutableStateOf(true)
    var localPlayer by mutableStateOf<String?>(null)
    var onlinePlayer by mutableStateOf<String?>(null)
    /** HU theme mode (CHANGE_MD_THEME, 0 day, 1 night, 2 auto); null - the HU has not sent it yet. Updated by [LauncherRoot]. */
    var huTheme by mutableStateOf<Int?>(null)
    /** The display where music was already started automatically: autostart once per desktop. */
    var autoplayedDisplay = -1
    /** Whether the palette is light now: the "Theme" choice and, for "Auto", the car's headlight mode. */
    val lightTheme: Boolean get() = ThemeChoice.light(theme, huTheme)
    /** Custom colors "View › Colors" ([ColorSet]): night ones for the dark palette, day ones for the light. */
    var nightColors by mutableStateOf(ColorSet.NIGHT)
    var dayColors by mutableStateOf(ColorSet.DAY)
    /** Garland along the bottom edge of the status line ([LauncherPrefs.garland], [GarlandUi]). */
    var garland by mutableStateOf(false)
    /** The selected festive preset ([LauncherPrefs.festivePreset]): replaces the "No wallpaper" tile in "Colors › Wallpaper". */
    var festivePreset by mutableStateOf(ColorPreset.NONE_ID)
    /** Festive wallpaper for the first tile; null - the regular "No wallpaper". */
    val festiveWallpaper: WallpaperId? get() = ColorPreset.ALL.firstOrNull { it.id == festivePreset }?.wallpaper
    /** On the "Colors" screen the day set is edited (otherwise the night one); while it is open the whole desktop shows that set. */
    var colorsEditDay by mutableStateOf(false)
    /** The "Colors" page is open (in landscape and portrait - a separate page of "View", ADR 0054). */
    private val colorsOpen: Boolean
        get() = area == Area.Settings && settingsPage == SettingsPage.COLORS
    /** Whether the on-screen palette is light: on "Colors" - the set being edited, otherwise [lightTheme]. */
    val shownLight: Boolean get() = if (colorsOpen) colorsEditDay else lightTheme
    val palette: LauncherPalette
        get() = shownLight.let { LauncherColors.palette(it, if (it) dayColors else nightColors) }
    /** Large home tile; small - [smallView]; layout - [homeLayout]. Applied via [tiles]. */
    var cardView by mutableStateOf(CardView.NAVIGATOR)
    var smallView by mutableStateOf(CardView.MUSIC)
    var homeLayout by mutableStateOf(HomeLayout.QUAD)
    /** The screen is vertical (h921): set by [LauncherRoot] from the spec. */
    var portrait by mutableStateOf(false)
    /** The left rail is hidden by a swipe on the HU screen ([com.autobridge.app.aa.RailSwipe]); not saved. Landscape only. */
    var railHidden by mutableStateOf(false)
    /** The layout the tiles live by: in portrait there is no 2:1 and 1:2 (the whole column is like "Right"), the saved [homeLayout] does not change. */
    val layout: HomeLayout get() = if (portrait) HomeLayout.QUAD else homeLayout
    /** What "Layers" cycle through and in what order ([LayerList]). */
    var layers by mutableStateOf(LayerList.DEFAULT)
    /** Package of the app tile's app ([CardView.APP]); YouTube by default. */
    var tileApp by mutableStateOf(FullscreenApp.YOUTUBE)
    /** Launch key of the tile's app from the catalog; null - not installed (or the catalog is still loading). */
    val tileAppKey: String? get() = catalog.firstOrNull { it.packageName == tileApp }?.key
    /** Whether the app is installed; while the catalog is not loaded - yes, so as not to reset the choice. Navigator - no: it has its own window. */
    fun installed(pkg: String): Boolean = pkg != navigatorPkg && (!catalogLoaded || catalog.any { it.packageName == pkg })
    /** Tiles with the rules applied. */
    val tiles: HomeTiles
        get() = HomeTilesLogic.normalize(HomeTiles(cardView, smallView, tileApp), layout, installed(tileApp))
    /** Where on screen the large and small tiles are (root): ⇄ at the seam and the "Layers" ribbon over live windows are placed by them. */
    var bigTileRect by mutableStateOf<Rect?>(null)
    var smallTileRect by mutableStateOf<Rect?>(null)
    /** The app tile on home: the app layer puts the app window there. */
    var appCardRect by mutableStateOf<Rect?>(null)
    /** The app choice (Picker) was opened from "Layers": the chosen one goes to the layers, not to the bottom row. */
    var pickerForLayers by mutableStateOf(false)
    /** Scroll of the "Screen" section: after choosing a layer we return to where "Layers" is. */
    var settingsHomeScroll = 0
    var apps by mutableStateOf<List<AppRef>>(emptyList())
    /** Edge the dock sits on (ADR 0118); changed in the phone's settings, applied at once. */
    var dockSide by mutableStateOf(DockSide.BOTTOM)
    /** "Two windows": map and app side by side (ADR 0101). */
    var split by mutableStateOf(false)
    fun toggleSplit() {
        split = !split; prefs.split = split
        com.autobridge.app.metrics.Metrics.summary?.splitToggled()
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.UI, "split", "on" to split, "area" to when (area) { is Area.App -> "App"; else -> area.toString() })
    }
    /** Listener for "apps" from the phone settings; SharedPreferences holds listeners weakly, hence here. */
    private var appsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    var savedNavigator by mutableStateOf<String?>(null)
    var musicPlayer by mutableStateOf<String?>(null)
    var lastOnlinePlayer by mutableStateOf<String?>(null)
    var lastLocalPlayer by mutableStateOf<String?>(null)
    var catalog by mutableStateOf<List<DesktopAppCatalog.Entry>>(emptyList())
    var catalogLoaded by mutableStateOf(false)
    var status by mutableStateOf(StatusInfo())
    /** Confirmation of removing an app from the list ("Remove?"). */
    var confirmRemove by mutableStateOf<AppRef?>(null)
    /** The area to the right of the rail and the navigation card - in Compose root coordinates. */
    var areaRect by mutableStateOf<Rect?>(null)
    var navCardRect by mutableStateOf<Rect?>(null)
    /** Bottom edge of the solid status line in root coordinates; null - no line on this screen (the notification overlay hangs from the top of the area). */
    var statusBottom by mutableStateOf<Float?>(null)
    /** What is taken by text on the status line (date and icons, clock in a narrow rail) - [left, right] in root coordinates; the notification strip goes around them. */
    var statusBusyX by mutableStateOf<List<ClosedFloatingPointRange<Float>>>(emptyList())
    /** "Hide status line" (For developers): no bar, notifications hang as a notch from the top edge ([NotificationsOverlay]). */
    var hideStatusBar by mutableStateOf(false)
    /** A hidden status line is on screen: where the strip would be, the notification notch hangs. */
    var statusSlot by mutableStateOf(false)

    /** Third-party launcher from DexPrefs.desktopComponent in a window above the navigation panel; null - our desktop. Driven by [ForeignActions]. */
    var foreign by mutableStateOf<AppRef?>(null)
    /** The Alice panel (voice button) over the desktop: on the left behind the rail, a dim under it. */
    var assistantOpen by mutableStateOf(false)
    /** The Alice panel is hidden (voice only): the child display lives, the layer is off screen, no dim. */
    var assistantHidden by mutableStateOf(false)
    /** The "Recents" overlay on screen. */
    var recentsOpen by mutableStateOf(false)
    /** Overlay apps; null - the list is still being requested. */
    var recents by mutableStateOf<List<AppRef>?>(null)
    /** Packages seen on the HU screen in this session, newest first ([ForeignDesktop.mergeHistory]). */
    var recentsHistory: List<String> = emptyList()
    /** The last choice from DexPrefs already parsed (empty string - not parsed yet, null - our desktop). */
    var foreignSeen: String? = ""
    /** Rollback mark [ForeignDesktop.brokenKey]: this launcher did not start on this HU screen. Not written to prefs. */
    var foreignBroken: String? = null
    /** The HU screen the history was collected for. */
    var foreignDisplay = -1

    /** "package/class" key of the app in the app window; null - never opened yet. */
    var appKey by mutableStateOf<String?>(null)
    /** The settings page to open the screen on (navigator choice on a tap on an empty card). */
    var settingsPage by mutableStateOf(SettingsPage.LOOK)
    /** The license (index in About.licenses) whose full text is open in "About"; null - the list. */
    var aboutLicense by mutableStateOf<Int?>(null)

    /** "Back" inside settings (see [BackNav.settingsStep]); false - no steps, leave the screen. */
    fun settingsBack(): Boolean {
        val (page, licenseOpen) = BackNav.settingsStep(settingsPage, aboutLicense != null) ?: return false
        settingsPage = page
        if (!licenseOpen) aboutLicense = null
        return true
    }
    /** HU display density: child windows live with the same. */
    var densityDpi = 160
    /** The "All apps" page is remembered between visits. */
    var allAppsPage = 0

    val launchDebounce = Debounce()
    val launchLock = LaunchLock()
    /** The app starting now: under "Launching <name>…". */
    var starting by mutableStateOf<String?>(null)

    fun init(ctx: Context) {
        if (ready) return
        appCtx = ctx.applicationContext
        prefs = LauncherPrefs(appCtx)
        theme = prefs.theme
        nightColors = prefs.nightColors
        dayColors = prefs.dayColors
        garland = prefs.garland
        festivePreset = prefs.festivePreset
        railSize = prefs.railSize
        railStyle = prefs.railStyle
        wallpaper = prefs.wallpaper
        wallpaperBlur = prefs.wallpaperBlur
        wallpaperDim = prefs.wallpaperDim
        wallpaperVer = prefs.wallpaperVer
        mapLeft = prefs.mapLeft
        animations = prefs.animations
        showBattery = prefs.showBattery
        hideCaller = prefs.hideCaller
        clock12h = prefs.clock12h
        dateMdy = prefs.dateMdy
        autoplay = prefs.autoplay
        notifications = prefs.notifications
        NotificationsRepo.setEnabled(notifications)
        aliceVoiceOnly = prefs.aliceVoiceOnly
        hideStatusBar = prefs.hideStatusBar
        localPlayer = prefs.localPlayer
        onlinePlayer = prefs.onlinePlayer
        cardView = prefs.cardView
        smallView = prefs.smallView
        homeLayout = prefs.homeLayout
        layers = prefs.layers
        tileApp = prefs.tileApp
        apps = prefs.apps
        dockSide = prefs.dockSide
        split = prefs.split
        if (appsListener == null) appsListener = prefs.listenApps({ apps = it }, { dockSide = it })
        savedNavigator = prefs.navigator
        musicPlayer = prefs.musicPlayer
        lastOnlinePlayer = prefs.lastOnlinePlayer
        lastLocalPlayer = prefs.lastLocalPlayer
        missedSeenMs = prefs.missedSeenMs
        EmbedHost.onGone = { LauncherActions.embedGone(it) }
        EmbedHost.onHandOff = { noPrewarm(it) }
        EmbedHost.onAssistantOpened = { LauncherActions.assistantOpened(it) }
        CarAppHost.scaleFor = { pkg -> CarConfigMath.step(prefs.mapScale(pkg)) }
        EmbedHost.mapScaleFor = { pkg -> prefs.mapScale(pkg) }
        CarAppHost.allowFor = { pkg -> prefs.navHints(pkg) && !NavigatorPick.noHints(pkg) }
        pendingResume = prefs.resumeArea to prefs.resumeAtMs
        ready = true
        reloadCatalog()
    }

    fun reloadCatalog() {
        io.execute {
            val pm = appCtx.packageManager
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val found = runCatching {
                // disabled components are not returned by the query anyway; ActivityInfo.enabled is the manifest value,
                // false for an activity-alias enabled at runtime (changed Telegram icon)
                pm.queryIntentActivities(query, 0).mapNotNull { info ->
                    val a = info.activityInfo ?: return@mapNotNull null
                    DesktopAppCatalog.Entry(a.packageName, a.name,
                        runCatching { info.loadLabel(pm).toString() }.getOrDefault(a.packageName),
                        enabled = a.applicationInfo.enabled, exported = a.exported)
                }
            }.getOrElse { AppLog.i("Launcher catalog: ${it.javaClass.simpleName}", false); emptyList() }
            val selected = DesktopAppCatalog.select(found, appCtx.packageName)
            main.post { catalog = selected; catalogLoaded = true; applyShadowNav(); applyResume(); schedulePrewarm() } // the selected navigator is known only with the catalog
        }
    }

    fun packageLabel(pkg: String): String =
        runCatching { appCtx.packageManager.getApplicationLabel(appCtx.packageManager.getApplicationInfo(pkg, 0)).toString() }
            .getOrDefault(pkg)


    private fun drawableToImage(drawable: android.graphics.drawable.Drawable): ImageBitmap {
        val size = 144
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bmp))
        return bmp.asImageBitmap()
    }

    fun label(ref: AppRef): String? = catalog.firstOrNull { it.packageName == ref.pkg && it.className == ref.cls }?.label

    /** The user list without apps removed from the system. */
    val visibleApps: List<AppRef>
        get() = if (!catalogLoaded) apps else apps.filter { label(it) != null }

    fun addApp(ref: AppRef) { apps = AppList.add(apps, ref).also { prefs.apps = it } }
    fun removeApp(ref: AppRef) { apps = AppList.remove(apps, ref).also { prefs.apps = it } }

    fun chooseTheme(value: ThemeChoice) { theme = value; prefs.theme = value }
    /** A "Colors" slider is moving: state only, no write; the write is [saveColors] on release. */
    fun editColors(set: ColorSet) { if (colorsEditDay) dayColors = set else nightColors = set }
    fun saveColors() { prefs.nightColors = nightColors; prefs.dayColors = dayColors }
    /** Tap on a "Preset": values into the editable set (night or day), write, garland per preset. */
    fun applyPreset(p: ColorPreset) {
        editColors(p.set(colorsEditDay)); saveColors()
        garland = p.garland; prefs.garland = p.garland
        val festive = if (p.garland) p.id else ColorPreset.NONE_ID
        festivePreset = festive; prefs.festivePreset = festive
        // a festive preset sets its wallpaper; "As before" removes festive ones, leaves AutoBridge, "Mountains" and the custom photo alone
        if (p.wallpaper != null) chooseWallpaper(p.wallpaper)
        else if (wallpaper == WallpaperId.TREE || wallpaper == WallpaperId.WINTER_ROAD) chooseWallpaper(WallpaperId.NONE)
    }
    fun chooseWallpaper(id: WallpaperId) { wallpaper = id; prefs.wallpaper = id }
    /** From the phone ([com.autobridge.app.MainActivity]) after writing the file: the launcher may not have started yet, prefs via its own instance. */
    fun setCustomWallpaper(ctx: Context) {
        val p = LauncherPrefs(ctx.applicationContext)
        val ver = p.wallpaperVer + 1
        p.wallpaperVer = ver; p.wallpaper = WallpaperId.CUSTOM
        wallpaperVer = ver; wallpaper = WallpaperId.CUSTOM
    }
    fun chooseMapLeft(left: Boolean) { mapLeft = left; prefs.mapLeft = left }
    /** From "For developers" on the phone: the launcher may not have started yet, so prefs via its own instance. */
    fun chooseHideStatusBar(ctx: Context, on: Boolean) { hideStatusBar = on; LauncherPrefs(ctx.applicationContext).hideStatusBar = on }
    fun chooseLocalPlayer(pkg: String?) { localPlayer = pkg; prefs.localPlayer = pkg }
    private val currentTiles: HomeTiles get() = HomeTiles(cardView, smallView, tileApp)
    private fun setTiles(t: HomeTiles) {
        cardView = t.big; prefs.cardView = t.big
        smallView = t.small; prefs.smallView = t.small
        if (t.app != tileApp) { tileApp = t.app; prefs.tileApp = t.app }
    }
    /** The "Layers" block in "Screen" settings: what the button cycles, in order. */
    fun addLayer(l: Layer) { layers = LayerList.add(layers, l).also { prefs.layers = it } }
    /** ⇄: swap the tiles (only in two tiles). */
    fun swapTiles() = setTiles(HomeTilesLogic.swap(currentTiles, layout, installed(tileApp)))
    /** "Layout" in settings: four tiles with the map on the right/left or two tiles. */
    fun chooseHomeLayout(layout: HomeLayout, left: Boolean = mapLeft) {
        homeLayout = layout; prefs.homeLayout = layout
        if (layout == HomeLayout.QUAD) chooseMapLeft(left)
        setTiles(HomeTilesLogic.normalize(currentTiles, layout, installed(tileApp)))
    }

    /** "Hints on the cluster" per navigator (h800): on - car part / shadow AA, off - a window like on the phone. */
    private var navHintsRev by mutableIntStateOf(0)
    fun navHints(pkg: String): Boolean { navHintsRev; return prefs.navHints(pkg) }

    /** The shadow AA session (Google Maps hints) was removed together with Android Auto: do nothing. */
    private fun applyShadowNav() {}

    /** "Map scale" change - redraw the card (the steps themselves are in prefs, per package). */

    private var mapScaleRev by mutableIntStateOf(0)
    fun mapScale(pkg: String): Int { mapScaleRev; return prefs.mapScale(pkg) }
    /** The player highlighted on the chip: the selected one, and with "Phone player" - our own from the first slot. null - any session. */
    val selectedPlayer: String? get() = musicPlayer ?: localPlayer ?: lastLocalPlayer

    fun chooseMusicPlayer(pkg: String?) { musicPlayer = pkg; prefs.musicPlayer = pkg; noteOnlinePlayer(pkg) }
    /**
     * [pkg] was chosen or heard: an online player becomes the chip's second slot, our own - the first slot's icon.
     * Each slot's icon holds while the other slot's player is playing.
     */
    fun noteOnlinePlayer(pkg: String?) {
        val next = PlayerChip.lastOnline(lastOnlinePlayer, pkg)
        if (next != lastOnlinePlayer) { lastOnlinePlayer = next; prefs.lastOnlinePlayer = next }
        val local = PlayerChip.lastLocal(lastLocalPlayer, pkg?.takeIf { it != context.packageName })
        if (local != lastLocalPlayer) { lastLocalPlayer = local; prefs.lastLocalPlayer = local }
    }
    /** Missed calls not newer than this moment have been viewed: the counter resets after a tap on the card. */
    var missedSeenMs by mutableLongStateOf(0L)
        private set

    /** Installed known navigators (from the catalog of apps with a launcher entry). */
    val installedPackages: Set<String> get() = catalog.mapTo(HashSet()) { it.packageName }
    /** UI in Arabic or French (h1003): navigators - Google Maps and Waze, no Yandex Music. */
    val arabic: Boolean get() = com.autobridge.app.AppLocale.usesGlobalApps(appCtx)
    /** Chinese UI: navigators only Amap (it is also [arabic] - global for other services). */
    val chinese: Boolean get() = com.autobridge.app.AppLocale.usesChineseApps(appCtx)
    val onlinePlayers: List<String> get() = PlayerChip.online(arabic)
    val navigatorPkg: String? get() = NavigatorPick.effective(savedNavigator, installedPackages, arabic, chinese)
    val installedNavigators: List<String> get() = NavigatorPick.known(arabic, chinese).filter { it in installedPackages }

    /** The previous launcher screen for "Back"; empty after "Back" itself, so as not to go in circles. */
    var previous: Area? = null
        private set

    fun go(next: Area) {
        if (next != area) {
            AppLog.i("LAUNCHER экран: $area -> $next", false)
            val name = when (next) { is Area.App -> "App"; else -> next.toString() }
            com.autobridge.app.metrics.Metrics.summary?.screen(name)
            com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.UI, "screen", "to" to name, "pkg" to (next as? Area.App)?.ref?.pkg)
            previous = BackNav.remembered(area)
            if (ready) prefs.resumeArea = ResumeLogic.encode(next)
            navAt = android.os.SystemClock.uptimeMillis()
        }
        area = next
    }

    /** uptime of the last screen change, 0 - its drawing was already measured (ADR 0138). */
    @Volatile private var navAt = 0L

    /** The screen [shown] was drawn (LauncherRoot, the frame after it was composed): tap/go -> drawn. */
    fun navShown(shown: Area) {
        val at = navAt
        if (at == 0L || shown != area) return
        navAt = 0L
        val ms = android.os.SystemClock.uptimeMillis() - at
        val name = when (shown) { is Area.App -> "App"; else -> shown.toString() }
        com.autobridge.app.metrics.Metrics.summary?.nav(ms)
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.UI, "nav", "to" to name, "ms" to ms, "split" to split)
    }

    /** The last session's area, read once per process; consumed by the first catalog load. ADR 0131. */
    private var pendingResume: Pair<String?, Long>? = null

    /** The launcher left the car screen: the resume clock starts now. */
    fun noteLeftScreen() { if (ready) prefs.resumeAtMs = System.currentTimeMillis() }

    private fun applyResume() {
        val (saved, at) = pendingResume ?: return
        pendingResume = null
        if (area != Area.Home) return // the user already chose something
        val apps = catalog.mapTo(HashSet()) { "${it.packageName}/${it.className}" }
        val target = ResumeLogic.decide(saved, at, System.currentTimeMillis(), navigatorPkg, apps) ?: return
        AppLog.i("LAUNCHER возобновление: $target (перерыв ${(System.currentTimeMillis() - at) / 1000} с), ADR 0131", false)
        com.autobridge.app.metrics.Metrics.summary?.resumed()
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.UI, "resume", "to" to if (target is Area.App) "App" else target.toString(),
            "pkg" to (target as? Area.App)?.ref?.pkg, "gapS" to (System.currentTimeMillis() - at) / 1000)
        when (target) {
            is Area.App -> LauncherActions.openApp(target.ref)
            else -> go(target)
        }
    }
    // --- pre-launch of the dock apps (ADR 0140) ---

    /** The key the hidden app window holds while no app was opened by the user; null - none. */
    var prewarmKey by mutableStateOf<String?>(null)
    private var prewarmQueue = ArrayDeque<String>()
    /** Desktop session the pre-launch already ran for: once per connection, not on every catalog reload. */
    private var prewarmSession = -1

    /** [prewarmKey] for the window, only if it belongs to this connection: a key left from the previous one is ignored (ADR 0141). */
    fun currentPrewarmKey(): String? = prewarmKey?.takeIf { prewarmSession == com.autobridge.app.dex.DexState.displayId }

    private fun schedulePrewarm() {
        val session = com.autobridge.app.dex.DexState.displayId
        if (session <= 0 || session == prewarmSession || appKey != null) return
        prewarmSession = session
        prewarmKey = null // a key left from the previous connection must not open a window in this one's first seconds
        prewarmWaits = 0
        val dialer = LauncherActions.dialerRef()
        val dock = listOfNotNull(dialer) + GlassHomeLogic.homeApps(visibleApps, navigatorPkg, dialer?.pkg)
        prewarmQueue = ArrayDeque(PrewarmLogic.queue(dock, navigatorPkg, prefs.noPrewarm))
        if (prewarmQueue.isEmpty()) return
        AppLog.i("LAUNCHER предзапуск: ${prewarmQueue.size} прил. через ${PrewarmLogic.START_DELAY_MS} мс, ADR 0140", false)
        EmbedHost.onPrewarmed = { pkg, ok ->
            com.autobridge.app.metrics.Metrics.summary?.prewarmed(ok)
            AppLog.i("LAUNCHER предзапуск $pkg: ${if (ok) "на месте" else "без подтверждения"}", false)
            main.postDelayed({ prewarmNext() }, PrewarmLogic.GAP_MS)
        }
        main.postDelayed({ prewarmNext() }, PrewarmLogic.START_DELAY_MS)
    }

    private var prewarmWaits = 0

    private fun prewarmNext() {
        if (prewarmSession != com.autobridge.app.dex.DexState.displayId) return // the connection ended
        if (prewarmQueue.isEmpty()) return
        val mem = runCatching { com.autobridge.app.metrics.Metrics.memory() }.getOrNull()
        when (PrewarmLogic.next(appKey != null, mem?.second, mem?.first, com.autobridge.app.metrics.Metrics.linkWeak, prewarmWaits)) {
            PrewarmLogic.Next.WAIT -> {
                // the head unit is not reading (ADR 0141): starting apps now only adds load to a link that is already stuck
                if (prewarmWaits++ == 0) AppLog.i("LAUNCHER предзапуск ждёт: ГУ не читает", false)
                main.postDelayed({ prewarmNext() }, PrewarmLogic.WEAK_RETRY_MS)
            }
            PrewarmLogic.Next.STOP -> {
                AppLog.i("LAUNCHER предзапуск остановлен (приложение открыто, мало памяти: ${mem?.first} МБ, или ГУ долго не читает)", false)
                prewarmQueue.clear()
            }
            PrewarmLogic.Next.GO -> prewarmKey = prewarmQueue.removeFirst()
        }
    }

    /** An app handed its screen to another package (ADR 0137): never pre-launch it, its launch opens that app unseen. */
    fun noPrewarm(pkg: String) {
        if (!ready || pkg in prefs.noPrewarm) return
        prefs.noPrewarm = prefs.noPrewarm + pkg
        AppLog.i("LAUNCHER $pkg больше не предзапускается (передаёт экран другому приложению)", false)
    }

    fun home() { go(Area.Home); previous = null }

    /** "Back" from a launcher screen: to the previous screen if it was not home, otherwise home. */
    fun back() {
        val target = BackNav.target(area, previous)
        go(target)
        previous = null
    }

    fun now(): Long = SystemClock.uptimeMillis()

    // --- app icons ---

    private val icons = ConcurrentHashMap<String, ImageBitmap>()

    fun cachedIcon(ref: AppRef): ImageBitmap? = icons[ref.key]

    /** Not to be called from the UI thread: a package icon may load through another process. */
    fun loadIcon(ref: AppRef): ImageBitmap? {
        icons[ref.key]?.let { return it }
        val drawable = runCatching { appCtx.packageManager.getActivityIcon(ComponentName(ref.pkg, ref.cls)) }.getOrNull()
            ?: return null
        return drawableToImage(drawable).also { icons[ref.key] = it }
    }
}
