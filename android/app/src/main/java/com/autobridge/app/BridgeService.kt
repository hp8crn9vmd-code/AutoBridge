package com.autobridge.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.DesktopNavHints
import com.autobridge.app.carapp.CarAppHost
import com.autobridge.app.aa.AaPrefs
import com.autobridge.app.aa.AaState
import com.autobridge.app.aa.BridgeHost
import com.autobridge.app.aa.BridgeMode
import com.autobridge.app.aa.CarPreset
import com.autobridge.app.aa.DesktopVideoSelection
import com.autobridge.app.aa.EqLive
import com.autobridge.app.aa.MetaRelay
import com.autobridge.app.aa.MicMode
import com.autobridge.app.aa.VideoGeometry
import com.autobridge.app.dex.DelegatedDesktopAccess
import com.autobridge.app.dex.DelegatedDexConnector
import com.autobridge.app.dex.DesktopAccess
import com.autobridge.app.dex.DesktopAudioCapture
import com.autobridge.app.dex.DesktopAudioState
import com.autobridge.app.dex.DesktopKeys
import com.autobridge.app.dex.DesktopMusicPlayback
import com.autobridge.app.dex.DexPrefs
import com.autobridge.app.dex.DexState
import com.autobridge.app.dex.PhoneAssistant
import com.autobridge.app.dex.UsbDetachPolicy
import com.autobridge.app.link.CarTransport
import com.autobridge.app.link.LinkSetupException
import com.autobridge.app.link.StreamTransport
import com.autobridge.app.link.Tcp6Listener
import com.autobridge.app.link.TransportCaps
import com.autobridge.app.link.bt.CarBtState
import com.autobridge.app.link.bt.CarlifeBtProbe
import com.autobridge.app.link.car.AutoOffDebounce
import com.autobridge.app.link.car.BT_HINT_MS
import com.autobridge.app.link.car.BtReconnectHint
import com.autobridge.app.link.car.CAR_NET_DELAY_MS
import com.autobridge.app.link.car.CAR_NET_TIMEOUT_MS
import com.autobridge.app.link.car.CarConnMode
import com.autobridge.app.link.car.CarMac
import com.autobridge.app.link.car.CarNetEvent
import com.autobridge.app.link.car.CarNetPolicy
import com.autobridge.app.link.car.CarNetState
import com.autobridge.app.link.car.CarNetwork
import com.autobridge.app.link.car.CarProfile
import com.autobridge.app.link.car.CarWifi
import com.autobridge.app.link.car.WlMode
import com.autobridge.app.link.car.WlModePrefs
import com.autobridge.app.link.car.WlPolicy
import com.autobridge.app.link.car.WlStage
import com.autobridge.app.link.diag.NetProbe
import com.autobridge.app.link.diag.WLog
import com.autobridge.app.link.wifi.HotspotBeacon
import com.autobridge.app.link.wifi.LanIface
import com.autobridge.app.ui.HeadswapNotification
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

/**
 * Foreground service (connectedDevice): holds the transport (USB accessory or debug TCP) and the session with the HU.
 * The AA side of the bridge (BridgeHost) lives for the lifetime of the service, not of one USB session: a USB drop closes
 * the CarLife session, AA stays alive for BridgeHost.GRACE_MS and is picked up by the next USB session.
 * All service state (session, host, stopRequested) is touched only by the main thread.
 */
class BridgeService : Service() {
    /** One-shot notifications: over-the-air waiting hints, USB -> air, desktop not activated. */
    private val notices by lazy { ServiceNotices(this, CHANNEL) }
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base))
    }

    private val main = Handler(Looper.getMainLooper())
    private var session: CarLifeSession? = null
    private var host: BridgeHost? = null
    private var stopRequested = false

    // --- AutoBridge Desktop mode (BridgeMode.DESKTOP); in Android Auto mode nothing below is used ---
    /** Mode of the current/last AA or desktop host and session: captured in startSession, not read from prefs on the fly. Main thread only. */
    private var hostMode = BridgeMode.ANDROID_AUTO
    private var sessionMode = BridgeMode.ANDROID_AUTO
    /** This service instance had a desktop session: onDestroy/finish clean up its global state even if the mode has changed since. */
    private var desktopUsed = false
    private var desktopAudioImpl: DesktopAudioCapture? = null
    private val desktopAudio: DesktopAudioCapture
        get() = desktopAudioImpl ?: DesktopAudioCapture(applicationContext).also { desktopAudioImpl = it }
    private var lastSessionWasUsb = false
    private var physicalUsbDetached = false
    /** ADR 0121: reopen the accessory after a USB session drop while the cable is still plugged in. */
    private val usbReopen = com.autobridge.app.link.UsbReopenPolicy { SystemClock.elapsedRealtime() }
    private val deskRecovery = DesktopRecovery(
        this, main,
        alive = { alive },
        stopRequested = { stopRequested },
        session = { session },
        host = { host },
        setHost = { host = it },
        createHost = { prefs, mode, density, previous, core ->
            createDesktopHost(prefs, mode, density, previous = previous, recoveredCore = core)
        },
    )

    /** debug tcp6: the listener waits for 6/6 (debug-tcp6 thread); Stop cancels it. */
    @Volatile private var pendingTcp6: Tcp6Listener? = null
    /** tcp6/wireless bring-up in progress (from start until 6/6 or failure); the service is not stopped meanwhile. Main thread only. */
    private var linkWaiting = false
    private val dongle = DongleLink(
        this, main,
        stopRequested = { stopRequested },
        clearStop = { stopRequested = false },
        hasSession = { session != null },
        failStart = { failStart() },
        startSession = { startSession(it) },
    )
    private val box = BoxLink(
        this, main,
        stopRequested = { stopRequested },
        clearStop = { stopRequested = false },
        hasSession = { session != null },
        cancelAutoOff = { cancelAutoOff() },
        failStart = { failStart() },
        startSession = { startSession(it) },
    )
    /** Wireless (beta, branch B) enabled by the user: after a drop, wait for the car again. Written by the main thread, also read by the connector. */
    @Volatile private var wifiBMode = false
    /**
     * Auto mode: the selected car is nearby over Bluetooth (ACL_CONNECTED); Wi-Fi waiting is kept while it is nearby.
     * Written by the main thread, read by status callbacks. Mirrored into CarLifeState.carAuto for the report.
     */
    @Volatile private var autoMode = false
        set(v) {
            field = v
            CarLifeState.carAuto = v
        }
    /** Waiting was started/taken over by auto mode: once the car leaves, it is not resumed. Main thread only. */
    private var autoStarted = false
    /** The USB session ended with the car nearby: after [USB_TO_AIR_MS] start waiting over the air. Main thread only. */
    private var usbToAirPending = false
    private val usbToAirTick = Runnable { usbToAir() }
    private val autoOff = AutoOffDebounce(AUTO_OFF_DEBOUNCE_MS) { SystemClock.elapsedRealtime() }
    private val autoOffTick = Runnable { if (autoOff.fire()) applyAutoOff() }
    /** The "connect the phone to the car's Wi-Fi" hint has already been shown (once per auto-mode round). */
    private var hintShown = false
    private val hintTick = Runnable { showWifiHint() }
    /** Joining the car's Wi-Fi (WifiNetworkSpecifier); created on first request: without a car network (and on USB) it does not exist at all. */
    private var carNetImpl: CarNetwork? = null
    private val carNet: CarNetwork
        get() = carNetImpl ?: CarNetwork(this) { CarLifeState.carNet = it.label }.also { carNetImpl = it }
    private val carNetBusy: Boolean
        get() = carNetImpl?.state.let { it == CarNetState.REQUESTING || it == CarNetState.AVAILABLE }
    /** Start of Wi-Fi waiting (auto or manual): [CAR_NET_DELAY_MS] is counted from it. Main thread only. */
    private var waitSince = 0L
    /** When the car was last connected (USB/air session, car network); 0 = never. Main thread only. */
    private var carSeenAt = 0L
    /** During this wait the selected car turned out to be connected over Bluetooth. Main thread only. */
    private var carBtNear = false
    /** 6/6 received, the session is about to start: the car network request is no longer needed. Main thread only. */
    private var sixReady = false
    /** The wait is deliberately aborted for a new beacon on the car network: the failure branch in startTcp6 is not giving up. Main thread only. */
    private var restartingForCarNet = false
    private val carNetTick = Runnable { requestCarNet() }
    /** Consecutive "no car network" failures in this wait: retry pause per [CarNetPolicy.retryMs]. */
    private var carNetFails = 0
    /** During this wait the HU sent TARGET_INFO over Bluetooth: Wi-Fi Direct, the car network is not needed. Main thread only. */
    private var p2pThisWait = false
    /** Wi-Fi Direct car (TARGET_INFO in this wait or in the profile): the car network is not requested, the Wi-Fi hint is not shown. */
    private val wifiDirectCar: Boolean
        get() = p2pThisWait || CarProfile(this).connMode == CarConnMode.BT_CARLIFE
    /** `car-skip` has already been logged in this wait. Main thread only. */
    private var carSkipLogged = false
    /** HU connections to RFCOMM `carlife` in this wait, and whether the "reconnect Bluetooth" hint was shown. Main thread only. */
    private var btAcceptsThisWait = 0
    private var btHintShown = false
    /** The "turn on Wi-Fi" notification is up (Wi-Fi Direct hit Wi-Fi being off). Main thread only. */
    private var wifiOffShown = false
    private val btHintTick = Runnable { checkBtHint() }
    private var wakeLock: PowerManager.WakeLock? = null
    private val audioDiag = AudioDiag()
    /** Branch A, diagnostics: listen on RFCOMM `carlife` while waiting for the car over Wi-Fi. Callbacks from the bt thread are posted to the main thread. */
    private val btProbe by lazy {
        CarlifeBtProbe(
            this,
            onAccept = { main.post { onBtAccept() } },
            onTargetInfo = { mac -> main.post { onBtTargetInfo(mac) } },
            onP2pBusy = { main.post { onP2pBusy() } },
            onWifi = { on -> main.post { onP2pWifi(on) } },
            onJoined = { main.post { if (wifiBMode && session == null && !stopRequested) CarLifeState.wlStage = WlStage.LINK } },
        )
    }
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "bridge-grace").also { it.isDaemon = true } }

    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == UsbManager.ACTION_USB_ACCESSORY_DETACHED) {
                AppLog.i("USB_ACCESSORY_DETACHED")
                if (sessionMode == BridgeMode.DESKTOP) {
                    // a stale message must not kill a new accessory or a wireless session: absence is checked against the list
                    observePhysicalUsbDetach("USB accessory detached broadcast")
                    return
                }
                // detaching the USB accessory does not affect a wireless session
                session?.takeIf { it.transportKind == TransportCaps.USB_AOA.kind }?.close("аксессуар отключён (broadcast)")
            }
        }
    }

    /** DESKTOP mode: USB stopped physically; the 8-second desktop grace and activation remain. */
    private fun observePhysicalUsbDetach(reason: String): Boolean {
        val present = runCatching { getSystemService(UsbManager::class.java).accessoryList.orEmpty().isNotEmpty() }.getOrNull()
        if (!UsbDetachPolicy.confirmedDetached(lastSessionWasUsb, present)) return false
        if (physicalUsbDetached) return true
        physicalUsbDetached = true
        usbReopen.reset()
        DesktopMusicPlayback.physicalDetach(this)
        deskRecovery.cancel()
        autoMode = false
        wifiBMode = false
        autoStarted = false
        usbToAirPending = false
        main.removeCallbacks(usbToAirTick)
        notices.cancelUsbToAir()
        cancelAutoOff()
        cancelHint()
        stopCarNet(CarNetEvent.STOP, "usb-detach")
        pendingTcp6?.abort()
        CarLifeState.wireless = null
        if (!box.on) CarLifeState.wlStage = WlStage.OFF
        btProbe.stop("USB отключён")
        AppLog.i("DESKTOP USB отключён: рабочий стол держу 8 с, активация остаётся ($reason)", false)
        val current = session
        if (current?.transportKind == TransportCaps.USB_AOA.kind) current.close("физически отключён USB")
        else if (host == null) finish()      // grace and host closing are handled by BridgeHost itself
        return true
    }

    /** The sticky battery broadcast, no receiver kept (ADR 0135). */
    private fun readBattery(): com.autobridge.app.metrics.Metrics.Battery? {
        val i = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED) ?: return null
        val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val temp = i.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1)
        val plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0
        val raw = runCatching { getSystemService(android.os.BatteryManager::class.java)
            .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrDefault(0)
        return com.autobridge.app.metrics.Metrics.Battery(if (level < 0) -1 else level * 100 / scale, if (temp < 0) -1.0 else temp / 10.0, plugged,
            com.autobridge.app.metrics.UxLogic.currentMa(raw, plugged))
    }

    /** Phone memory for the resource sample (ADR 0138): available MB and Android's low-memory flag. */
    private fun readMemory(): Pair<Long, Boolean>? = runCatching {
        val info = android.app.ActivityManager.MemoryInfo()
        getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
        info.availMem / (1024 * 1024) to info.lowMemory
    }.getOrNull()

    /**
     * AutoBridge exits Android recorded since the last call (crash, ANR, low memory…), oldest first; the last seen time is kept
     * in prefs so each exit is reported once (ADR 0138).
     */
    private fun readExits(): List<String> = runCatching {
        val prefs = getSharedPreferences("metrics", Context.MODE_PRIVATE)
        val since = prefs.getLong("exit_seen_ms", 0L)
        val list = getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 16)
            .filter { it.timestamp > since }
        if (list.isNotEmpty()) prefs.edit().putLong("exit_seen_ms", list.maxOf { it.timestamp }).apply()
        // the first call ever only sets the mark: old exits from before this version are not this session's news
        if (since == 0L) emptyList() else list.sortedBy { it.timestamp }.mapNotNull { com.autobridge.app.metrics.UxLogic.exitName(it.reason) }
    }.getOrDefault(emptyList())

    /** The phone in the hand during a car session: unlocks and screen-on time of the phone's own screen (ADR 0138). */
    private var phoneScreenOnAt = 0L
    private val phoneUseReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val summary = com.autobridge.app.metrics.Metrics.summary ?: return
            val now = SystemClock.elapsedRealtime()
            when (intent.action) {
                Intent.ACTION_USER_PRESENT -> {
                    summary.phoneUnlocked()
                    com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.UI, "phone-unlock")
                }
                Intent.ACTION_SCREEN_ON -> phoneScreenOnAt = now
                Intent.ACTION_SCREEN_OFF -> if (phoneScreenOnAt > 0) {
                    val s = (now - phoneScreenOnAt) / 1000
                    summary.phoneScreenOn(s)
                    com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.UI, "phone-screen", "onS" to s)
                    phoneScreenOnAt = 0L
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val name = com.autobridge.app.metrics.UxLogic.trimName(level)
        com.autobridge.app.metrics.Metrics.summary?.trim(name)
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.RES, "trim", "level" to name)
    }

    override fun onCreate() {
        super.onCreate()
        alive = true
        AppLog.init(this)
        com.autobridge.app.metrics.Metrics.battery = { readBattery() }
        com.autobridge.app.metrics.Metrics.memory = { readMemory() }
        com.autobridge.app.metrics.Metrics.exits = { readExits() }
        runCatching {
            registerReceiver(phoneUseReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            }, Context.RECEIVER_NOT_EXPORTED)
        }
        AaPrefs(this).migrateTo30()        // the app may have started from USB without opening (same in MainActivity.onCreate)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel_bridge), NotificationManager.IMPORTANCE_LOW))
        registerReceiver(detachReceiver, IntentFilter(UsbManager.ACTION_USB_ACCESSORY_DETACHED), Context.RECEIVER_EXPORTED)
        // audio not through AutoBridge: music paused while the assistant / navigator speaks in VR mode (ADR 0077)
        audioDiag.onSpeech = { on, nav -> host?.core?.onPhoneSpeech(on, nav) }
        com.autobridge.app.launcher.AliceVoice.onActive = { on -> host?.core?.assistantActive(on, "помощник рабочего стола") }
        audioDiag.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HU_DESKTOP) {
            // long "Home" in the launcher (h1061): the HU goes to its own menu (radio, USB stick); come back via the CarLife icon on the HU.
            // PAUSE/START from the HU is handled by the desktop bridge itself (onCarlifePause stops output).
            val s = session
            val accepted = !stopRequested && s != null
            AppLog.i("DESKTOP «Домой» долгое: меню ГУ, accepted=$accepted", true)
            if (accepted) s.goToDesktop()
            if (session == null && host == null && !linkWaiting && !dongle.on && !box.on) stopSelfResult(startId)
            return stickiness()
        }
        if (intent?.action == ACTION_DESKTOP_HOME) {
            // the command applies only to a live desktop session: a late click must not bring up the service and a new desktop
            val accepted = !stopRequested && session != null && host?.showDesktop() == true
            AppLog.i("DESKTOP home request accepted=$accepted", false)
            if (session == null && host == null && !linkWaiting && !dongle.on && !box.on) stopSelfResult(startId)
            return stickiness()
        }
        if (intent?.action == ACTION_LAUNCHER_DEBUG) {
            // launcher stand: screen, section, theme and map without taps and without the MainActivity window over the desktop
            com.autobridge.app.launcher.LauncherDebug.apply(this, intent)
            if (session == null && host == null && !linkWaiting && !dongle.on && !box.on) stopSelfResult(startId)
            return stickiness()
        }
        DexState.desktopSession = foregroundMode() == BridgeMode.DESKTOP
        // startForegroundService requires startForeground within 5 s, do it right away
        val n = HeadswapNotification.build(this, CHANNEL, NOTIF_ID)
        if (intent == null) {
            // process killed by the system (LMK in the middle of an over-the-air session, h610), Android restarted the service via START_STICKY
            try {
                startForegroundTyped(n)
            } catch (e: Exception) {
                AppLog.e("сервис: перезапуск системой, foreground не дали", e)
                WLog.ev(WLog.TRIGGER, "sticky-fail", "err" to e.javaClass.simpleName)
                stopSelf()
                return START_NOT_STICKY
            }
            onStickyRestart()
            return stickiness()
        }
        startForegroundTyped(n)
        command(intent)
        return stickiness()
    }

    /**
     * Wireless or auto mode is on: after the process is killed Android will restart the service ([onStickyRestart]).
     * ACL_CONNECTED itself will not come - the car's Bluetooth did not drop, and without this the air link did not come up until the next trip (h610).
     */
    private fun stickiness() =
        if ((wifiBMode || autoMode || (box.wanted && WlModePrefs(this).mode == WlMode.BOX)) && !stopRequested) START_STICKY else START_NOT_STICKY

    /**
     * Restart after the process was killed: state is lost; the selected car is nearby over Bluetooth - wait for it, as on
     * ACL_CONNECTED. BOX mode: the box is connected over Bluetooth - connect to it (via CarBtState).
     */
    private fun onStickyRestart() {
        AppLog.i("сервис: перезапущен системой после убийства процесса")
        val mac = CarProfile(this).btMac
        if (!BuildConfig.WIRELESS_BETA || mac == null) {
            WLog.ev(WLog.TRIGGER, "sticky-restart", "resume" to false, "why" to "no-car")
            finish()
            return
        }
        CarBtState.check(this, mac) { near ->
            WLog.ev(WLog.TRIGGER, "sticky-restart", "near" to near)
            if (session != null || wifiBMode || stopRequested || box.on) return@check      // a command arrived while we were checking (ACL, cable, Stop)
            if (near && WlModePrefs(this).mode == WlMode.BOX) {
                box.arm()
                box.start()
            } else if (near) onCarAuto() else if (host == null && !linkWaiting) finish()
        }
    }

    private fun command(intent: Intent?) {
        if (intent?.action == ACTION_STOP) {
            AppLog.i("сервис: стоп по команде")
            stopRequested = true
            if (sessionMode == BridgeMode.DESKTOP) {
                DesktopMusicPlayback.cancel("explicit Stop")
                deskRecovery.cancel()
            }
            wifiBMode = false
            autoMode = false      // until the next ACL_CONNECTED
            autoStarted = false
            cancelAutoOff()
            cancelHint()
            stopCarNet(CarNetEvent.STOP, "stop")
            CarLifeState.wireless = null
            CarLifeState.wlStage = WlStage.OFF
            btProbe.stop("стоп")
            pendingTcp6?.abort()
            dongle.stop("стоп")
            box.cancelRearm()      // until the next box ACL_CONNECTED or ACTION_BOX
            box.stop("стоп")
            val wl = WlModePrefs(this)
            if (wl.mode == WlMode.BOX) {
                // "Stop" holds until the next trip; Stop itself also counts as an ACL event, otherwise after a long session (the box drops BT) there is nothing to silence
                wl.boxMuted = true
                wl.boxSeenMs = System.currentTimeMillis()
            } else wl.carMuted = true      // otherwise every onResume with the car on BT would bring up waiting again (CarAutoStart.onOpen)
            val s = session
            if (s != null) {
                s.close("остановлено пользователем")        // onSessionClosed will see stopRequested: AA closes immediately
            } else {
                val h = host
                if (h != null) h.shutdown("стоп пользователем") else finish()
            }
            return
        }
        // auto start via the car's Bluetooth: handled before the session check; with a running session only the flag is needed
        if (intent?.action == ACTION_WIFI_B_AUTO) {
            onCarAuto()
            return
        }
        if (intent?.action == ACTION_WIFI_B_AUTO_OFF) {
            onCarAutoOff()
            return
        }
        if (intent?.action == ACTION_BOX_AUTO) {
            box.onAuto()
            return
        }
        if (session != null) {
            AppLog.i("сервис: сессия уже идёт, повторный старт игнорирую")
            val wanted = BridgeMode.effective(AaPrefs(this).bridgeMode, Build.VERSION.SDK_INT)
            if (wanted != sessionMode) AppLog.i("сервис: режим ${sessionMode.key} -> ${wanted.key}, применится к следующему подключению (текущая сессия не прерывается)")
            return
        }

        // debug build only: instead of the USB accessory, TCP to the HU emulator on the PC (adb reverse); in release port() is always null
        val dbgPort = DebugTransport.port(intent)
        if (dbgPort != null) {
            AppLog.i("сервис: debug-транспорт, подключаюсь к 127.0.0.1:$dbgPort")
            Thread({
                val pfd = DebugTransport.connect(dbgPort)
                main.post {
                    if (pfd == null) {
                        CarLifeState.status = "debug TCP: нет соединения"
                        failStart()
                    } else if (session != null) {
                        pfd.close()
                    } else {
                        startSession(StreamTransport.fromPfd(pfd, TransportCaps.TCP_DEBUG, "TCP 127.0.0.1:$dbgPort"))
                    }
                }
            }, "debug-tcp").start()
            return
        }

        // debug build only: wireless format, 6 TCP sockets on 127.0.0.1 (adb forward), the HU connects itself
        if (DebugTransport.tcp6(intent)) {
            startTcp6Debug(DebugTransport.tcp6Bind(intent))
            return
        }
        // wireless, branch B (phone hotspot + beacon): button in the beta build settings or debug entry
        if (intent?.action == ACTION_WIFI_B || DebugTransport.wifiB(intent)) {
            if (!BuildConfig.WIRELESS_BETA && !DebugTransport.wifiB(intent)) {
                AppLog.i("сервис: беспровод в этой сборке выключен")
                failStart()
                return
            }
            if (wifiBMode && linkWaiting && !stopRequested) {
                // repeated press, waiting already in progress: accept/TARGET_INFO counters are not reset (otherwise a false bt hint, h126)
                autoStarted = false
                WLog.ev(WLog.TRIGGER, "manual-mark", "why" to "waiting")
                return
            }
            wifiBMode = true
            autoStarted = false      // manual start: the car leaving over Bluetooth does not stop it
            stopRequested = false
            WlModePrefs(this).carMuted = false
            beginWait()
            startWifiB()
            btProbe.start()      // after WLog.begin in startWifiB: t= in WL bt lines counted from the start of the attempt
            return
        }
        // dongle: a stick in the HU's USB connects to the phone over Wi-Fi and carries the accessory stream over one TCP socket
        if (intent?.action == ACTION_DONGLE) {
            dongle.start()
            return
        }
        // box mode: the phone goes to the box itself (AA BT handshake → box Wi-Fi → :6733)
        if (intent?.action == ACTION_BOX) {
            box.arm()      // an explicit start clears "stopped by the user"
            WlModePrefs(this).boxMuted = false
            box.start()
            return
        }

        val usb = getSystemService(UsbManager::class.java)
        val acc = usb.accessoryList?.firstOrNull()
        if (acc == null) {
            AppLog.i("сервис: аксессуара нет, останавливаюсь")
            CarLifeState.status = "аксессуара нет"
            failStart()
            return
        }
        if (!usb.hasPermission(acc)) {
            AppLog.i("сервис: нет разрешения на аксессуар, останавливаюсь")
            CarLifeState.status = "нет разрешения на аксессуар"
            failStart()
            return
        }
        val pfd = try {
            usb.openAccessory(acc)
        } catch (e: Exception) {
            AppLog.e("openAccessory", e)
            null
        }
        if (pfd == null) {
            AppLog.i("сервис: openAccessory вернул null")
            CarLifeState.status = "openAccessory: ошибка"
            failStart()
            return
        }
        AppLog.i("сервис: аксессуар открыт: ${MainActivity.describe(acc)}")
        if (wifiBMode || pendingTcp6 != null) {
            // cable beats air: waiting for the car over Wi-Fi is cancelled; after the USB session it resumes only if
            // the car is nearby over Bluetooth and there is no cable (usbToAir)
            AppLog.i("сервис: кабель подключён, ожидание по Wi-Fi отменяю (USB побеждает)")
            WLog.ev(WLog.LINK, "usb-wins")
            wifiBMode = false
            autoStarted = false
            cancelHint()
            stopCarNet(CarNetEvent.USB_WINS, "usb")
            CarLifeState.wireless = null
            CarLifeState.wlStage = WlStage.OFF
            btProbe.stop("кабель")
            pendingTcp6?.abort()
        }
        startSession(StreamTransport.fromPfd(pfd, TransportCaps.USB_AOA, MainActivity.describe(acc)))
    }

    /** debug tcp6: listen on 6 ports on loopback, wait for the HU (pc-headunit --transport tcp6), then a normal session. */
    private fun startTcp6Debug(bind: String) = startTcp6("tcp6", bind, TCP6_WAIT_MS, beacon = null)

    /**
     * Branch B (phone hotspot): "CarlifeHost" beacon on 7999 and responder on 8999, 6 ports on 0.0.0.0, only
     * addresses from the subnets the beacon goes to are allowed. The user turns the hotspot on. Debug entry only for now (`--ez debug_wifi_b true`).
     */
    private fun startWifiB() {
        CarLifeState.wireless = waitingText("…")
        // the phone is already on the car network (WifiNetworkSpecifier): beacon and responder only there, sockets bound to that network
        val carIface = carNetImpl?.ifaceName
        val carNetwork = if (carIface != null) carNetImpl?.current else null
        CarLifeState.wlStage = if (carNetwork != null) WlStage.LINK else WlStage.WAIT
        val beacon = HotspotBeacon(
            ifaces = { LanIface.scan().let { all -> if (carNetwork != null) all.filter { it.name == carIface } else all } },
            bindNetwork = carNetwork,
            onIfaces = { list ->
                // a Wi-Fi Direct car does not need the hotspot, and when on it occupies Wi-Fi Direct (h214): do not ask to turn it on
                CarLifeState.wireless = if (list.isEmpty()) {
                    if (wifiDirectCar) waitingText("Wi-Fi Direct") else getString(R.string.wl_state_no_hotspot)
                }
                else waitingText(list.joinToString(", ") { it.name })
            },
        )
        startTcp6("wifi-b", "0.0.0.0", WIFI_B_WAIT_MS, beacon)
        if (linkWaiting) WLog.ev(WLog.LINK, "car-wifi", "carWifi" to if (CarWifi(this).isSet) "set" else "unset", "bound" to (carNetwork != null))
        if (autoMode && !hintShown && linkWaiting) {
            main.removeCallbacks(hintTick)
            main.postDelayed(hintTick, AUTO_HINT_MS)
        }
        if (linkWaiting) scheduleCarNet()
    }

    /** New Wi-Fi wait (auto or manual): reset the counters and the Bluetooth hint timer. */
    private fun beginWait() {
        waitSince = SystemClock.elapsedRealtime()
        carNetFails = 0
        carBtNear = false
        p2pThisWait = false
        carSkipLogged = false
        btAcceptsThisWait = 0
        btHintShown = false
        main.removeCallbacks(btHintTick)
        main.postDelayed(btHintTick, BT_HINT_MS)
    }

    private fun markCarSeen() {
        carSeenAt = SystemClock.elapsedRealtime()
    }

    private fun sinceCarMs(): Long? = if (carSeenAt == 0L) null else SystemClock.elapsedRealtime() - carSeenAt

    /**
     * Car network request: [CAR_NET_DELAY_MS] after the wait starts (if the network is set), or immediately if the car was just
     * connected ([CarNetPolicy.delayMs]). Not needed for a Wi-Fi Direct car.
     */
    private fun scheduleCarNet() {
        main.removeCallbacks(carNetTick)
        if (!carWifiInMode()) return
        if (wifiDirectCar) {
            logCarSkip()
            return
        }
        val since = sinceCarMs()
        val proven = CarWifi(this).proven
        val delay = CarNetPolicy.delayMs(since, carBtNear, proven)
        if (delay == 0L) WLog.ev(WLog.LINK, "car-net-now", "sinceCarMs" to since, "carBt" to carBtNear, "proven" to proven)
        main.postDelayed(carNetTick, (delay - (SystemClock.elapsedRealtime() - waitSince)).coerceAtLeast(0))
        if (delay > 0L) checkCarBtNear()
    }

    /** The selected car is connected over Bluetooth: it is nearby, request the car network right away. Without a selected car we do not look (headphones). */
    private fun checkCarBtNear() {
        val mac = CarProfile(this).btMac ?: return
        CarBtState.check(this, mac) { near ->
            if (!near || carBtNear || !wifiBMode || stopRequested || !linkWaiting || session != null) return@check
            carBtNear = true
            scheduleCarNet()
        }
    }

    /** The car network is set and the selected mode allows it ([WlPolicy.useCarWifi]): in P2P/hotspot/box it is not requested. */
    private fun carWifiInMode(): Boolean = CarWifi(this).isSet && WlPolicy.useCarWifi(WlModePrefs(this).mode)

    private fun requestCarNet() {
        val w = CarWifi(this)
        val ssid = w.ssid ?: return
        val ok = CarNetPolicy.shouldRequest(
            carWifiSet = carWifiInMode(),
            autoOrManualWaiting = wifiBMode && linkWaiting && !stopRequested,
            sessionActive = session != null,
            usbActive = session?.transportKind == TransportCaps.USB_AOA.kind,
            alreadyRequesting = carNetBusy,
            waitedMs = SystemClock.elapsedRealtime() - waitSince,
            sixOfSixReady = sixReady,
            wifiDirectCar = wifiDirectCar,
            delayMs = CarNetPolicy.delayMs(sinceCarMs(), carBtNear, w.proven),
        )
        if (!ok) return
        carNet.request(ssid, w.pass, CAR_NET_TIMEOUT_MS, ::onCarNetAvailable, ::onCarNetUnavailable, ::onCarNetLost)
    }

    /** Stop waiting (or service death): cancel the delayed request and, per [CarNetPolicy], the network request itself. */
    private fun stopCarNet(event: CarNetEvent, why: String) {
        main.removeCallbacks(carNetTick)
        restartingForCarNet = false
        if (CarNetPolicy.shouldRelease(event)) carNetImpl?.release(why)
    }

    private fun logCarSkip() {
        if (carSkipLogged) return
        carSkipLogged = true
        WLog.ev(WLog.LINK, "car-skip", "why" to "wifi-direct")
    }

    /** The HU sent TARGET_INFO (Wi-Fi Direct): the car network is not needed, nor is the Wi-Fi hint. */
    private fun onBtTargetInfo(mac: String?) {
        if (!wifiBMode || stopRequested) return
        val profile = CarProfile(this)
        // a car is selected and it is this one: remember forever; not selected or a different one - only for this wait
        if (CarMac.same(profile.btMac, mac)) profile.connMode = CarConnMode.BT_CARLIFE
        p2pThisWait = true
        main.removeCallbacks(carNetTick)
        if (carNetBusy) carNetImpl?.release("p2p")      // callbacks are removed without calls: onUnavailable/onLost will not come
        if (CarWifi(this).isSet) logCarSkip()
        cancelHint()
    }

    /** discoverPeers returned BUSY: on Samsung this means the hotspot is on, ask to turn it off. */
    private fun onP2pBusy() {
        if (!wifiBMode || stopRequested || !linkWaiting) return
        CarLifeState.wireless = getString(R.string.wl_state_p2p_busy)
    }

    private fun onBtAccept() {
        if (!wifiBMode || stopRequested) return
        btAcceptsThisWait++
        cancelBtHint()
    }

    private fun onCarNetAvailable(@Suppress("UNUSED_PARAMETER") network: Network) {
        markCarSeen()
        carNetFails = 0      // after losing the network retry again from 5 s, not from 20
        if (wifiBMode && session == null && !stopRequested) CarLifeState.wlStage = WlStage.LINK      // the phone is on the car network
        restartForCarNet()
    }

    /** The car network appeared or disappeared while waiting: restart the wait so the beacon goes (or stops going) through it. The session is not touched. */
    private fun restartForCarNet() {
        if (!wifiBMode || stopRequested || session != null || sixReady || !linkWaiting || wifiDirectCar) return
        val l = pendingTcp6
        if (l == null) {      // the listener is still opening (or has already returned a result): retry while waiting
            main.postDelayed({ restartForCarNet() }, 300)
            return
        }
        restartingForCarNet = true
        WLog.ev(WLog.LINK, "rearm", "after" to "car-net")
        l.abort()
    }

    private fun onCarNetUnavailable(reason: String) {
        if (wifiDirectCar) return
        if (autoMode && !hintShown) showWifiHint()      // there will be no car network: let the user connect to Wi-Fi themselves
        if (!wifiBMode || stopRequested || !linkWaiting || session != null) return
        val ms = CarNetPolicy.retryMs(reason, CarWifi(this).proven, carNetFails) ?: return
        carNetFails++
        WLog.ev(WLog.LINK, "car-net-retry", "ms" to ms, "n" to carNetFails)
        main.removeCallbacks(carNetTick)
        main.postDelayed(carNetTick, ms)
    }

    private fun onCarNetLost() {
        markCarSeen()
        if (!wifiBMode || stopRequested || session != null) return
        restartForCarNet()
        scheduleCarNet()
    }

    /** Waiting status; in auto mode marked as the car being nearby over Bluetooth. */
    private fun waitingText(ifaces: String) = getString(if (autoMode) R.string.wl_state_auto else R.string.wl_state_waiting, ifaces)

    /** ACL_CONNECTED of the selected car: wait over Wi-Fi while it is nearby. A running session (USB or air) is not touched. */
    private fun onCarAuto() {
        if (!BuildConfig.WIRELESS_BETA) {
            AppLog.i("сервис: беспровод в этой сборке выключен")
            failStart()
            return
        }
        cancelAutoOff()
        autoMode = true
        autoStarted = true
        if (session != null) {
            WLog.ev(WLog.TRIGGER, "auto-mark", "why" to "session", "kind" to session?.transportKind)
            return
        }
        if (wifiBMode && linkWaiting) {
            // ACL burst: waiting is already running. Without RFCOMM and a group, restart the probe - the HU opens SPP on fresh listeners (h211)
            val restart = btProbe.idle()
            WLog.ev(WLog.TRIGGER, "auto-mark", "why" to "waiting", "btRestart" to restart)
            if (restart) btProbe.restart("ACL вернулся")
            return
        }
        hintShown = false
        wifiBMode = true
        stopRequested = false
        beginWait()
        startWifiB()
        btProbe.start()
        WLog.ev(WLog.TRIGGER, "auto-start")
    }

    /** ACL_DISCONNECTED of the selected car: not stopped immediately (HU ACL bursts), but after [AUTO_OFF_DEBOUNCE_MS]. */
    private fun onCarAutoOff() {
        if (session == null && host == null && !linkWaiting && !wifiBMode && !dongle.on && !box.on) {
            // the service was started from scratch only for the debounce (process killed, receiver reached an empty service): nothing to stop
            autoMode = false
            finish()
            return
        }
        autoOff.arm()
        main.removeCallbacks(autoOffTick)
        main.postDelayed(autoOffTick, AUTO_OFF_DEBOUNCE_MS)
        WLog.ev(WLog.TRIGGER, "auto-off-armed", "ms" to AUTO_OFF_DEBOUNCE_MS)
    }

    private fun cancelAutoOff() {
        autoOff.cancel()
        main.removeCallbacks(autoOffTick)
    }

    /** The car left over Bluetooth and no new ACL_CONNECTED came: turn auto mode off. The USB session is never touched. */
    private fun applyAutoOff() {
        autoMode = false
        cancelHint()
        if (session != null) {
            // a session is running (air: the HU may hold Wi-Fi longer than Bluetooth; cable - not our business); waiting is not resumed after it ends
            WLog.ev(WLog.TRIGGER, "auto-off", "session" to true)
            return
        }
        if (wifiBMode && autoStarted) {
            // order matters: the mode is off before abort, so the failure branch in startTcp6 sees wifiBMode=false
            wifiBMode = false
            autoStarted = false
            CarLifeState.wireless = null
            CarLifeState.wlStage = WlStage.OFF
            btProbe.stop("машина ушла")
            stopCarNet(CarNetEvent.AUTO_OFF, "auto-off")
            pendingTcp6?.abort()
            WLog.ev(WLog.TRIGGER, "auto-off", "stopped" to true)
            failStart()
        } else {
            WLog.ev(WLog.TRIGGER, "auto-off", "stopped" to false)
        }
    }

    /**
     * [USB_TO_AIR_MS] after the end of a USB session: no cable (on G6S an EIO often reconnects the accessory right away),
     * the car is nearby over Bluetooth - a "trying over the air" notification and waiting, as on ACL_CONNECTED.
     */
    private fun usbToAir() {
        usbToAirPending = false
        if (session != null || wifiBMode || !autoMode || stopRequested) {
            if (session == null && host == null && !linkWaiting && !wifiBMode && !dongle.on && !box.on) finish()
            return
        }
        if (getSystemService(UsbManager::class.java).accessoryList?.isNotEmpty() == true) {
            WLog.ev(WLog.LINK, "usb-to-air", "skip" to "кабель на месте")
            if (session == null && host == null && !dongle.on && !box.on) finish()
            return
        }
        WLog.ev(WLog.LINK, "usb-to-air")
        AppLog.i("сервис: кабель отключён, машина рядом по Bluetooth - жду её по воздуху")
        notices.usbToAir(USB_TO_AIR_NOTIF_MS)
        onCarAuto()
    }

    /** Clear both waiting hints (Wi-Fi and Bluetooth) and their timers. */
    private fun cancelHint() {
        main.removeCallbacks(hintTick)
        notices.cancelWifiHint()
        cancelBtHint()
    }

    private fun cancelBtHint() {
        main.removeCallbacks(btHintTick)
        notices.cancelBtHint()
        cancelWifiOff()
    }

    private fun cancelWifiOff() {
        if (!wifiOffShown) return
        wifiOffShown = false
        notices.cancelWifiOff()
    }

    /**
     * Joining the HU group hit Wi-Fi being off (Android keeps P2P off, discover answers BUSY): ask to turn on
     * Wi-Fi and turn off the hotspot. Once Wi-Fi is on, the request is cleared and P2pJoin joins by itself. Tapping opens the Wi-Fi panel.
     */
    private fun onP2pWifi(on: Boolean) {
        if (on) {
            if (CarLifeState.wireless == getString(R.string.wl_state_wifi_off)) CarLifeState.wireless = waitingText("…")
            cancelWifiOff()
            return
        }
        if (!wifiBMode || stopRequested || session != null) return
        wifiOffShown = true
        CarLifeState.wireless = getString(R.string.wl_state_wifi_off)
        notices.wifiOff()
        WLog.ev(WLog.TRIGGER, "wifi-off-hint")
    }

    /** 30 s of waiting in auto mode with no 6/6: the HU may not be on the phone's network. Tapping opens the Wi-Fi panel. */
    private fun showWifiHint() {
        if (!autoMode || !wifiBMode || !linkWaiting || session != null || hintShown) return
        if (wifiDirectCar) return      // Wi-Fi Direct: the phone joins the HU group itself, no need to connect Wi-Fi
        // the car network is being requested or already obtained: the user does not need to connect Wi-Fi, a hint will come via onUnavailable
        if (carNetBusy) return
        hintShown = true
        notices.wifiHint()
        WLog.ev(WLog.TRIGGER, "wifi-hint")
    }

    /** 15 s of waiting and the HU has not connected to RFCOMM `carlife`: if the phone is connected to the car over Bluetooth, ask to reconnect it. */
    private fun checkBtHint() {
        if (!wifiBMode || stopRequested || session != null || btHintShown || btAcceptsThisWait > 0 || p2pThisWait) return
        CarBtState.check(this, CarProfile(this).btMac) { carBt ->
            val mode = CarProfile(this).connMode
            val show = BtReconnectHint.shouldShow(
                waiting = wifiBMode && linkWaiting && !stopRequested,
                sessionActive = session != null,
                waitedMs = SystemClock.elapsedRealtime() - waitSince,
                acceptsThisWait = btAcceptsThisWait,
                targetInfoThisWait = p2pThisWait,
                carBtConnected = carBt,
                mode = mode,
                alreadyShown = btHintShown,
            )
            if (show) showBtHint(carBt, mode)
        }
    }

    /** Tapping opens Bluetooth settings. */
    private fun showBtHint(carBt: Boolean, mode: CarConnMode) {
        btHintShown = true
        notices.btHint()
        CarLifeState.btProbe = "машина подключена по Bluetooth, но carlife не открыла: переподключите Bluetooth"
        WLog.ev(WLog.TRIGGER, "bt-hint", "carBt" to carBt, "mode" to mode.name)
    }

    private fun startTcp6(kind: String, bind: String, waitMs: Long, beacon: HotspotBeacon?) {
        if (linkWaiting) {
            AppLog.i("сервис: $kind: уже жду ГУ, повторный старт игнорирую")
            return
        }
        linkWaiting = true
        sixReady = false
        WLog.begin(kind, "bind" to bind, "ACCESS_LOCAL_NETWORK" to NetProbe.localNetworkGranted(this))
        AppLog.i("сервис: $kind, слушаю 6 портов на $bind, жду ГУ ${waitMs / 1000} с")
        CarLifeState.status = "$kind: жду ГУ"
        val waitStart = SystemClock.elapsedRealtime()
        Thread({
            var hotspotPeer = false      // 6/6 was gathered not by the HU P2P group but by the beacon subnet
            val result: Any = try {
                val peerOk: (java.net.InetAddress) -> Boolean =
                    if (beacon == null) { _ -> true } else { a -> beacon.current.any { it.contains(a) } || btProbe.ownsPeer(a) }
                val l = Tcp6Listener(java.net.InetAddress.getByName(bind), peerOk = peerOk).open()
                pendingTcp6 = l
                beacon?.start()
                l.await(waitMs, "$kind $bind").also { hotspotPeer = beacon != null && l.peerAddress?.let { !btProbe.ownsPeer(it) } == true }
            } catch (e: Exception) {
                e
            } finally {
                pendingTcp6 = null
            }
            beacon?.stop(if (result is CarTransport) "6/6" else "нет ГУ")
            main.post {
                linkWaiting = false
                val restarting = restartingForCarNet
                restartingForCarNet = false
                when {
                    result is CarTransport && session != null -> result.close()
                    result is CarTransport -> {
                        sixReady = true
                        // connection without Wi-Fi Direct: this car does not need P2P (if TARGET_INFO came in this wait, the mode is left alone)
                        if (hotspotPeer && !p2pThisWait) CarProfile(this).connMode = CarConnMode.HOTSPOT
                        // 6/6 came from the car network (the beacon went only there): from now on request it right away, without CAR_NET_DELAY_MS
                        if (hotspotPeer && carNetImpl?.current != null) CarWifi(this).let { w ->
                            if (w.isSet && !w.proven) {
                                w.markProven()
                                WLog.ev(WLog.LINK, "car-net-proven")
                            }
                        }
                        if (beacon != null) {
                            cancelHint()      // 6/6: the Wi-Fi hint is no longer needed
                            CarLifeState.wireless = getString(R.string.wl_state_connected)
                        }
                        startSession(result)
                    }
                    // abort for a new beacon on the car network: not giving up, mode and status untouched, wait again after a pause
                    restarting && beacon != null && wifiBMode && !stopRequested && session == null -> {
                        main.postDelayed({
                            if (wifiBMode && !stopRequested && session == null && !linkWaiting) startWifiB()
                        }, WIFI_B_REARM_MS)
                    }
                    else -> {
                        val msg = (result as Exception).message
                        if (result !is LinkSetupException) AppLog.e(kind, result)
                        AppLog.i("сервис: $msg")
                        // auto mode: the car is nearby over Bluetooth, a timeout is not giving up but a new waiting round. An early failure
                        // (port busy etc.) does not land here: otherwise it would loop every 1.5 s
                        val timedOut = SystemClock.elapsedRealtime() - waitStart >= waitMs
                        if (beacon != null && wifiBMode && autoMode && !stopRequested && session == null && timedOut) {
                            WLog.ev(WLog.LINK, "rearm", "after" to "timeout-auto")
                            main.postDelayed({
                                if (wifiBMode && autoMode && !stopRequested && session == null && !linkWaiting) startWifiB()
                            }, WIFI_B_REARM_MS)
                            return@post
                        }
                        if (beacon != null && wifiBMode) {
                            wifiBMode = false
                            autoStarted = false
                            cancelHint()
                            stopCarNet(CarNetEvent.AUTO_OFF, "gave-up")      // waiting is over: the car network is no longer needed
                            btProbe.stop("не дождались")
                            CarLifeState.wireless = getString(R.string.wl_state_gave_up, (WIFI_B_WAIT_MS / 60_000).toInt())
                            CarLifeState.wlStage = WlStage.OFF
                        }
                        // waiting cancelled by the cable: the status already belongs to the USB session, do not overwrite it
                        if (session == null) CarLifeState.status = msg ?: "$kind: ошибка"
                        failStart()
                    }
                }
            }
        }, "link-$kind").start()
    }

    private fun startSession(transport: CarTransport) {
        main.removeCallbacks(usbToAirTick)
        usbToAirPending = false
        notices.cancelUsbToAir()
        main.removeCallbacks(carNetTick)      // a session is running: no new car network requests (the request itself is kept, CarNetEvent.SESSION_START)
        cancelBtHint()
        CarLifeState.accessory = transport.label
        CarLifeState.wirelessSession = transport.caps.kind == TransportCaps.TCP6.kind
        if (CarLifeState.wirelessSession) CarLifeState.wlStage = WlStage.UP      // 6/6: the HU has already connected (box - see onBoxSocket)
        if (transport.caps.kind != TransportCaps.TCP6.kind) WLog.begin(transport.caps.kind)

        // the bridge mode is captured at connection; DESKTOP below Android 13 is treated as Android Auto
        val wantedMode = BridgeMode.effective(AaPrefs(this).bridgeMode, Build.VERSION.SDK_INT)
        if (wantedMode == BridgeMode.DESKTOP && desktopNotActivated(transport)) return
        reconcileHostMode(wantedMode)
        sessionMode = wantedMode
        DexState.desktopSession = wantedMode == BridgeMode.DESKTOP
        // AutoBridge: Android Auto removed, the only mode is our own desktop
        startDesktopSession(transport)
    }

    /**
     * A live host (grace after a USB drop) of another mode does not fit the new session: close it, the new host will be created
     * for the required mode and will wait for the previous one to close (previous). A host of the same mode is left alone.
     */
    private fun reconcileHostMode(wanted: BridgeMode) {
        val h = host
        if (h != null && !h.isDead && !BridgeMode.hostReusable(hostMode, wanted)) {
            AppLog.i("BRIDGE: режим сменился (${hostMode.key} -> ${wanted.key}), прежний хост закрываю")
            h.shutdown("смена режима")
        }
        hostMode = wanted
    }

    /** The mode the service is currently working in: a running session keeps its own, otherwise take the setting. */
    private fun foregroundMode(): BridgeMode =
        if (session != null) sessionMode else BridgeMode.effective(AaPrefs(this).bridgeMode, Build.VERSION.SDK_INT)

    /**
     * DESKTOP mode without activation from the PC: the session does not start; the reason goes to the log, status and a separate notification
     * (the foreground notification goes away with the service). true = start cancelled.
     */
    private fun desktopNotActivated(transport: CarTransport): Boolean {
        if (DesktopAccess.isReady(this)) return false
        val msg = getString(R.string.desk_not_activated)
        AppLog.i("DESKTOP: сессия не стартует, доступ не активирован (${DelegatedDesktopAccess.status(this)}): $msg")
        DexState.error = msg
        CarLifeState.status = msg
        transport.close()
        notices.desktopNotActivated(msg)
        failStart()
        return true
    }

    /** Session in DESKTOP mode (DelegatedDexConnector instead of AA): video from the virtual display, CarLife audio per setting. */
    private fun startDesktopSession(transport: CarTransport) {
        notices.cancelDesktopNotActivated()
        desktopUsed = true
        val isUsb = transport.caps.kind == TransportCaps.USB_AOA.kind
        lastSessionWasUsb = isUsb      // the phone's physical USB: dongle and debug TCP are not included
        if (isUsb) usbReopen.sessionStarted()
        physicalUsbDetached = false
        DexState.error = null

        val aaPrefs = AaPrefs(this)
        val dexPrefs = DexPrefs(this)
        // display size - the same resolution as selected in the "Video" section
        val desktopVideo = DesktopVideoSelection.forAaVideo(aaPrefs.videoGeometry.effective(aaPrefs.transcode), dexPrefs.desktopDensity,
            followHu = CarPreset.followsHu(aaPrefs.carPreset, aaPrefs.videoMode, aaPrefs.customRes))
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        val cfg = SessionConfig(
            screenOn, false, dexPrefs.desktopFps,
            // Music is fed by DesktopMediaMeta from MediaSession (h1054); with false, MEDIA_INFO was cut in sendMediaInfo
            metaMusic = aaPrefs.metaMusic, metaArt16k = aaPrefs.metaArt16k, metaNavi = aaPrefs.metaNavi, naviField6 = aaPrefs.naviField6, desktopVideo = desktopVideo,
        )
        MetaRelay.PROGRESS_UNIT = if (aaPrefs.progressSeconds) 1 else 1000
        applyVideoTime(aaPrefs)

        // new physical connection: fresh recovery budget; recovery does not refresh it
        deskRecovery.newConnection()
        // the desktop source survives a short USB drop within the BridgeHost grace
        var h = host
        val wantGeometry: VideoGeometry = desktopVideo.initialGeometry()
        val wantDensity = desktopVideo.densityFor(wantGeometry)
        if (h == null || h.isDead) {
            h = createDesktopHost(aaPrefs, wantGeometry, wantDensity, previous = h)
            host = h
            if (h == null) {
                // the source failed to build: an open USB without video must not be left
                transport.close()
                CarLifeState.status = AaState.setupError ?: "мост не стартовал"
                failStart()
                return
            }
        } else {
            AppLog.i("DEX: источник уже есть, переиспользую (grace=${h.isInGrace})")
        }
        val owner: BridgeHost = h
        // CarLife frame rate, repeating static frames and the encoder stay as in the main video pipeline
        owner.core.transcodeEnabled = true
        owner.core.videoLimitedRange = dexPrefs.effectiveLimitedRange(aaPrefs.carPreset)
        owner.core.crvDesktopPacing = aaPrefs.carPreset?.settings?.crvDesktopPacing == true
        owner.core.carVwId = aaPrefs.carPreset == CarPreset.VW_ID_UNYX
        // voice button: the system assistant via KEYCODE_ASSIST (like a long power press), see createDesktopHost
        acquireSessionWakeLocks()
        CarLifeState.running = true
        stopRequested = false

        val sref = arrayOfNulls<CarLifeSession>(1)
        val s = CarLifeSession(transport, cfg, owner.core, PhoneThermal(this), PhoneCalls(this, aaPrefs.callsToHu), onHuSize = { w, hh -> aaPrefs.saveHuSize(w, hh) },
            encoderProbe = com.autobridge.app.aa.MediaCodecEncoderProbe(),
            encoderMemory = com.autobridge.app.aa.PrefsEncoderMemory(this),
            screenMemory = com.autobridge.app.dex.PrefsScreenMemory(this)) { reason -> main.post { onSessionClosed(sref[0]!!, reason) } }
        sref[0] = s
        session = s
        // tcp-debug (HU emulator) and dongle (usb-tcp) are the same USB accessory for the HU: audio and desktop capture as over the cable
        val audioUsb = transport.caps.usbLike
        // h658: over Wi-Fi (tcp6) CarLife audio in AA mode works, while the HU drops BT A2DP itself — desktop capture is allowed on tcp6 too
        val desktopAudioLink = audioUsb || transport.caps === TransportCaps.TCP6
        // h1407: pausing the player on a drop is needed over Wi-Fi as well — audio goes through capture there too
        DesktopMusicPlayback.attach(applicationContext, this, s, desktopAudioLink,
            ready = { session === s && DexState.running && s.hasFreshDesktopVideo() },
            audioReady = { !DexPrefs(this).usbPlaybackAudio || !owner.core.audioViaUsb || DesktopAudioState.running })
        desktopAudio.attach(owner.core, desktopAudioLink) { session === s && s.canCaptureDesktopAudio() }
        s.start()
        owner.onUsbSessionStarted()
    }

    /** DESKTOP mode uses the CarLife video pipeline; Android Auto certificates are not needed. */
    private fun createDesktopHost(
        aaPrefs: AaPrefs, mode: VideoGeometry, densityOverride: Int, previous: BridgeHost?, recoveredCore: AaBridgeCore? = null,
    ): BridgeHost? {
        return try {
            AaState.setupError = null
            AaState.reset()
            AaState.cert = getString(R.string.desk_cert_na)
            AaState.status = "рабочий стол: подключение"
            val log = { line: String, ui: Boolean -> AppLog.i(line, ui) }
            ConnectScreen.routineTexts = listOf(R.string.desk_connecting, R.string.desk_waiting_frame, R.string.desk_ph_starting,
                R.string.desk_ph_ready, R.string.desk_ph_wait_usb, R.string.desk_recovering).map { getString(it) } +
                AaBridgeCore.TEXT_CONNECTING
            val core = recoveredCore ?: AaBridgeCore(
                log,
                clockUs = { SystemClock.elapsedRealtimeNanos() / 1_000 },
                connectingText = getString(R.string.desk_connecting),
                waitingText = getString(R.string.desk_waiting_frame),
                disconnectedText = getString(R.string.desk_disconnected),
            )
            core.micModeProvider = { MicMode.CAR }
            core.phoneMic = null
            core.usbAudioEnabled = false
            core.audioViaHuProvider = { DesktopAudioState.running }   // desktop audio reaches the HU via capture
            core.mapHomeKey = true
            core.desktopInputEnabled = true
            core.volumeSwipeProvider = { aaPrefs.volumeSwipe }
            core.railHiddenProvider = { DesktopKeys.rail?.hidden() }
            core.railToggle = { hide -> DesktopKeys.rail?.setHidden(hide) }
            DesktopNavHints.target = core   // desktop navigator hints (our own Car App host, shadow AA) into MetaRelay
            com.autobridge.app.dex.DesktopMediaMeta.start(this, core)   // the phone player's track to the cluster (h1054)
            core.mediaChunkProvider = { aaPrefs.mediaChunk }   // in DESKTOP too: otherwise music package/rate settings have no effect
            core.musicRateProvider = { aaPrefs.musicRate }
            core.voiceChunkProvider = { aaPrefs.voiceChunk }
            core.ttsPrerollProvider = { aaPrefs.ttsPreroll }
            core.navChannelProvider = { aaPrefs.navChannel }   // h1318: launcher navigator voice (nav mix) -> VR/TTS
            core.touchDecimationProvider = { aaPrefs.touchDecimation }
            core.dupDownFilterProvider = { aaPrefs.dupDownFilter }
            EqLive.settings = aaPrefs.eq   // otherwise in a fresh process the EQ is flat until you touch a slider (a tester, CN7, 01.12)
            core.transcodeEnabled = true
            core.videoMode = mode
            core.densityOverride = densityOverride
            core.marginsAtBottom = false
            core.expectFeatureConfig = false
            val ref = arrayOfNulls<BridgeHost>(1)
            val conn = DelegatedDexConnector(applicationContext, core) { reason ->
                main.post { ref[0]?.let { deskRecovery.onSourceFailed(it, reason) } }
            }
            // voice button: Alice panel in our own launcher (DesktopKeys); launcher not on screen or a different one - Alice full-screen
            // on the desktop display (dex/PhoneAssistant, ADR 0026). The lambda is not called from the main thread
            core.phoneAssistant = {
                if (DesktopKeys.sink?.voice() != true) {
                    AppLog.i("ASSIST панель не взята лаунчером, Алиса на весь дисплей")
                    main.post { PhoneAssistant.launch(applicationContext, DexState.displayId) }
                }
            }
            DesktopKeys.voiceStatus = { on -> core.desktopVoiceStatus(on) }
            AppLog.i("DEX: видео ${mode.outW}x${mode.outH} через CarLife; звук по USB по настройке; микрофон CarLife не передаётся")
            val h = BridgeHost(core, conn, scheduler, log, previous = previous, onTornDown = {
                main.post { ref[0]?.let(::onDesktopHostTornDown) }
            })
            ref[0] = h
            h
        } catch (e: Exception) {
            AppLog.e("DEX: мост не стартовал", e)
            DexState.error = "${e.javaClass.simpleName}: ${e.message}"
            AaState.setupError = DexState.error
            AaState.status = "ошибка: рабочий стол не стартовал"
            null
        }
    }

    private fun onDesktopHostTornDown(owner: BridgeHost) {
        if (host === owner) host = null
        AppLog.i("DEX: источник закрыт")
        CarAppHost.stop()
        DesktopNavHints.target = null
        com.autobridge.app.dex.DesktopMediaMeta.stop()
        deskRecovery.onHostTornDown(owner)
        if (session == null && host == null && !linkWaiting && !wifiBMode && !usbToAirPending && !dongle.on && !box.on) finish()
    }

    /** Closing a DESKTOP mode session: physical USB detach, audio, music, recovery. */
    private fun onDesktopSessionClosing(s: CarLifeSession) {
        if (!stopRequested && s.transportKind == TransportCaps.USB_AOA.kind) {
            observePhysicalUsbDetach("USB session closed and accessory absent")
        }
        // h1407/h1408: pause before releasing capture — otherwise music immediately goes to the phone speaker
        DesktopMusicPlayback.linkClosed(s, capturing = DesktopAudioState.running, stopRequested = stopRequested,
            physicalUsb = s.transportKind == TransportCaps.USB_AOA.kind)
        desktopAudioImpl?.detach()
        deskRecovery.cancel()
    }

    /** Units of the video packet time field for this connection (developer section) + a log line so the mode is visible in the log. */
    private fun applyVideoTime(aaPrefs: AaPrefs) {
        CarLifeSession.VIDEO_TIME_MS = aaPrefs.videoTimeMs
        AppLog.i("видео: time пакета в ${if (CarLifeSession.VIDEO_TIME_MS) "мс" else "секундах"}")
    }

    /**
     * Foreground type connectedDevice; microphone is added only if RECORD_AUDIO is granted and the phone microphone
     * may be needed at all (mode is not "car"): otherwise SecurityException. From the background Android 14+ does not grant
     * the microphone type (while-in-use) - then we stay on connectedDevice.
     */
    private fun startForegroundTyped(n: Notification) {
        if (foregroundMode() == BridgeMode.DESKTOP) {
            // AutoBridge Desktop takes the microphone of neither the phone nor the HU: connectedDevice only
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            return
        }
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        val micWanted = AaPrefs(this).micMode != MicMode.CAR &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micWanted) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        try {
            startForeground(NOTIF_ID, n, type)
            if (micWanted) AppLog.i("сервис: foreground-тип connectedDevice|microphone")
        } catch (e: Exception) {      // SecurityException or ForegroundServiceStartNotAllowedException
            AppLog.e("сервис: foreground-тип с microphone не дали, остаюсь на connectedDevice", e)
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
    }

    /** Start failed: if the AA host is alive (grace running), the service is not stopped, otherwise finish. */
    private fun failStart() {
        if (linkWaiting || dongle.on || box.on) return      // waiting for the car over the air, the dongle or the box: the service is needed
        val h = host
        if (h != null && !h.isDead) return
        if (h == null) finish()
    }

    private fun onSessionClosed(s: CarLifeSession, reason: String) {
        AppLog.i("сервис: сессия завершена ($reason)")
        if (session !== s) return
        if (sessionMode == BridgeMode.DESKTOP) onDesktopSessionClosing(s)
        session = null
        markCarSeen()
        CarLifeState.wirelessSession = false
        dongle.onSessionClosed(reason)
        if (wifiBMode && autoStarted && !autoMode && !stopRequested) {
            // the car left over Bluetooth during a wireless session (the HU held Wi-Fi): do not start waiting again
            wifiBMode = false
            autoStarted = false
            CarLifeState.wireless = null
            CarLifeState.wlStage = WlStage.OFF
            btProbe.stop("машина ушла")
            stopCarNet(CarNetEvent.AUTO_OFF, "auto-off")
            WLog.ev(WLog.TRIGGER, "auto-off", "after" to "session")
        }
        if (!wifiBMode && autoMode && !stopRequested && BuildConfig.WIRELESS_BETA && s.transportKind == TransportCaps.USB_AOA.kind) {
            // the cable was pulled while the car is nearby over Bluetooth: no new ACL will come, start waiting over the air ourselves (h214)
            usbToAirPending = true
            main.removeCallbacks(usbToAirTick)
            main.postDelayed(usbToAirTick, USB_TO_AIR_MS)
            WLog.ev(WLog.LINK, "usb-to-air-armed", "ms" to USB_TO_AIR_MS)
        }
        // box: release the session connector (previously the field lived until finish, and the next startBox answered "already going");
        // in BOX mode we reconnect ourselves
        val wasBox = box.connecting
        box.stop("сессия закрыта")
        if (box.wanted && !stopRequested) box.scheduleRearm(afterSession = true)
        else if (wasBox) CarLifeState.wlStage = WlStage.OFF
        if (s.transportKind == TransportCaps.USB_AOA.kind) scheduleUsbReopen()
        val h = host
        if (h == null) {
            if ((!wifiBMode && !usbToAirPending && !dongle.on && !box.on) || stopRequested) finish()
        } else {
            // USB drop: CarLife closed, AA kept for graceMs (or closed immediately on Stop)
            h.onUsbSessionClosed(immediate = stopRequested)
            if (sessionMode == BridgeMode.DESKTOP && !stopRequested && s.transportKind == TransportCaps.USB_AOA.kind) {
                // some firmware updates accessoryList slightly after the read error message
                for (delay in longArrayOf(250, 1000)) main.postDelayed({
                    if (!stopRequested && session == null && host === h) observePhysicalUsbDetach("post-close USB absence check")
                }, delay)
            }
        }
        if (wifiBMode && !stopRequested) {
            // wireless: the HU left (Wi-Fi drop, car turned off) - beacon and waiting again, AA still warm (grace)
            CarLifeState.wireless = getString(R.string.wl_state_lost)
            CarLifeState.wlStage = WlStage.WAIT
            WLog.ev(WLog.LINK, "rearm", "after" to reason)
            main.postDelayed({
                if (wifiBMode && !stopRequested && session == null && !linkWaiting) startWifiB()
            }, WIFI_B_REARM_MS)
        }
    }

    /** ADR 0121: cable in place, session fell - open the accessory again (budget and delays - [usbReopen]). */
    private fun scheduleUsbReopen() {
        val delay = usbReopen.onClosed(stopRequested, physicalUsbDetached) ?: return
        AppLog.i("USB: сессия закрыта при вставленном кабеле, повторное открытие через $delay мс")
        main.removeCallbacks(usbReopenTick)
        main.postDelayed(usbReopenTick, delay)
    }

    private val usbReopenTick = Runnable {
        val ready = runCatching {
            getSystemService(UsbManager::class.java).let { usb -> usb.accessoryList.orEmpty().any { usb.hasPermission(it) } }
        }.getOrDefault(false)
        if (usbReopen.shouldFire(stopRequested, physicalUsbDetached, session != null, ready)) {
            AppLog.i("USB: повторно открываю аксессуар")
            command(null)
        }
    }

    /** Partial wake lock: keep the bridge and the encoders running while the session is live. */
    private fun acquireSessionWakeLocks() {
        // the 4 h timeout releases the lock itself, but the object remains: check isHeld, not null
        val wl = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "headswap:session")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        if (!wl.isHeld) wl.acquire(4 * 60 * 60 * 1000L)
    }

    private fun releaseSessionWakeLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun finish() {
        main.removeCallbacks(usbReopenTick)      // the service is going away: nobody is left to drive accessory reopening
        usbReopen.reset()
        dongle.stop("finish")
        box.cancelRearm()
        box.stop("finish")
        CarLifeState.wlStage = WlStage.OFF
        if (desktopUsed) deskRecovery.cancel()
        stopCarNet(CarNetEvent.STOP, "finish")
        CarLifeState.running = false
        releaseSessionWakeLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(detachReceiver)
        } catch (_: Exception) {
        }
        runCatching { unregisterReceiver(phoneUseReceiver) }
        stopRequested = true
        alive = false
        autoMode = false
        cancelAutoOff()
        cancelHint()
        stopCarNet(CarNetEvent.DESTROY, "destroy")
        box.cancelRearm()
        CarLifeState.wlStage = WlStage.OFF
        pendingTcp6?.abort()
        dongle.stop("сервис уничтожен")
        box.stop("сервис уничтожен")
        btProbe.stop("сервис уничтожен")
        audioDiag.stop()
        audioDiag.onSpeech = null
        com.autobridge.app.launcher.AliceVoice.onActive = null
        if (desktopUsed) {
            deskRecovery.cancel()
            desktopAudioImpl?.close()
            DesktopMusicPlayback.serviceDestroyed(this, physicalUsbDetached)
        }
        session?.close("сервис уничтожен")
        host?.shutdown("сервис уничтожен")
        scheduler.shutdownNow()      // after stopRequested BridgeHost closes right away (immediate), no further grace is scheduled
        releaseSessionWakeLocks()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.autobridge.app.STOP"
        /** DESKTOP mode: show the desktop (HOME button for a running session). Only to a live session, does not start the service itself. */
        const val ACTION_DESKTOP_HOME = "com.autobridge.app.DESKTOP_HOME"
        /** DESKTOP mode: CarLife GO_TO_DESKTOP - the HU shows its own menu. Only to a live session. */
        const val ACTION_HU_DESKTOP = "com.autobridge.app.HU_DESKTOP"
        /** adb shell am startservice -a com.autobridge.app.LAUNCHER_DEBUG --es area settings --es page music --es theme light --es map left */
        const val ACTION_LAUNCHER_DEBUG = "com.autobridge.app.LAUNCHER_DEBUG"
        /** Wireless (beta): wait for the car over Wi-Fi, branch B (phone hotspot + beacon). */
        const val ACTION_WIFI_B = "com.autobridge.app.WIFI_B"
        /** Dongle: listen on :7250, a stick in the HU's USB connects over Wi-Fi and carries the accessory stream. Turned off by the common [ACTION_STOP]. */
        const val ACTION_DONGLE = "com.autobridge.app.DONGLE"
        /** Box mode: the phone goes to the smartBox box (AA BT handshake → box Wi-Fi → :6733). Turned off by [ACTION_STOP]. */
        const val ACTION_BOX = "com.autobridge.app.BOX"
        /** BOX mode: the box's Bluetooth connected (ACL_CONNECTED) - connect to it, reconnect after a drop. */
        const val ACTION_BOX_AUTO = "com.autobridge.app.BOX_AUTO"
        /** A new dongle socket waits for the old session to close: 15 × 200 ms. */
        /** The selected car connected over Bluetooth (ACL_CONNECTED): wait over Wi-Fi while it is nearby. */
        const val ACTION_WIFI_B_AUTO = "com.autobridge.app.WIFI_B_AUTO"
        /** The car disconnected over Bluetooth (ACL_DISCONNECTED): stop waiting after a debounce. */
        const val ACTION_WIFI_B_AUTO_OFF = "com.autobridge.app.WIFI_B_AUTO_OFF"
        private const val CHANNEL = "bridge"
        private const val NOTIF_ID = 1
        /** Pause after the end of a USB session before waiting over the air: time to see the accessory reconnect. */
        private const val USB_TO_AIR_MS = 3_000L
        private const val USB_TO_AIR_NOTIF_MS = 60_000L

        /** From the UI (app on screen): startService, not startForegroundService, so a command without a session does not require startForeground. */
        fun requestDesktopHome(ctx: Context) {
            ctx.startService(Intent(ctx, BridgeService::class.java).setAction(ACTION_DESKTOP_HOME))
        }

        /** Desktop launcher: exit to the HU menu. Not sent without a live service - nothing to wake. */
        fun requestHuDesktop(ctx: Context) {
            if (!alive) return
            ctx.startService(Intent(ctx, BridgeService::class.java).setAction(ACTION_HU_DESKTOP))
        }

        /** Service created and not destroyed (single process): the ACL receiver has no reason to wake an empty service for a debounce. */
        @Volatile var alive = false
            private set
        /** debug tcp6: how long to wait for all 6 HU sockets. */
        private const val TCP6_WAIT_MS = 60_000L
        /** Branch B: how long to beacon and wait for the HU (the user turns on the hotspot and opens CarLife on the HU). */
        private const val WIFI_B_WAIT_MS = 10 * 60_000L
        /** Pause before a new wait after a wireless session drop. */
        private const val WIFI_B_REARM_MS = 1_500L
        /** Auto mode: how long to wait for a new ACL_CONNECTED after ACL_DISCONNECTED before stopping the wait. */
        private const val AUTO_OFF_DEBOUNCE_MS = 10_000L
        /** Auto mode: after how much waiting without 6/6 to show the Wi-Fi hint. */
        private const val AUTO_HINT_MS = 30_000L
    }
}
