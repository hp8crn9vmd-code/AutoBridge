package com.autobridge.app

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.Toast
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.aa.BridgeMode
import com.autobridge.app.dex.DexPrefs
import com.autobridge.app.dex.PhoneActivation
import com.autobridge.app.link.car.CarAutoStart
import com.autobridge.app.link.car.CarPairing
import com.autobridge.app.link.diag.NetProbe
import com.autobridge.app.ui.Actions
import com.autobridge.app.ui.AboutScreen
import com.autobridge.app.ui.DevScreen
import com.autobridge.app.ui.DiagScreen
import com.autobridge.app.ui.HomeScreen
import com.autobridge.app.ui.OnboardingScreen
import com.autobridge.app.ui.Screen
import com.autobridge.app.ui.SettingsScreen
import com.autobridge.app.ui.SettingsSection
import com.autobridge.app.ui.SettingsSectionScreen
import com.autobridge.app.ui.StepId
import com.autobridge.app.ui.UiPrefs
import com.autobridge.app.ui.Upgrade30Notice
import com.autobridge.app.ui.Upgrade40Notice
import com.autobridge.app.ui.UpgradeNotice
import com.autobridge.app.update.Updater

/**
 * The only activity: keeps the screen stack (home, settings, developer, onboarding) and accepts intent commands
 * (`--es cmd ...`). All work with services and USB is in ui.Actions, the screens are in the ui package.
 */
class MainActivity : Activity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppTheme.wrap(AppLocale.wrap(base)))
    }

    private lateinit var root: FrameLayout
    private val stack = ArrayList<Screen>()
    private val keys = ArrayList<String>()
    private var resumed = false
    private val handler = Handler(Looper.getMainLooper())

    private val refresh = object : Runnable {
        override fun run() {
            current()?.tick()
            handler.postDelayed(this, 500)
        }
    }

    private val permReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_PERMISSION) return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            AppLog.i("результат requestPermission: granted=$granted")
            if (granted) Actions.startBridge(this@MainActivity)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (AppTheme.medium) setTheme(R.style.Theme_Headswap_Medium)
        super.onCreate(savedInstanceState)
        AppLog.init(this)
        AaPrefs(this).migrateTo30()        // before the screens and the first connection (the same in BridgeService.onCreate)
        root = FrameLayout(this)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            }
            ins
        }
        setContentView(root)
        registerReceiver(permReceiver, IntentFilter(ACTION_PERMISSION), Context.RECEIVER_NOT_EXPORTED)
        AppLog.i("MainActivity.onCreate action=${intent?.action} SDK=${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL}")

        restoreScreens(savedInstanceState)
        val hadCmd = intent?.getStringExtra(EXTRA_CMD) != null
        val fromUsb = intent?.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED
        if (savedInstanceState == null && !hadCmd && !fromUsb) {
            val prefs = UiPrefs(this)
            // "Own launcher" exists since Android 13: below that the window about it is not needed, set the flag at once
            if (!BridgeMode.desktopSupported(Build.VERSION.SDK_INT)) prefs.v40NoticeShown = true
            when (UpgradeNotice.onLaunch(prefs.onboardingDone, prefs.v30NoticeShown, prefs.a11yNoticeShown, prefs.v40NoticeShown)) {
                UpgradeNotice.Launch.ONBOARDING -> {
                    showOnboarding()
                    prefs.a11yNoticeShown = true         // a newcomer learns everything from onboarding, they do not need the windows
                    prefs.v30NoticeShown = true
                    prefs.v40NoticeShown = true
                }
                UpgradeNotice.Launch.NOTICE_30 -> {
                    prefs.v30NoticeShown = true          // one showing is enough, even if swiped away
                    Upgrade30Notice.show(this)
                }
                UpgradeNotice.Launch.NOTICE -> {
                    prefs.a11yNoticeShown = true         // one showing is enough, even if swiped away
                    UpgradeNotice.show(this)
                }
                UpgradeNotice.Launch.NOTICE_40 -> {
                    prefs.v40NoticeShown = true          // one showing is enough, even if swiped away
                    Upgrade40Notice.show(this)
                }
                UpgradeNotice.Launch.NONE -> {}
            }
        }
        handleIntent(intent, "старт activity")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppLog.i("MainActivity.onNewIntent action=${intent.action}")
        handleIntent(intent, "новый intent")
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        current()?.onShow()
        handler.post(refresh)
        Updater.maybeCheck(this)
        applyHideFromRecents()
        PhoneActivation.maybeAutoReactivate(this)
        CarAutoStart.onOpen(this)
    }

    /** The home-screen card in "Recents" per the setting (issue #285); the launcher task on the head unit is excluded by the manifest. */
    fun applyHideFromRecents() {
        // the toggle on the "Mode" screen in both modes (the owner 30.11: relevant for AA too)
        val hide = DexPrefs(this).hideFromRecents
        getSystemService(ActivityManager::class.java).appTasks
            .firstOrNull { it.taskInfo?.taskId == taskId }
            ?.setExcludeFromRecents(hide)
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(refresh)
        current()?.onHide()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_SCREENS, keys)
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(permReceiver)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (current()?.onBack() == true) return
        if (stack.size > 1) back() else super.onBackPressed()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        current()?.onPermissionResult()
        if (requestCode == REQ_LOCAL_NETWORK) AppLog.i("ACCESS_LOCAL_NETWORK: ${NetProbe.localNetworkGranted(this)}")
        if (requestCode == REQ_PHONE_STATE) {
            AppLog.i("звонки: READ_PHONE_STATE ${if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) "выдано" else "отказано"}")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CarPairing.REQ_CAR_PAIR) {
            CarPairing.onResult(this, resultCode, data)
            current()?.onActivityResultDone()
        }
        if (requestCode == REQ_WALLPAPER) {
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null) return
            val app = applicationContext
            // texts before the thread: only the activity has the app language, applicationContext has the system one
            val done = getString(R.string.l_wallpaper_set)
            val failed = getString(R.string.l_wallpaper_failed)
            Thread({
                val ok = com.autobridge.app.launcher.WallpaperImport.run(app, uri)
                handler.post {
                    if (ok) com.autobridge.app.launcher.LauncherModel.setCustomWallpaper(app)
                    Toast.makeText(app, if (ok) done else failed, Toast.LENGTH_SHORT).show()
                }
            }, "headswap-wallpaper").start()
        }
    }

    /** Wireless debugging: the system ACCESS_LOCAL_NETWORK request (Android 17+). Onboarding with it comes in E4. */
    private fun requestLocalNetwork() {
        if (Build.VERSION.SDK_INT < 37) {
            AppLog.i("ACCESS_LOCAL_NETWORK: API ${Build.VERSION.SDK_INT}, разрешения нет, локальная сеть открыта")
            return
        }
        requestPermissions(arrayOf(android.Manifest.permission.ACCESS_LOCAL_NETWORK), REQ_LOCAL_NETWORK)
    }

    // --- navigation ---

    private fun current(): Screen? = stack.lastOrNull()

    private fun push(key: String, s: Screen) {
        if (resumed) current()?.onHide()
        stack.add(s)
        keys.add(key)
        root.removeAllViews()
        root.addView(s.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (resumed) s.onShow()
    }

    fun back() {
        if (stack.size <= 1) return
        if (resumed) current()?.onHide()
        stack.removeAt(stack.size - 1)
        keys.removeAt(keys.size - 1)
        val s = stack.last()
        root.removeAllViews()
        root.addView(s.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (resumed) s.onShow()
    }

    /** Collapse the stack to the home screen. */
    private fun toHome() {
        while (stack.size > 1) back()
        if (stack.isEmpty()) push("home", HomeScreen(this))
    }

    fun showSettings() = push("settings", SettingsScreen(this))

    fun showSettingsSection(s: SettingsSection) = push("settings:${s.key}", SettingsSectionScreen(this, s))

    fun showDev() = push("dev", DevScreen(this))

    fun showDiag() = push("diag", DiagScreen(this))

    fun showAbout() = push("about", AboutScreen(this))

    /** rerun = show all steps; checklist = straight to the readiness checklist. */
    fun showOnboarding(rerun: Boolean = false, checklist: Boolean = false, startAt: StepId? = null) {
        push(if (checklist) "checklist" else if (rerun) "onboarding_all" else "onboarding", OnboardingScreen(this, rerun, checklist, startAt))
    }

    private fun restoreScreens(saved: Bundle?) {
        push("home", HomeScreen(this))
        val savedKeys = saved?.getStringArrayList(STATE_SCREENS) ?: return
        for (k in savedKeys.drop(1)) {
            when (k) {
                "settings" -> showSettings()
                "dev" -> showDev()
                "diag" -> showDiag()
                "about" -> showAbout()
                "onboarding" -> showOnboarding()
                "onboarding_all" -> showOnboarding(rerun = true)
                "checklist" -> showOnboarding(checklist = true)
                else -> SettingsSection.byKey(k.removePrefix("settings:"))?.let { showSettingsSection(it) }     // the settings section after a theme/language change
            }
        }
    }

    // --- intent commands ---

    private fun handleIntent(intent: Intent?, reason: String) {
        val cmd = intent?.getStringExtra(EXTRA_CMD)
        if (intent != null && cmd != null) {
            intent.removeExtra(EXTRA_CMD)        // do not repeat the command when the activity is recreated
            // MainActivity is exported: in release another app must not drive debug commands; our own (the launcher) come from RELEASE_CMDS
            if (!BuildConfig.DEBUG && cmd !in RELEASE_CMDS) {
                AppLog.i("команда из intent отклонена (release): $cmd")
                return
            }
            AppLog.i("команда из intent: $cmd")
            when (cmd) {
                // local-network probe for wireless: UDP 7999 beacon, 8999 responder (--ei seconds N --es to <ip>)
                "net_probe" -> NetProbe.run(this, intent.getIntExtra("seconds", 20), intent.getStringExtra("to"))
                "net_perm" -> requestLocalNetwork()
                // the "Open the request on the phone" button of the AutoBridge Desktop launcher's "Phone" card
                "phone_card_perm" -> {
                    val ask = com.autobridge.app.launcher.PhoneController.PERMISSIONS.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                    if (ask.isNotEmpty()) requestPermissions(ask.toTypedArray(), REQ_PHONE_CARD)
                }
                // "Gallery" in the launcher desktop wallpaper: the system photo picker on the phone screen
                "wallpaper_pick" -> try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_WALLPAPER)
                } catch (e: Exception) {
                    AppLog.i("обои: выбор фото не открылся: ${e.javaClass.simpleName}")
                    Toast.makeText(this, R.string.l_wallpaper_failed, Toast.LENGTH_LONG).show()
                }
                // wireless auto-start without the car's Bluetooth: the same as ACL_CONNECTED / ACL_DISCONNECTED of the chosen car
                "car_auto" -> startForegroundService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACTION_WIFI_B_AUTO))
                "car_auto_off" -> startForegroundService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACTION_WIFI_B_AUTO_OFF))
                "mic_test" -> Actions.micTest(this)
                "transcode_test" -> Actions.transcodeTest(this, intent.getStringExtra("opts") ?: "")
                "screen_main" -> toHome()
                "screen_settings" -> {                         // --es section mode|appearance|video|sound|eq|wireless|updates
                    toHome()
                    showSettings()
                    SettingsSection.byKey(intent.getStringExtra("section"))?.let { showSettingsSection(it) }
                }
                "screen_dev" -> { toHome(); showDev() }
                "onboarding" -> {
                    toHome()
                    // --es step mode|devmode|activate|autostart|notif|... opens onboarding right at the given step
                    val step = StepId.values().firstOrNull { it.key == intent.getStringExtra("step") }
                    showOnboarding(rerun = true, startAt = step)
                }
                "checklist" -> { toHome(); showOnboarding(checklist = true) }
                "update_check" -> Updater.check(this, manual = true)      // check the GitHub release now, without waiting for the interval
                "a11y_notice" -> UpgradeNotice.show(this)      // the "Accessibility opt-out" window forced, the flag is left alone
                "v30_notice" -> Upgrade30Notice.show(this)     // the "Direct video passthrough" (3.0) window forced, the flag is left alone
                "v40_notice" -> Upgrade40Notice.show(this)     // the "Own launcher on the head unit" (4.0) window forced, the flag is left alone
                "car_host", "car_host_off" -> {                // our own Car App host for the navigator: on (default) / window
                    com.autobridge.app.carapp.CarAppHost.enabled = cmd == "car_host"
                    com.autobridge.app.launcher.EmbedHost.reproject()
                }
                "car_click" -> com.autobridge.app.carapp.CarAppHost.click(intent.getIntExtra("i", -1))
                "car_back" -> com.autobridge.app.carapp.CarAppHost.back()
                "car_navigate" -> com.autobridge.app.carapp.CarAppHost.newIntent(  // --es geo geo:54.7,20.5
                    Intent(com.autobridge.app.carapp.RouteIntent.ACTION_NAVIGATE, android.net.Uri.parse(intent.getStringExtra("geo") ?: "")))
                "car_scale" -> com.autobridge.app.carapp.CarAppHost.setScale(intent.getFloatExtra("v", 1f)) // navigator dpi × v
                "car_night" -> com.autobridge.app.carapp.CarAppHost.setNight(   // --es v yes|no|app
                    when (intent.getStringExtra("v")) { "yes" -> true; "no" -> false; else -> null })
                "car_dump" -> com.autobridge.app.carapp.CarAppHost.dumpTemplates = intent.getBooleanExtra("on", true)
                "theme" -> {                                   // --es mode system|light|medium|dark
                    AppTheme.set(this, intent.getStringExtra("mode") ?: AppTheme.SYSTEM)
                    recreate()
                }
                else -> AppLog.i("неизвестная команда '$cmd' (есть net_probe, net_perm, mic_test, transcode_test, car_auto, car_auto_off, a11y_notice, v30_notice, v40_notice)")
            }
            if (intent.hasExtra("scroll_y")) current()?.scrollTo(intent.getIntExtra("scroll_y", 0))     // debug: snapshots of the bottom of the screen
            return
        }
        if (intent?.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED) {
            val acc = accessoryFromIntent(intent)
            AppLog.i("== USB_ACCESSORY_ATTACHED, в intent: ${if (acc != null) describe(acc) else "аксессуара нет"}")
        }
        Actions.scan(this, reason)
    }

    @Suppress("DEPRECATION")
    private fun accessoryFromIntent(intent: Intent): UsbAccessory? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        else intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY)

    companion object {
        const val ACTION_PERMISSION = "com.autobridge.app.USB_PERMISSION"
        private const val REQ_LOCAL_NETWORK = 37
        private const val REQ_PHONE_STATE = 40      // 38 - the CDM dialog (CarPairing), 39 - BLUETOOTH_CONNECT

        /** adb shell am start -n com.autobridge.app/.MainActivity --es cmd aa_selftest */
        private const val REQ_WALLPAPER = 43        // 42 - PhoneActivationBlock
        const val EXTRA_CMD = "cmd"
        /** Commands the app sends itself (LauncherActions); the rest are debug/smoke only. */
        private val RELEASE_CMDS = setOf("phone_card_perm", "wallpaper_pick")
        /** Permissions of the launcher's "Phone" card; the same code as SettingsScreen.REQ_PHONE_CARD. */
        const val REQ_PHONE_CARD = 41
        private const val STATE_SCREENS = "screens"

        /** All accessory fields in one line. The serial without the accessory permission throws SecurityException. */
        fun describe(a: UsbAccessory): String {
            val serial = try { "\"${a.serial}\"" } catch (_: SecurityException) { "(нет разрешения)" }
            return "manufacturer=\"${a.manufacturer}\" model=\"${a.model}\" description=\"${a.description}\" " +
                "version=\"${a.version}\" uri=\"${a.uri}\" serial=$serial"
        }
    }
}
