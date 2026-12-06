package com.autobridge.app.launcher

import android.app.ActivityOptions
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Display
import com.autobridge.app.AppLog
import com.autobridge.app.MainActivity
import com.autobridge.app.dex.DexState

/** Launcher button actions in one place: screen transitions, app launches, back. */
object LauncherActions {
    private val model get() = LauncherModel

    /** Logo on the rail: on home - "All apps", on any other screen (and in an open app) - home. */
    fun logo() { if (model.area == Area.Home) model.go(Area.AllApps) else home() }

    /** Home, the single point of return to the home screen. */
    fun home() { if (model.foreign != null) ForeignActions.home() else model.home() }
    /** Exit to the HU menu: long press on the logo and double "Home" on the knob (ADR 0048). */
    fun huDesktop() { com.autobridge.app.BridgeService.requestHuDesktop(model.context) }
    fun addLayer(l: Layer) {
        model.addLayer(l)
        model.pickerForLayers = false
        model.back()
    }
    /** Gear on the rail: settings; a second press - back. */
    fun openSettings() {
        if (model.area == Area.Settings) { model.back(); return }
        model.settingsPage = SettingsPage.LOOK
        model.aboutLicense = null
        model.go(Area.Settings)
    }


    /** "−"/"+" of the portrait bottom rail: a media volume step, like the two-finger gesture (the bridge logs it and moves STREAM_MUSIC). */
    fun adjustVolume(steps: Int) {
        val hook = com.autobridge.app.dex.DesktopKeys.adjustVolume
        if (hook == null) AppLog.i("LAUNCHER громкость ${if (steps > 0) "+" else ""}$steps: нет сессии рабочего стола", false)
        else hook(steps)
    }
    fun swapTiles() { model.swapTiles() }


    /** Dialer from the catalog: the system default, otherwise the first known one (ADR 0094). */
    fun dialerRef(): AppRef? {
        val pick = GlassHomeLogic.pickDialer(GlassHomeLogic.dialerPackage(model.context)) { p -> model.catalog.any { it.packageName == p } }
        return pick?.let { p -> model.catalog.firstOrNull { it.packageName == p } }?.let { AppRef(it.packageName, it.className) }
    }

    /** "Phone" in the dock: the dialer over the whole area, like any app. */
    fun openPhone() {
        val ref = dialerRef()
        if (ref == null) { AppLog.i("LAUNCHER «Телефон»: звонилка не найдена в каталоге", false); return }
        openApp(ref)
    }





    /** Choice in the Picker: the app goes to the bottom row of home, and we return there too. */
    fun addApp(ref: AppRef) {
        model.addApp(ref)
        home()
    }

    fun confirmRemove() {
        model.confirmRemove?.let { model.removeApp(it) }
        model.confirmRemove = null
    }

    /** 400 ms debounce and blocking a repeat tap while the app starts (up to 8 s). */
    fun openApp(ref: AppRef) {
        val now = model.now()
        if (!model.launchDebounce.allow(now) || model.launchLock.isLocked(now)) return
        // the navigator already lives in its own window: an app from the list with the same package expands it
        if (ref.pkg == model.navigatorPkg) { openNavigatorWindow(); return }
        // tap on an already open app: the screen does not change, so the task check is started by hand
        if (model.area == Area.App(ref)) { EmbedHost.refresh(EmbedHost.app); return }
        model.launchLock.begin(ref.key, now)
        model.starting = model.label(ref) ?: ref.pkg
        model.appKey = ref.key
        model.go(Area.App(ref))
    }


    /** Tap on the music card body: the player app full screen to the right of the rail. */
    fun openMusicApp() {
        openPlayerApp(MusicController.state.pkg ?: model.selectedPlayer ?: return)
    }

    /** Player app [pkg] full screen to the right of the rail (also when Play did not wake it in the background). Main thread. */
    fun openPlayerApp(pkg: String) {
        val entry = model.catalog.firstOrNull { it.packageName == pkg } ?: return
        openApp(AppRef(entry.packageName, entry.className))
    }

    fun openPlayers() { model.go(Area.Players) }

    /** "Yandex with Alice", then "Yandex Start" (old package name): the same order as in [com.autobridge.app.dex.PhoneAssistant]. */
    private val ALICE_PACKAGES = listOf("com.yandex.searchapp", "ru.yandex.searchplugin")
    private const val ALICE_CLASS = "ru.yandex.searchplugin.AssistantActivityAlias"

    private fun installed(pkg: String) = runCatching { model.context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess

    /**
     * The voice button's assistant: Yandex with Alice; without it - Gemini from the Google app (voice only, ADR 0035).
     * Neither - Alice (the window will show an error).
     */
    internal fun gemini(): Boolean = ALICE_PACKAGES.none(::installed) &&
        installed(com.autobridge.app.dex.EmbeddedDisplayPolicy.GEMINI_PACKAGE)

    /** "package/class" key of the assistant for the child window. */
    internal fun aliceKey(): String {
        if (gemini()) return com.autobridge.app.dex.EmbeddedDisplayPolicy.run { "$GEMINI_PACKAGE/$GEMINI_CLASS" }
        val pkg = ALICE_PACKAGES.firstOrNull(::installed) ?: ALICE_PACKAGES[0]
        return "$pkg/$ALICE_CLASS"
    }

    /** Voice button: the Alice panel on the left behind the rail; a second press closes it. Main thread. */
    fun toggleAssistant() {
        // Gemini removed entirely (ADR 0099): without Alice the voice button is voice input
        // Gemini removed entirely (ADR 0099, 0101): without Alice the voice button is voice input
        if (gemini()) { VoiceType.toggle(); return }
        if (VOICE_ONLY) { voiceOnly(); return }
        if (model.assistantOpen) closeAssistant("повторная кнопка голоса") else openAssistant()
    }

    /** "Alice voice only" (ADR 0034): a hidden display and a pill instead of the left panel. Gemini - always by voice. */
    private val VOICE_ONLY get() = model.aliceVoiceOnly || gemini()

    /**
     * Alice on a hidden child display: it is ALWAYS_UNLOCKED, and Yandex, which the assistant session relaunches as the full
     * app, does not hit the phone lock (on the phone screen it did, stand 07.11). The layer is off screen,
     * nothing is visible on the HU; voice goes via audio capture.
     * A second press - the panel anew: Yandex tasks are closed and launched as the first time. ASSIST over a live task
     * dragged it (singleTask) onto the locked phone screen, listening was reset, and moving it back
     * mid-transition left a ghost window on the phone in MIUI that swallowed gestures (stand 07.11).
     */
    private fun voiceOnly() {
        if (model.assistantOpen) {
            AppLog.i("ASSIST скрытая Алиса: повторное нажатие, панель заново", false)
            // closeAssistant clears the display on the worker thread, then sees the panel open again and restarts the slot
            closeAssistant("скрытая Алиса: повторное нажатие")
        }
        model.assistantHidden = true
        openAssistant()
        val gemini = gemini()
        AliceVoice.start(model.context, gemini)
        if (gemini) {
            // Gemini answers only with the phone screen on and only to the regular assistant session: a launch
            // by intent on the hidden display is blocked ("Main display is OFF", "Interaction blocked", stand 07.11)
            geminiAt = android.os.SystemClock.uptimeMillis()
            val ctx = model.context.applicationContext
            Thread({
                val assist = com.autobridge.app.dex.PhoneAssistant
                assist.closePhonePackage(ctx, "com.google.android.apps.maps")
                assist.closePhonePackage(ctx, assist.YOUTUBE_MUSIC)
            }, "assist-maps").start()
            val inject = com.autobridge.app.dex.DesktopKeys.injectKey
            AppLog.i("ASSIST Gemini: клавиша помощника${if (inject == null) " - нет шлюза ввода" else ""}", false)
            inject?.invoke(android.view.KeyEvent.KEYCODE_VOICE_ASSIST)
        }
        val main = hiddenHandler
        main.removeCallbacks(hiddenClose)
        main.postDelayed(hiddenClose, HIDDEN_MS)
        // the voice icon on the HU - for the duration of the question, not for the display's whole lifetime
        main.postDelayed({ if (model.assistantHidden) com.autobridge.app.dex.DesktopKeys.voiceStatus?.invoke(false) }, 10_000L)
    }

    /** The hidden Alice keeps the display this long after the last press, then releases it. */
    private const val HIDDEN_MS = 120_000L
    /** One Handler: removeCallbacks removes only its own messages, with a new Handler the timer was not reset (stand 07.11). */
    private val hiddenHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val hiddenClose = Runnable { closeAssistant("скрытая Алиса: время вышло") }

    /** Alice on the phone (via the voice button or by herself): her route from the phone screen goes to the navigator tile, the driver presses "Go". */
    fun startRouteCatcher(ctx: android.content.Context) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        com.autobridge.app.dex.PhoneAssistant.watchPhone(ctx, com.autobridge.app.carapp.RouteIntent::geoFor,
            onRoute = { t, geo -> main.post { if (VOICE_ONLY) routeFromAlice(t, geo) } },
            onMusic = { t -> main.post { musicFromGemini(t) } },
            claimNew = { android.os.SystemClock.uptimeMillis() - geminiAt <= GEMINI_MUSIC_MS || model.assistantOpen })
    }

    /** When Gemini was last called: YouTube Music is intercepted only right after a question. */
    private var geminiAt = 0L
    private const val GEMINI_MUSIC_MS = 60_000L
    private const val YANDEX_MUSIC = "ru.yandex.music"

    /**
     * Gemini opens YouTube Music on "play music": it does not know Yandex Music (stand 07.11). The task is closed,
     * its session paused and the selected AutoBridge player plays. The request (track, artist) is not carried over - the player continues.
     */
    private fun musicFromGemini(t: android.app.ActivityManager.RunningTaskInfo) {
        val ytm = com.autobridge.app.dex.PhoneAssistant.YOUTUBE_MUSIC
        // no player selected ("Phone player") - Yandex Music, if installed: the interception exists for its sake
        val player = model.musicPlayer ?: model.localPlayer ?: YANDEX_MUSIC.takeIf { installed(it) && !model.arabic }
        if (android.os.SystemClock.uptimeMillis() - geminiAt > GEMINI_MUSIC_MS || player == null || player == ytm) {
            AppLog.i("ASSIST YouTube Music не трогаем (Gemini не звали или плеер ${player ?: "не выбран"})", false)
            return
        }
        AppLog.i("ASSIST музыка от Gemini: YouTube Music -> $player", false)
        val ctx = model.context.applicationContext
        val taskId = t.taskId
        Thread({ com.autobridge.app.dex.PhoneAssistant.removeTask(taskId) }, "assist-music").start()
        MusicController.pausePackage(ctx, ytm)
        MusicController.playPackage(ctx, player)
        // YouTube Music may still start playback after its task is closed: finish it with a pause
        for (ms in longArrayOf(1500L, 4000L)) hiddenHandler.postDelayed({ MusicController.pausePackage(ctx, ytm) }, ms)
    }

    fun openAssistant() {
        if (model.assistantOpen) return
        AppLog.i("ASSIST панель открыта, экран=${model.area}", false)
        model.assistantOpen = true
        com.autobridge.app.dex.DesktopKeys.voiceStatus?.invoke(true)
    }

    /** Close the panel and release the child display; [why] - the reason for the log. */
    fun closeAssistant(why: String) {
        if (!model.assistantOpen) return
        AppLog.i("ASSIST панель закрыта: $why", false)
        model.assistantOpen = false
        model.assistantHidden = false
        AliceVoice.stop()
        hiddenHandler.removeCallbacks(hiddenClose)
        com.autobridge.app.dex.DesktopKeys.voiceStatus?.invoke(false)
        com.autobridge.app.dex.PhoneAssistant.stopWatch()
        val ctx = model.context.applicationContext
        // first close the panel's tasks, then release the display (otherwise Yandex moves under the launcher)
        Thread({
            com.autobridge.app.dex.PhoneAssistant.clearDisplay(ctx, EmbedHost.aliceDisplayId())
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                // opened again in time: we just closed the task - let the slot relaunch Alice
                if (!model.assistantOpen) EmbedHost.want(EmbedHost.alice, null, 0, 0) else EmbedHost.refresh(EmbedHost.alice)
            }
        }, "assist-close").start()
    }

    /**
     * Alice opened another app in her panel. A route (Navigator via yandexnavi://build_route_on_map) - as in AA:
     * the task is closed, the panel too, the navigator over the whole area and ACTION_NAVIGATE + geo: into its car part. A navigator
     * as a regular window - the task is moved into its window. Not a route - left in the panel. Main thread.
     */
    internal fun assistantOpened(t: android.app.ActivityManager.RunningTaskInfo) {
        if (!model.assistantOpen) return
        val pkg = t.topActivity?.packageName ?: return
        val data = t.baseIntent.dataString
        val geo = com.autobridge.app.carapp.RouteIntent.geoFor(data)
        if (geo == null && model.assistantHidden && pkg == model.navigatorPkg) {
            // "Open the navigator" brings up an empty Navigator task; the next build_route_on_map would go into it
            // (base MAIN, the catcher does not see the route, stand 07.11). Close it - the route will create a new task.
            AppLog.i("ASSIST скрытая Алиса открыла $pkg без маршрута: задачу закрываем", false)
            val id = t.taskId
            Thread({ com.autobridge.app.dex.PhoneAssistant.removeTask(id) }, "assist-navi").start()
            return
        }
        if (geo == null) { AppLog.i("ASSIST $pkg не маршрут ($data), остаётся в панели", false); return }
        routeFromAlice(t, geo)
    }

    private fun routeFromAlice(t: android.app.ActivityManager.RunningTaskInfo, geo: String) {
        val pkg = t.topActivity?.packageName ?: t.baseIntent.component?.packageName ?: return
        val navigate = android.content.Intent(com.autobridge.app.carapp.RouteIntent.ACTION_NAVIGATE, android.net.Uri.parse(geo))
        val nav = model.navigatorPkg
        val car = com.autobridge.app.carapp.CarAppHost.pkg?.takeIf { it == nav }
        AppLog.i("ASSIST маршрут от Алисы $geo -> ${car?.let { "машинная часть $it" } ?: "окно навигатора $nav"}", false)
        val taskId = t.taskId
        val ctx = model.context.applicationContext
        Thread({
            val assist = com.autobridge.app.dex.PhoneAssistant
            assist.removeTask(taskId)
            // navigator as a window (Google Maps): the route via its own intent into its window
            if (car == null && nav != null) assist.openRoute(ctx, nav, geo, EmbedHost.navDisplayId())
            // the same package as a window - its task is left alone, otherwise we would close the window itself
            if (car != null || nav != pkg) assist.closePhoneTasks(ctx, pkg)
        }, "assist-route").start()
        closeAssistant("маршрут -> навигатор")
        if (VOICE_ONLY) AliceVoice.route()
        if (model.navigatorPkg != null && model.area != Area.Navigator) model.go(Area.Navigator)
        if (car != null) com.autobridge.app.carapp.CarAppHost.newIntent(navigate)
    }

    /** HU MEDIA button: the player full screen; no player selected or installed - player choice. */
    fun openMusic() {
        val pkg = MusicController.state.pkg ?: model.selectedPlayer
        if (pkg == null || model.catalog.none { it.packageName == pkg }) openPlayers() else openMusicApp()
    }

    /** Session start with "Start music automatically": the active session plays, otherwise the selected or our own player. Main thread. */
    fun autoplay() {
        val display = DexState.displayId
        if (!model.autoplay || display < 0 || display == model.autoplayedDisplay) return
        model.autoplayedDisplay = display
        val st = MusicController.state
        val pkg = model.selectedPlayer
        AppLog.i("LAUNCHER автозапуск музыки: ${if (st.playing) "уже играет" else st.pkg ?: pkg ?: "плеера нет"}", false)
        if (st.playing) return
        if (st.hasSession) MusicController.playPause(model.context, null) else pkg?.let { MusicController.startPlayer(model.context, it) }
    }




    private fun rememberPlayer(pkg: String) {
        model.chooseMusicPlayer(pkg)
        // our own player from the list of all players becomes the chip's first slot; one pinned in the second slot stays there
        if (pkg !in PlayerChip.ONLINE && pkg != model.onlinePlayer) model.chooseLocalPlayer(pkg)
    }

    /**
     * The rail's navigation block and a tap on the card: the navigator over the whole area to the right of the rail. A second press when it is already
     * expanded full screen collapses it: to home, like the logo on a non-home screen ([logo]).
     */
    fun openNavigator() {
        if (!model.launchDebounce.allow(model.now())) return
        when {
            model.navigatorPkg == null -> openNavigatorChoice()
            model.area == Area.Navigator -> home()
            else -> openNavigatorWindow()
        }
    }

    /** The navigator over the whole area. A repeat tap when it is already expanded rechecks its task (it may have left after Back). */
    private fun openNavigatorWindow() {
        if (model.area == Area.Navigator) EmbedHost.refresh(EmbedHost.nav) else model.go(Area.Navigator)
    }

    fun openNavigatorChoice() {
        model.settingsPage = SettingsPage.NAVIGATOR
        model.aboutLicense = null
        model.go(Area.Settings)
    }

    /**
     * The rail's "Back" button: Back into the open window (if the app left the root - to home); from a launcher screen - to
     * the previous screen or home (in "About" first a step inside settings); nothing on home.
     */
    private var lastAppBackAt = 0L

    fun embeddedBack() {
        AppLog.i("LAUNCHER Назад на рейке: экран=${model.area}", false)
        // the Alice panel closes by itself, Back is not sent to Yandex
        if (model.assistantOpen && !model.assistantHidden) { closeAssistant("Назад"); return }
        when (model.area) {
            is Area.App -> {
                val now = android.os.SystemClock.uptimeMillis()
                if (DoubleBack.isDouble(lastAppBackAt, now)) {
                    lastAppBackAt = 0L
                    AppLog.i("LAUNCHER двойное Назад: на главный, приложение в фоне", false)
                    backClosed(EmbedHost.app)
                } else {
                    lastAppBackAt = now
                    EmbedHost.back(EmbedHost.app) { backClosed(EmbedHost.app) }
                }
            }
            Area.Navigator -> EmbedHost.back(EmbedHost.nav) { backClosed(EmbedHost.nav) }
            Area.Home -> Unit
            Area.Settings -> if (!model.settingsBack()) model.back()
            else -> model.back()
        }
    }

    /** Back took the app out of the root (no task on the display): if it is still on screen - to home. */
    private fun backClosed(slot: EmbedSlot) {
        val a = model.area
        val shown = (slot === EmbedHost.app && a is Area.App) || (slot === EmbedHost.nav && a == Area.Navigator)
        AppLog.i("LAUNCHER Back закрыл ${slot.name}, экран=$a${if (shown) ", возврат на главный" else ", экран уже другой"}", false)
        if (shown) { model.launchLock.finish(); model.starting = null; home() }
    }

    /** The slot reported that the app's task is gone (process killed, Back from the root, window lost): the layer is removed. */
    internal fun embedGone(slot: EmbedSlot) {
        if (slot === EmbedHost.alice) { closeAssistant("задача Алисы исчезла"); return }
        if (model.foreign != null) { if (slot === EmbedHost.app) ForeignActions.gone(); return }
        backClosed(slot)
    }

    /** HU hardware Back - the same as "Back" on the rail (in third-party launcher mode - the panel's ◀). */
    fun hardwareBack() {
        AppLog.i("LAUNCHER аппаратный Back: экран=${model.area}", false)
        if (model.foreign != null) { ForeignActions.press(ForeignDesktop.NavKey.BACK); return }
        embeddedBack()
    }
}
