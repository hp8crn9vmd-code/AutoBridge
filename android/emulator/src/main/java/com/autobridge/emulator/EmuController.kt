package com.autobridge.emulator

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import com.autobridge.emulator.adb.Adb
import com.autobridge.emulator.adb.AdbIo
import com.autobridge.emulator.adb.AdbSession
import com.autobridge.emulator.adb.AdbTcp
import com.autobridge.emulator.adb.AdbUsb
import com.autobridge.emulator.media.AudioOut
import com.autobridge.emulator.media.MicIn
import com.autobridge.emulator.media.VideoOut
import com.autobridge.emulator.proto.Ch
import com.autobridge.emulator.proto.HuEngine
import com.autobridge.emulator.proto.HuProfile
import com.autobridge.emulator.proto.HuSession
import com.autobridge.emulator.proto.Module
import com.autobridge.emulator.net.Tcp6Link
import com.autobridge.emulator.usb.Aoa
import java.util.concurrent.Executors

/**
 * The head unit as a whole: finds the phone on USB, switches it to accessory mode, runs [HuEngine] over the bulk pair,
 * plays its video and audio, opens the car microphone when the phone asks, and reconnects after the link drops.
 * Every [Ui] callback comes on the main thread.
 */
class EmuController(private val ctx: Context, private val ui: Ui) {
    enum class Phase { IDLE, WAITING_DEVICE, PERMISSION, SWITCHING, WAITING_ACCESSORY, CONNECTED }

    interface Ui {
        fun phase(p: Phase, text: String)
        fun sessionState(s: HuSession.State, note: String)
        fun videoSize(w: Int, h: Int)
        fun firstPicture()
        fun mic(on: Boolean)
        fun micLevel(level: Int)
        fun nowPlaying(title: String?, artist: String?)
        fun navigation(road: String?, remainMeters: Int?)
        fun snapshot(s: Snapshot)
        fun ended(reason: String, last: Snapshot?)
    }

    /** What the diagnostics screen shows; taken on the session thread. */
    data class Snapshot(
        val profile: HuProfile, val state: HuSession.State, val phone: String, val authOk: Boolean?, val videoW: Int, val videoH: Int,
        val fps: Double, val kbps: Int, val frames: Long, val idr: Long, val maxGapMs: Long, val firstFrameMs: Long?,
        val drops: Long, val rendered: Long, val micBytes: Long, val framesWhilePaused: Long, val durationMs: Long,
        val rx: IntArray, val tx: IntArray, val resumeMs: Long? = null, val modules: Map<Int, Int> = emptyMap(),
        val subscribed: List<Int> = emptyList(),
    )

    val log = LogBuffer()
    var autoReconnect = true
    var phase = Phase.IDLE
        private set
    var last: Snapshot? = null
        private set

    private val usb = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "usb-setup") }
    /** ADB jobs: their own thread, never queued behind a 15 s Wi-Fi search on [worker]. */
    private val adbWorker = Executors.newSingleThreadExecutor { Thread(it, "adb-host") }
    private var armed = false
    private var profile: HuProfile = HuProfile.AUTO
    @Volatile private var engine: HuEngine? = null
    private var engineStartedAt = 0L
    private var switchedAt = 0L
    private var permissionFor: String? = null
    private var firstPicture = false
    private val backoff = com.autobridge.emulator.proto.ReconnectBackoff()
    private var surface: Surface? = null
    /** An ADB job over USB is running: the phone is in debug mode and must not be switched to AOA meanwhile. */
    @Volatile private var adbBusy = false
    /** Until then [scan] leaves the phone alone: after `tcpip` adbd restarts and the phone's USB re-enumerates. */
    private var adbSettleUntil = 0L
    /** Wi-Fi session: phone address ("" = by beacon); null = USB. */
    private var wifiHost: String? = null

    private val video = VideoOut(onRendered = {
        if (!firstPicture) {
            firstPicture = true
            main.post { backoff.reset(); ui.firstPicture() }
        }
    }, onError = { e -> log.add("! $e"); engine?.stop(e) })
    private val audio = AudioOut()
    private val mic = MicIn(sink = { pcm -> engine?.post { micData(pcm) } }, level = { l -> main.post { ui.micLevel(l) } })

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                ACTION_PERMISSION -> {
                    val granted = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    permissionFor = null
                    if (!armed) return
                    if (granted) scan() else {
                        armed = false
                        setPhase(Phase.IDLE, "لم يُسمح بالوصول إلى الهاتف. اضغط «بدء الاتصال» واسمح بالوصول.")
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> log.add("USB: جهاز فُصل")
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> if (armed && engine == null) main.postDelayed({ scan() }, 300)
            }
        }
    }

    private val rescan = Runnable { scan() }
    private val snapshotTick = object : Runnable {
        override fun run() {
            val e = engine ?: return
            e.post {
                val s = snap(e)
                main.post { if (engine === e) last = s; ui.snapshot(s) }
            }
            main.postDelayed(this, 1000)
        }
    }

    init {
        val f = IntentFilter(ACTION_PERMISSION).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        }
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") ctx.registerReceiver(receiver, f)
    }

    val running: Boolean get() = engine != null

    fun connect(p: HuProfile) {
        profile = p
        if (engine != null) return
        armed = true
        wifiHost = null
        switchedAt = 0
        log.add("── ${p.label} · channel ${p.channel} · v${BuildConfig.VERSION_NAME} ──")
        scan()
    }

    /**
     * CarLife over Wi-Fi (tcp6): the tablet joins the phone's hotspot or the same network. [host] empty - wait for the
     * phone's beacon (UDP 7999), as a car on the phone's hotspot does.
     */
    fun connectWifi(p: HuProfile, host: String) {
        if (p.requireContentEncryption) {
            log.add("Encrypted LAB requires USB; TCP6 transition not validated")
            return
        }
        profile = p
        if (engine != null) return
        armed = true
        wifiHost = host
        log.add("── ${p.label} · channel ${p.channel} · Wi-Fi ${host.ifBlank { "بحث" }} ──")
        dialWifi()
    }

    private fun dialWifi() {
        val wanted = wifiHost ?: return
        setPhase(Phase.SWITCHING, if (wanted.isBlank()) "بانتظار إشارة الهاتف على Wi-Fi…" else "الاتصال بالهاتف $wanted…")
        worker.execute {
            try {
                val link = if (wanted.isNotBlank()) Tcp6Link.connect(wanted) else {
                    // the phone is usually the hotspot: its address is this tablet's gateway; the beacon is the fallback
                    // the phone's address learnt over USB ADB, then the gateway (the phone's hotspot), then its beacon
                    val tried = listOfNotNull(savedPhoneIp, gateway()).distinct()
                    val direct = tried.firstNotNullOfOrNull { runCatching { Tcp6Link.connect(it) }.getOrNull() }
                    direct ?: Tcp6Link.connect(Tcp6Link.discover(WIFI_DISCOVER_MS) ?: throw java.io.IOException(
                        "لا رد على ${tried.ifEmpty { listOf("الشبكة") }.joinToString()} ولم تصل إشارة الهاتف خلال ${WIFI_DISCOVER_MS / 1000} ث: فعّل الاتصال اللاسلكي في AutoBridge أو FT، أو اكتب عنوان الهاتف"))
                }
                val host = link.host
                log.add("Wi-Fi: متصل بالهاتف $host (6 قنوات)")
                main.post { startEngine(link, "متصل عبر Wi-Fi $host") }
            } catch (e: Exception) {
                log.add("! Wi-Fi: ${e.message}")
                main.post {
                    if (!armed) return@post
                    setPhase(Phase.WAITING_DEVICE, "${e.message} · إعادة المحاولة…")
                    main.postDelayed({ if (armed && engine == null) dialWifi() }, 2000)
                }
            }
        }
    }

    /**
     * The tablet as the computer (ADR 0113, 0114). [wifi] null = over USB (CarLife must be off: the phone is in debug mode,
     * not accessory); else «host[:port]» = adbd on Wi-Fi (5555 after tcpip), and CarLife may run meanwhile. [input] as typed
     * on a computer: «tcpip 5555», «adb shell "…"» (FT's "computer command" pastes as is), or a bare shell line.
     */
    fun adb(wifi: String?, input: String, reply: (String) -> Unit) {
        val done = { text: String -> if (!text.startsWith("اسمح بالتصحيح")) log.add("ADB: ${text.lineSequence().first()}"); reply(text) }
        val command = Adb.parse(input) ?: return done("اكتب أمرًا")
        val open: () -> AdbIo
        val where: String
        if (wifi == null) {
            if (engine != null && wifiHost == null) return done("الهاتف الآن في وضع CarLife عبر USB، وADB عبر USB لا يعمل معه: أنهِ الجلسة ثم اضغط مرة أخرى، أو اختر Wi-Fi في «أوامر ADB»")
            val d = usb.deviceList.values.firstOrNull { AdbUsb.adbInterface(it) != null }
                ?: return done(when {
                    usb.deviceList.values.any { Aoa.isAccessory(it) } ->
                        "الهاتف في وضع CarLife (ملحق) وADB لا يعمل فيه: أنهِ الجلسة ثم افصل الكابل وأعد توصيله، أو اختر Wi-Fi في «أوامر ADB»"
                    usb.deviceList.values.any { Aoa.looksLikePhone(it) } -> "تصحيح USB غير مفعّل على الهاتف (خيارات المطوّر)"
                    else -> "وصّل الهاتف بمنفذ USB"
                })
            if (!usb.hasPermission(d)) {
                val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                usb.requestPermission(d, PendingIntent.getBroadcast(ctx, 1, Intent(ACTION_PERMISSION).setPackage(ctx.packageName), flags))
                return done("اسمح للتابلت بالوصول إلى الهاتف ثم اضغط مرة أخرى")
            }
            open = { AdbUsb.open(usb, d) }
            where = "USB"
        } else {
            val (host, port) = AdbTcp.split(wifi.ifBlank { phoneOnWifi() ?: "" }, WIFI_ADB_PORT)
            if (host.isBlank()) return done("التابلت ليس على Wi-Fi: صِله بنقطة اتصال الهاتف أو اكتب عنوان الهاتف")
            open = { AdbTcp.open(host, port) }
            where = "Wi-Fi $host:$port"
        }
        val shown = when (command) { is Adb.Command.Tcpip -> "tcpip ${command.port}"; is Adb.Command.Shell -> "shell ${command.line}" }
        log.add("── ADB $where: ${shown.take(120)} ──")
        reply("ADB $where: جارٍ التنفيذ…")
        val overUsb = wifi == null
        if (overUsb) adbBusy = true
        adbWorker.execute {
            val text = try {
                val io = open()
                try {
                    val s = AdbSession(io, AdbUsb.key(ctx), "autobridge-emulator@tablet") { log.add(it) }
                    val ask = { main.post { done("اسمح بالتصحيح لهذا التابلت على الهاتف (اختر «السماح دائمًا»)") }; Unit }
                    when (val r = when (command) {
                        is Adb.Command.Tcpip -> {
                            // learn where the phone is on Wi-Fi while USB still works: Wi-Fi ADB and CarLife dial it later
                            (s.shell(Adb.ADDRESSES, askUser = ask, idleMs = 3_000) as? AdbSession.Result.Done)?.let { a ->
                                val ips = Adb.phoneAddresses(a.reply)
                                log.add("ADB: عناوين الهاتف ${ips.ifEmpty { listOf("لا شيء على Wi-Fi") }.joinToString()}")
                                ips.firstOrNull()?.let { savedPhoneIp = it }
                            }
                            s.tcpip(command.port, askUser = ask)
                        }
                        is Adb.Command.Shell -> s.shell(command.line, askUser = ask)
                    }) {
                        is AdbSession.Result.Done -> when (command) {
                            is Adb.Command.Tcpip -> "تم: ADB عبر Wi-Fi على المنفذ ${command.port}" +
                                (savedPhoneIp?.let { "\nعنوان الهاتف: $it — افصل الكابل واختر Wi-Fi في «أوامر ADB» واترك العنوان فارغًا" }
                                    ?: "\nالهاتف ليس على Wi-Fi: صِله بشبكة التابلت أو شغّل نقطة الاتصال") + "\n(${r.reply})"
                            is Adb.Command.Shell -> "تم ($where)" + if (r.reply.isEmpty()) "" else ":\n" + r.reply.takeLast(SHELL_SHOWN)
                        }
                        is AdbSession.Result.Failed -> "لم ينجح: ${r.why}"
                    }
                } finally {
                    io.close()
                }
            } catch (e: Exception) {
                "لم ينجح ($where): ${e.message ?: e.javaClass.simpleName}"
            }
            for (line in text.lines().take(40)) log.add("ADB: $line")
            main.post {
                if (overUsb) {
                    adbBusy = false
                    // tcpip restarts adbd: the phone drops off USB and comes back; switching it to AOA in that window
                    // gave sessions that died after 5-13 s (photo 05.12, ADR 0124)
                    adbSettleUntil = SystemClock.elapsedRealtime() + if (command is Adb.Command.Tcpip) ADB_RESTART_SETTLE_MS else ADB_SETTLE_MS
                }
                reply(text)
            }
        }
    }

    fun enableWifiAdb(done: (String) -> Unit) = adb(null, "tcpip $WIFI_ADB_PORT", done)

    /** The phone as this tablet sees it on Wi-Fi: the address typed for CarLife, else the gateway (the phone's hotspot). */
    fun phoneOnWifi(): String? = wifiHost?.takeIf { it.isNotBlank() } ?: savedPhoneIp ?: gateway()

    /** The phone's Wi-Fi address as it told us over USB ADB (kept across launches). */
    private var savedPhoneIp: String?
        get() = ctx.getSharedPreferences("emu", Context.MODE_PRIVATE).getString("phoneIp", null)
        set(v) { ctx.getSharedPreferences("emu", Context.MODE_PRIVATE).edit().putString("phoneIp", v).apply() }

    private fun gateway(): String? {
        @Suppress("DEPRECATION")
        val g = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager)
            ?.dhcpInfo?.gateway ?: 0
        return if (g == 0) null else "${g and 0xFF}.${g shr 8 and 0xFF}.${g shr 16 and 0xFF}.${g ushr 24}"
    }

    fun disconnect() {
        armed = false
        main.removeCallbacks(rescan)
        val e = engine
        if (e != null) e.stop("أنهى السائق الجلسة") else setPhase(Phase.IDLE, "")
    }

    /** The car left CarLife for its own screen / came back (the app went to background and back). */
    fun pause() { engine?.post { pause() } }
    fun resume() { engine?.post { resume() } }

    fun touch(action: Int, x: Int, y: Int) { engine?.post { touch(action, x, y) } }
    fun key(code: Int) { engine?.post { hardKey(code) } }
    fun voice() { engine?.post { voiceKey() } }

    fun attachSurface(s: Surface) {
        surface = s
        video.start(s)
    }

    fun detachSurface() {
        surface = null
        video.stop()
        firstPicture = false
    }

    fun release() {
        disconnect()
        try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}
        video.stop()
        audio.release()
        mic.stop()
        worker.shutdownNow()
        adbWorker.shutdownNow()
    }

    // ---------------- USB ----------------

    private fun scan() {
        main.removeCallbacks(rescan)
        if (!armed || engine != null || wifiHost != null) return
        val devices = usb.deviceList.values
        val acc = devices.firstOrNull { Aoa.isAccessory(it) }
        if (acc != null) return use(acc)
        val waitingSwitch = switchedAt > 0 && SystemClock.elapsedRealtime() - switchedAt < ACCESSORY_WAIT_MS
        if (waitingSwitch) {
            setPhase(Phase.WAITING_ACCESSORY, "اختر AutoBridge أو FT على الهاتف إن سُئلت… بانتظار وضع الملحق")
            main.postDelayed(rescan, 300)
            return
        }
        if (switchedAt > 0) {
            log.add("! لم يتحول الهاتف إلى ملحق خلال ${ACCESSORY_WAIT_MS / 1000} ث")
            switchedAt = 0
        }
        val phone = devices.firstOrNull { Aoa.looksLikePhone(it) }
        val settleLeft = adbSettleUntil - SystemClock.elapsedRealtime()
        if (phone != null && (adbBusy || settleLeft > 0)) {
            setPhase(Phase.WAITING_DEVICE, if (adbBusy) "أمر ADB قيد التنفيذ… CarLife بعده"
                else "الهاتف يعيد تشغيل ADB… CarLife بعد ${(settleLeft + 999) / 1000} ث")
            main.postDelayed(rescan, 500)
            return
        }
        if (phone != null) return use(phone)
        setPhase(Phase.WAITING_DEVICE, "بانتظار الهاتف على USB…")
        main.postDelayed(rescan, 1000)
    }

    private fun use(d: UsbDevice) {
        if (!usb.hasPermission(d)) {
            if (permissionFor == d.deviceName) return
            permissionFor = d.deviceName
            setPhase(Phase.PERMISSION, "اسمح للتابلت بالوصول إلى الهاتف")
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            usb.requestPermission(d, PendingIntent.getBroadcast(ctx, 0, Intent(ACTION_PERMISSION).setPackage(ctx.packageName), flags))
            return
        }
        if (Aoa.isAccessory(d)) {
            setPhase(Phase.SWITCHING, "فتح قناة CarLife…")
            worker.execute {
                try {
                    val link = Aoa.open(usb, d)
                    main.post { startEngine(link) }
                } catch (e: Exception) {
                    log.add("! ${e.message}")
                    main.post { retryLater("تعذر فتح الملحق: ${e.message}") }
                }
            }
            return
        }
        setPhase(Phase.SWITCHING, "تحويل الهاتف إلى وضع CarLife…")
        worker.execute {
            try {
                val conn = usb.openDevice(d) ?: throw java.io.IOException("تعذر فتح الهاتف")
                val v = try { Aoa.switchToAccessory(conn) } finally { conn.close() }
                log.add("USB: ${d.manufacturerName ?: ""} ${d.productName ?: ""} AOA v$v → وضع الملحق")
                main.post {
                    switchedAt = SystemClock.elapsedRealtime()
                    scan()
                }
            } catch (e: Exception) {
                log.add("! AOA: ${e.message}")
                main.post { retryLater(e.message ?: "فشل AOA") }
            }
        }
    }

    private fun retryLater(why: String) {
        if (!armed) return setPhase(Phase.IDLE, why)
        setPhase(Phase.WAITING_DEVICE, "$why · إعادة المحاولة…")
        main.postDelayed(rescan, 2000)
    }

    // ---------------- session ----------------

    private fun startEngine(link: com.autobridge.emulator.proto.LinkIo, via: String = "متصل عبر USB") {
        if (!armed || engine != null) {
            link.close()
            return
        }
        firstPicture = false
        lateinit var e: HuEngine
        e = HuEngine(profile, link, object : HuSession.Events {
            override fun state(s: HuSession.State, note: String) {
                main.post {
                    if (engine !== e) return@post
                    if (s == HuSession.State.ENDED) ended(e, note) else ui.sessionState(s, note)
                }
            }
            override fun log(line: String) = this@EmuController.log.add(line)
            override fun videoSize(w: Int, h: Int) {
                this@EmuController.video.size(w, h)
                main.post { ui.videoSize(w, h) }
            }
            override fun video(frame: ByteArray, idr: Boolean) = this@EmuController.video.frame(frame, idr)
            override fun audioInit(chan: Int, rate: Int, channels: Int) = this@EmuController.audio.init(chan, rate, channels, usage(chan))
            override fun audio(chan: Int, pcm: ByteArray, gain: Float) = this@EmuController.audio.write(chan, pcm, gain)
            override fun audioStop(chan: Int) = this@EmuController.audio.stop(chan)
            override fun mic(on: Boolean) {
                val m = this@EmuController.mic
                if (on && !m.start()) this@EmuController.log.add("! الميكروفون غير متاح (الإذن؟)")
                if (!on) m.stop()
                main.post { ui.mic(on) }
            }
            override fun nowPlaying(title: String?, artist: String?) { main.post { ui.nowPlaying(title, artist) } }
            override fun navigation(road: String?, remainMeters: Int?) { main.post { ui.navigation(road, remainMeters) } }
        }, strictAuth = false)
        engine = e
        engineStartedAt = SystemClock.elapsedRealtime()
        setPhase(Phase.CONNECTED, via)
        ui.videoSize(profile.width, profile.height)
        e.start()
        main.postDelayed(snapshotTick, 1000)
    }

    private fun ended(e: HuEngine, reason: String) {
        if (engine !== e) return
        engine = null
        main.removeCallbacks(snapshotTick)
        mic.stop()
        audio.release()
        ui.ended(reason, last)
        if (armed && autoReconnect) {
            switchedAt = 0
            val delay = backoff.nextDelayMs()
            setPhase(Phase.WAITING_DEVICE, "انتهت الجلسة: $reason · إعادة الاتصال بعد ${delay / 1000.0} ث…")
            if (wifiHost != null) main.postDelayed({ if (armed && engine == null) dialWifi() }, delay)
            else main.postDelayed(rescan, delay)
        } else {
            armed = false
            setPhase(Phase.IDLE, reason)
        }
    }

    private fun snap(e: HuEngine): Snapshot {
        val s = e.session
        val st = s.stats
        val now = System.currentTimeMillis()
        return Snapshot(e.profile, s.state, s.phone, s.authOk, s.videoW, s.videoH, st.fps(now), st.kbps(now), st.frames,
            st.idrFrames, st.maxGapMs, st.firstFrameMs, video.drops.get(), video.rendered.get(), st.micBytes, st.framesWhilePaused,
            SystemClock.elapsedRealtime() - engineStartedAt, IntArray(7) { st.received(it) }, IntArray(7) { st.sent(it) },
            st.resumeMs, HashMap(s.modules), s.subscribed)
    }

    private fun setPhase(p: Phase, text: String) {
        phase = p
        ui.phase(p, text)
    }

    private fun usage(chan: Int) = when (chan) {
        Ch.TTS -> AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
        Ch.VR -> AudioAttributes.USAGE_ASSISTANT
        else -> AudioAttributes.USAGE_MEDIA
    }

    companion object {
        const val ACTION_PERMISSION = "com.autobridge.emulator.USB_PERMISSION"
        const val ACCESSORY_WAIT_MS = 20_000L
        const val WIFI_DISCOVER_MS = 15_000
        const val WIFI_ADB_PORT = 5555
        const val SHELL_SHOWN = 2000
        /** Pause after an ADB shell command over USB before the phone may be switched to CarLife. */
        const val ADB_SETTLE_MS = 1_500L
        /** After `tcpip`: adbd restarts and the phone re-enumerates on USB within a few seconds. */
        const val ADB_RESTART_SETTLE_MS = 6_000L

        fun summary(s: Snapshot): String = buildString {
            append("${s.profile.label} · channel ${s.profile.channel}\n")
            append("الهاتف: ${s.phone.ifBlank { "?" }} · المصادقة: ${when (s.authOk) { true -> "OK"; false -> "FAIL"; null -> "—" }}\n")
            append("الفيديو ${s.videoW}×${s.videoH} · %.1f إطار/ث · %d kbit/s\n".format(s.fps, s.kbps))
            append("إطارات ${s.frames} (IDR ${s.idr}) · أطول فجوة ${s.maxGapMs} مللي ث · أول إطار ${s.firstFrameMs ?: "—"} مللي ث${s.resumeMs?.let { " · بعد الاستئناف $it مللي ث" } ?: ""}\n")
            append("ضائعة في المفكك ${s.drops} · أثناء الإيقاف ${s.framesWhilePaused} · ميكروفون ${s.micBytes / 1024} KB\n")
            append("المدة ${s.durationMs / 60000}:%02d\n".format(s.durationMs / 1000 % 60))
            if (s.modules.isNotEmpty()) append("وحدات الهاتف: " + s.modules.entries.joinToString(" ") { "${Module.name(it.key)}=${it.value}" } + "\n")
            append("بيانات للسيارة: " + (if (s.subscribed.isEmpty()) "—" else s.subscribed.joinToString { Module.subscribeName(it) }) + "\n")
            append("الرسائل ← " + (1..6).joinToString(" ") { "${Ch.name(it)}=${s.rx[it]}" } + "\n")
            append("الرسائل → " + (1..6).joinToString(" ") { "${Ch.name(it)}=${s.tx[it]}" })
        }
    }
}
