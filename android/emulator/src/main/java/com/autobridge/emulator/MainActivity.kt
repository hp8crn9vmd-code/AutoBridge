package com.autobridge.emulator

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.autobridge.emulator.EmuController.Phase
import com.autobridge.emulator.proto.Ch
import com.autobridge.emulator.proto.HardKey
import com.autobridge.emulator.proto.HuProfile
import com.autobridge.emulator.proto.HuSession
import com.autobridge.emulator.proto.Module
import com.autobridge.emulator.ui.Glass
import com.autobridge.emulator.ui.Glass.dp

/**
 * The tablet as a car screen: home (connect over USB, pick the car), session (the phone's CarLife picture full screen,
 * touch, the car's wheel keys) and diagnostics (live counters, protocol log, export). Layout in code, Arabic RTL.
 */
class MainActivity : Activity(), EmuController.Ui {
    private lateinit var ctl: EmuController
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("emu", Context.MODE_PRIVATE) }

    private lateinit var root: FrameLayout
    private lateinit var home: View
    private lateinit var session: FrameLayout
    private lateinit var diag: View

    // home
    private lateinit var statusText: TextView
    private lateinit var statusPill: TextView
    private lateinit var startBtn: TextView
    private lateinit var chips: LinearLayout
    private lateinit var profileText: TextView
    private lateinit var lastText: TextView
    private lateinit var topLink: TextView

    // session
    private lateinit var videoBox: FrameLayout
    /** Outline of the car's CarLife window when the profile has one (e:NS1). */
    private lateinit var windowFrame: View
    private lateinit var surfaceView: SurfaceView
    private lateinit var sessionPill: TextView
    private lateinit var micBubble: TextView
    private lateinit var waitText: TextView
    private lateinit var keyBar: LinearLayout
    private lateinit var playKey: TextView

    // diag
    private lateinit var statViews: List<TextView>
    private lateinit var channelText: TextView
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var pauseBtn: TextView

    private var profile: HuProfile = HuProfile.AUTO
    private var videoW = 1280
    private var videoH = 720
    private var playing = true
    private var paused = false
    private var lastMoveAt = 0L
    private var logVersion = -1L
    private var lastSnap: EmuController.Snapshot? = null
    /** Song or next turn from the phone: shown in the top pill next to the counters. */
    private var info: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        profile = HuProfile.byId(prefs.getString("profile", null))
        ctl = EmuController(applicationContext, this)
        root = FrameLayout(this).apply {
            setBackgroundColor(Glass.BG)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        home = buildHome()
        session = buildSession()
        diag = buildDiag()
        root.addView(home)
        root.addView(session)
        root.addView(diag)
        setContentView(root)
        immersive()
        show(home)
        phase(Phase.IDLE, "")
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        // opened by the system for an attached phone / accessory: go straight to connecting
        if (intent?.action == "android.hardware.usb.action.USB_DEVICE_ATTACHED") main.post { connect() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == "android.hardware.usb.action.USB_DEVICE_ATTACHED" && !ctl.running) connect()
    }

    override fun onStart() {
        super.onStart()
        if (paused) {
            paused = false
            ctl.resume()
        }
    }

    override fun onStop() {
        super.onStop()
        // the driver left CarLife for the car's own screen
        if (ctl.running && !isFinishing) {
            paused = true
            ctl.pause()
        }
    }

    override fun onDestroy() {
        ctl.release()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Deprecated("Activity back")
    override fun onBackPressed() {
        when {
            diag.visibility == View.VISIBLE -> show(if (ctl.running) session else home)
            session.visibility == View.VISIBLE -> ctl.key(HardKey.BACK)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // a keyboard or a real wheel-key box on the tablet: forward media keys as the car's wheel keys
        if (ctl.running && event.action == KeyEvent.ACTION_DOWN) {
            val code = when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_NEXT -> HardKey.SEEK_ADD
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> HardKey.SEEK_SUB
                KeyEvent.KEYCODE_MEDIA_PLAY -> HardKey.MEDIA_START
                KeyEvent.KEYCODE_MEDIA_PAUSE -> HardKey.MEDIA_STOP
                KeyEvent.KEYCODE_CALL -> HardKey.PHONE_CALL
                KeyEvent.KEYCODE_ENDCALL -> HardKey.PHONE_END
                KeyEvent.KEYCODE_VOICE_ASSIST -> -1
                else -> 0
            }
            if (code == -1) { ctl.voice(); return true }
            if (code != 0) { ctl.key(code); return true }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------- actions ----------------

    /** Phone address on the hotspot / same network; empty = wait for the phone's beacon. */
    private fun askWifi() {
        val field = android.widget.EditText(this).apply {
            hint = "عنوان الهاتف، أو فارغ للبحث"
            setText(prefs.getString("wifiHost", ""))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("CarLife عبر Wi-Fi")
            .setMessage("اتصل بنقطة اتصال الهاتف أو بالشبكة نفسها، وشغّل الاتصال اللاسلكي في AutoBridge.")
            .setView(field)
            .setPositiveButton("اتصال") { _, _ ->
                val host = field.text.toString().trim()
                prefs.edit().putString("wifiHost", host).apply()
                ctl.connectWifi(sized(profile), host)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /**
     * ADR 0114: the tablet as the computer, over USB or Wi-Fi ADB. The command is typed as on a computer, so FT's
     * "computer command" for its helper pastes as is; presets cover what AutoBridge and FT ask a computer for.
     */
    private fun askAdb() {
        val pad = dp(this, 20f)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val via = android.widget.RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
        val usbBtn = android.widget.RadioButton(this).apply { id = View.generateViewId(); text = "USB" }
        val wifiBtn = android.widget.RadioButton(this).apply { id = View.generateViewId(); text = "Wi-Fi" }
        via.addView(usbBtn); via.addView(wifiBtn)
        via.check(if (prefs.getBoolean("adbWifi", false)) wifiBtn.id else usbBtn.id)
        val host = android.widget.EditText(this).apply {
            hint = "عنوان الهاتف (فارغ = نقطة اتصال الهاتف)"
            setText(prefs.getString("adbHost", ""))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val command = android.widget.EditText(this).apply {
            hint = "مثل: tcpip 5555 أو adb shell \"…\""
            setText(prefs.getString("adbCommand", "tcpip 5555"))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        fun syncHost() { host.visibility = if (via.checkedRadioButtonId == wifiBtn.id) View.VISIBLE else View.GONE }
        via.setOnCheckedChangeListener { _, _ -> syncHost() }
        syncHost()
        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((label, line) in ADB_PRESETS) presets.addView(android.widget.Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { command.setText(line) }
        })
        box.addView(via)
        box.addView(host)
        box.addView(command)
        box.addView(HorizontalScrollView(this).apply { addView(presets) })
        android.app.AlertDialog.Builder(this)
            .setTitle("التابلت كحاسوب: ADB")
            .setMessage("USB: فعّل تصحيح USB على الهاتف. Wi-Fi: بعد tcpip 5555 والتابلت على شبكة الهاتف.")
            .setView(box)
            .setPositiveButton("تنفيذ") { _, _ ->
                val wifi = via.checkedRadioButtonId == wifiBtn.id
                val line = command.text.toString()
                prefs.edit().putBoolean("adbWifi", wifi).putString("adbHost", host.text.toString().trim()).putString("adbCommand", line).apply()
                ctl.adb(if (wifi) host.text.toString().trim() else null, line, ::adbReply)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** ADB answers always show (a toast while it runs, a dialog at the end): the status line is hidden in a session. */
    private fun adbReply(r: String) {
        if (isFinishing) return
        if (r.startsWith("ADB ") || r.startsWith("اسمح بالتصحيح")) {
            android.widget.Toast.makeText(this, r, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        android.app.AlertDialog.Builder(this).setTitle("ADB").setMessage(r).setPositiveButton("حسنًا", null).show()
    }

    private fun connect() {
        val p = sized(profile)
        ctl.connect(p)
    }

    /** "This screen" asks for the video area of the session view. */
    private fun sized(p: HuProfile): HuProfile {
        if (!p.fitScreen) return p
        val w = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = (root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) - dp(this, BAR_DP)
        val (fw, fh) = HuProfile.fit(w, h)
        return p.withSize(fw, fh)
    }

    private fun pick(p: HuProfile) {
        if (ctl.running) return
        profile = p
        prefs.edit().putString("profile", p.id).apply()
        renderChips()
    }

    private fun show(v: View) {
        for (x in listOf(home, session, diag)) x.visibility = if (x === v) View.VISIBLE else View.GONE
        if (v === diag) refreshDiag()
    }

    private fun immersive() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }

    // ---------------- EmuController.Ui ----------------

    override fun phase(p: Phase, text: String) {
        val (label, color) = when (p) {
            Phase.IDLE -> "USB · غير متصل" to Glass.WARN
            Phase.WAITING_DEVICE -> "USB · بانتظار الهاتف" to Glass.WARN
            Phase.PERMISSION -> "USB · بانتظار الإذن" to Glass.WARN
            Phase.SWITCHING, Phase.WAITING_ACCESSORY -> "USB · تحويل الهاتف" to Glass.ACCENT
            Phase.CONNECTED -> "USB · متصل" to Glass.OK
        }
        topLink.text = "●  $label"
        topLink.setTextColor(color)
        statusPill.text = text.ifBlank { "اضغط «بدء الاتصال» بعد توصيل الهاتف" }
        statusText.text = when (p) {
            Phase.IDLE -> "وصّل الهاتف بالكابل لعرض AutoBridge أو FT"
            Phase.CONNECTED -> "تطبيق الهاتف متصل"
            else -> "جارٍ الاتصال بالهاتف…"
        }
        startBtn.text = if (p == Phase.IDLE) "بدء الاتصال" else "إلغاء"
        if (p == Phase.CONNECTED) {
            waitText.text = "بانتظار تطبيق الهاتف…"
            waitText.visibility = View.VISIBLE
            show(session)
        }
    }

    override fun sessionState(s: HuSession.State, note: String) {
        sessionPill.text = "${profile.title} · $note"
        waitText.text = if (s == HuSession.State.AUTHENTICATING) "$note…" else note
    }

    override fun videoSize(w: Int, h: Int) {
        videoW = w
        videoH = h
        fitVideo()
    }

    override fun firstPicture() {
        waitText.visibility = View.GONE
    }

    override fun mic(on: Boolean) {
        micBubble.visibility = if (on) View.VISIBLE else View.GONE
        micBubble.text = "🎤  الميكروفون يستمع"
    }

    override fun micLevel(level: Int) {
        if (micBubble.visibility == View.VISIBLE) micBubble.text = "🎤  الميكروفون يستمع  " + "▮".repeat((level / 12).coerceIn(0, 8))
    }

    override fun nowPlaying(title: String?, artist: String?) {
        info = if (title.isNullOrBlank()) null else "♪ $title${if (artist.isNullOrBlank()) "" else " — $artist"}"
        info?.let { sessionPill.text = it }
    }

    override fun navigation(road: String?, remainMeters: Int?) {
        if (!road.isNullOrBlank()) info = "➜ $road${if (remainMeters != null) " · $remainMeters م" else ""}"
        info?.let { sessionPill.text = it }
    }

    override fun snapshot(s: EmuController.Snapshot) {
        lastSnap = s
        sessionPill.text = "${s.profile.title} · ${s.videoW}×${s.videoH} · %.0f إطار/ث".format(s.fps) +
            (if (s.state == HuSession.State.PAUSED) " · متوقف" else "") + (info?.let { "  ·  $it" } ?: "")
        if (diag.visibility == View.VISIBLE) refreshDiag()
    }

    override fun ended(reason: String, last: EmuController.Snapshot?) {
        micBubble.visibility = View.GONE
        paused = false
        info = null
        if (last != null) {
            lastSnap = last
            renderLast(last)
        }
        statusPill.text = reason
        if (session.visibility == View.VISIBLE) show(home)
    }

    // ---------------- home ----------------

    private fun buildHome(): View {
        val c = this
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(c, 28f)
            setPadding(p, dp(c, 20f), p, p)
        }
        // top bar
        val top = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Glass.text(c, "STREAM CarLife 2.0", 15f, Glass.MUTED), Glass.lp(0, -2, 1f))
        topLink = Glass.text(c, "", 15f, Glass.WARN, true)
        top.addView(topLink, Glass.lp(-2, -2))
        col.addView(top, Glass.lp().apply { bottomMargin = dp(c, 18f) })

        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        // connect card
        val card = Glass.card(c, 28f)
        card.addView(Glass.text(c, "CarLife", 15f, Glass.ACCENT, true))
        statusText = Glass.text(c, "", 26f, Glass.TEXT, true)
        card.addView(statusText, Glass.lp().apply { topMargin = dp(c, 6f); bottomMargin = dp(c, 16f) })
        listOf("وصّل الهاتف بمنفذ USB في التابلت (كابل بيانات)", "اسمح للتابلت بالوصول إلى الهاتف",
            "اختر AutoBridge أو FT على الهاتف عند السؤال").forEachIndexed { i, s ->
            card.addView(Glass.text(c, "${i + 1}   $s", 16f, Glass.TEXT2), Glass.lp().apply { bottomMargin = dp(c, 10f) })
        }
        val actions = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        startBtn = Glass.button(c, "بدء الاتصال", true) {
            if (ctl.phase == Phase.IDLE) connect() else ctl.disconnect()
        }
        actions.addView(startBtn, Glass.lp(-2, -2).apply { marginEnd = dp(c, 14f) })
        statusPill = Glass.pill(c)
        actions.addView(statusPill, Glass.lp(0, -2, 1f))
        card.addView(actions, Glass.lp().apply { topMargin = dp(c, 12f) })
        // ADR 0113: CarLife over Wi-Fi (tcp6) and the tablet as the computer for `adb tcpip 5555`
        val more = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        more.addView(Glass.button(c, "عبر Wi-Fi", false) { if (ctl.phase == Phase.IDLE) askWifi() else ctl.disconnect() },
            Glass.lp(-2, -2).apply { marginEnd = dp(c, 14f) })
        more.addView(Glass.button(c, "تفعيل ADB لاسلكي", false) { ctl.enableWifiAdb(::adbReply) },
            Glass.lp(-2, -2).apply { marginEnd = dp(c, 14f) })
        more.addView(Glass.button(c, "أوامر ADB", false) { askAdb() }, Glass.lp(-2, -2))
        card.addView(more, Glass.lp().apply { topMargin = dp(c, 12f) })
        row.addView(card, Glass.lp(0, -2, 1.25f).apply { marginEnd = dp(c, 18f) })

        // side: profile + last session
        val side = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val pc = Glass.card(c)
        pc.addView(Glass.text(c, "شاشة السيارة المحاكاة", 14f, Glass.MUTED))
        profileText = Glass.text(c, "", 20f, Glass.TEXT, true)
        pc.addView(profileText, Glass.lp().apply { topMargin = dp(c, 4f); bottomMargin = dp(c, 12f) })
        chips = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        pc.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        side.addView(pc, Glass.lp().apply { bottomMargin = dp(c, 18f) })
        val lc = Glass.card(c)
        lc.addView(Glass.text(c, "آخر جلسة", 14f, Glass.MUTED))
        lastText = Glass.text(c, "لا توجد جلسة بعد", 16f, Glass.TEXT2)
        lc.addView(lastText, Glass.lp().apply { topMargin = dp(c, 6f); bottomMargin = dp(c, 12f) })
        lc.addView(Glass.button(c, "التشخيص والسجل", false) { show(diag) }, Glass.lp(-2, -2))
        side.addView(lc)
        row.addView(side, Glass.lp(0, -2, 1f))
        col.addView(row)
        renderChips()
        return ScrollView(c).apply { addView(col); isFillViewport = true }
    }

    private fun renderChips() {
        chips.removeAllViews()
        for (p in HuProfile.ALL) {
            val label = if (p.fitScreen) p.title else "${p.title.substringBefore(" (")} ${p.width}×${p.height}"
            chips.addView(Glass.chip(this, label, p.id == profile.id) { pick(p) },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(this@MainActivity, 8f) })
        }
        val p = sized(profile)
        profileText.text = "${p.title}\n${p.width} × ${p.height} · ${p.fps} إطارًا · CarLife 2.0"
    }

    private fun renderLast(s: EmuController.Snapshot) {
        lastText.text = "%.1f إطار/ث · أول إطار %s مللي ث\nإطارات ضائعة %d · أطول فجوة %d مللي ث\nالمدة %d:%02d".format(
            s.fps, s.firstFrameMs?.toString() ?: "—", s.drops, s.maxGapMs, s.durationMs / 60000, s.durationMs / 1000 % 60)
    }

    // ---------------- session ----------------

    private fun buildSession(): FrameLayout {
        val c = this
        val f = FrameLayout(c).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        videoBox = FrameLayout(c)
        surfaceView = SurfaceView(c)
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) = ctl.attachSurface(h.surface)
            override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hh: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) = ctl.detachSurface()
        })
        surfaceView.setOnTouchListener { v, e -> onVideoTouch(v, e) }
        windowFrame = View(c).apply {
            background = android.graphics.drawable.GradientDrawable().apply { setStroke(dp(c, 1.5f), 0x66FFFFFF) }
            visibility = View.GONE
        }
        videoBox.addView(windowFrame, FrameLayout.LayoutParams(0, 0))
        videoBox.addView(surfaceView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        videoBox.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVideo() }
        waitText = Glass.text(c, "بانتظار تطبيق الهاتف…", 20f, Glass.TEXT2).apply { gravity = Gravity.CENTER }
        videoBox.addView(waitText, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        col.addView(videoBox, Glass.lp(-1, 0, 1f))
        keyBar = buildKeyBar()
        col.addView(keyBar, Glass.lp(-1, dp(c, BAR_DP)))
        f.addView(col, FrameLayout.LayoutParams(-1, -1))

        sessionPill = Glass.pill(c).apply { setOnClickListener { show(diag) } }
        f.addView(sessionPill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(c, 10f) })
        micBubble = Glass.pill(c).apply { visibility = View.GONE; setTextColor(Glass.ACCENT) }
        f.addView(micBubble, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(c, BAR_DP + 14f)
        })
        return f
    }

    private fun buildKeyBar(): LinearLayout {
        val c = this
        val bar = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF0060A12.toInt())
            layoutDirection = View.LAYOUT_DIRECTION_LTR   // wheel keys in the car's order
        }
        fun key(glyph: String, hint: String, long: (() -> Unit)? = null, tap: () -> Unit): TextView =
            Glass.text(c, glyph, 22f, Glass.TEXT).apply {
                gravity = Gravity.CENTER
                contentDescription = hint
                background = Glass.bg(c, 18f, 0x0FFFFFFF, 0x1FFFFFFF)
                setOnClickListener { tap() }
                if (long != null) setOnLongClickListener { long(); true }
                bar.addView(this, LinearLayout.LayoutParams(dp(c, 60f), dp(c, 56f)).apply {
                    marginStart = dp(c, 6f); marginEnd = dp(c, 6f)
                })
            }
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        key("⌂", "الرئيسية", long = { show(diag) }) { ctl.key(HardKey.HOME) }
        key("↩", "رجوع") { ctl.key(HardKey.BACK) }
        key("🎤", "المساعد الصوتي") { ctl.voice() }
        key("⏮", "السابق") { ctl.key(HardKey.SEEK_SUB) }
        playKey = key("⏯", "تشغيل/إيقاف") {
            playing = !playing
            ctl.key(if (playing) HardKey.MEDIA_START else HardKey.MEDIA_STOP)
        }
        key("⏭", "التالي") { ctl.key(HardKey.SEEK_ADD) }
        key("🔉", "خفض الصوت") { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
        key("🔊", "رفع الصوت") { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
        key("📞", "اتصال (مطولًا: إنهاء)", long = { ctl.key(HardKey.PHONE_END) }) { ctl.key(HardKey.PHONE_CALL) }
        return bar
    }

    /** Letterbox the video with the phone's aspect ratio: in the whole box, or in the car's window (e:NS1). */
    private fun fitVideo() {
        val bw = videoBox.width
        val bh = videoBox.height
        if (bw <= 0 || bh <= 0 || videoW <= 0 || videoH <= 0) return
        val aspect = profile.windowAspect
        val win = HuProfile.window(bw, bh, aspect)
        val wf = windowFrame.layoutParams as FrameLayout.LayoutParams
        if (wf.width != win.w || wf.height != win.h || wf.leftMargin != win.x || wf.topMargin != win.y) {
            wf.width = win.w
            wf.height = win.h
            wf.leftMargin = win.x
            wf.topMargin = win.y
            windowFrame.layoutParams = wf
        }
        windowFrame.visibility = if (aspect > 0f) View.VISIBLE else View.GONE
        val p = HuProfile.picture(bw, bh, videoW, videoH, aspect)
        val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
        if (lp.width == p.w && lp.height == p.h && lp.leftMargin == p.x && lp.topMargin == p.y) return
        lp.width = p.w
        lp.height = p.h
        lp.gravity = Gravity.TOP or Gravity.START
        lp.leftMargin = p.x
        lp.topMargin = p.y
        surfaceView.layoutParams = lp
    }

    private fun onVideoTouch(v: View, e: MotionEvent): Boolean {
        val action = when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> 0
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1
            MotionEvent.ACTION_MOVE -> 2
            else -> return true
        }
        if (action == 2) {
            val now = SystemClock.uptimeMillis()
            if (now - lastMoveAt < MOVE_MS) return true
            lastMoveAt = now
        }
        ctl.touch(action, pixel(e.getX(0), v.width, videoW), pixel(e.getY(0), v.height, videoH))
        return true
    }

    // ---------------- diagnostics ----------------

    private fun buildDiag(): View {
        val c = this
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(c, 24f)
            setPadding(p, dp(c, 18f), p, p)
        }
        val top = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Glass.text(c, "التشخيص", 24f, Glass.TEXT, true), Glass.lp(0, -2, 1f))
        pauseBtn = Glass.button(c, "إيقاف مؤقت", false) {
            if (!ctl.running) return@button
            paused = !paused
            if (paused) ctl.pause() else ctl.resume()
            pauseBtn.text = if (paused) "استئناف" else "إيقاف مؤقت"
        }
        top.addView(pauseBtn, Glass.lp(-2, -2).apply { marginEnd = dp(c, 10f) })
        top.addView(Glass.button(c, "تصدير السجل", false) { export() }, Glass.lp(-2, -2).apply { marginEnd = dp(c, 10f) })
        top.addView(Glass.button(c, "نسخ الملخص", false) { copySummary() }, Glass.lp(-2, -2).apply { marginEnd = dp(c, 10f) })
        top.addView(Glass.button(c, "إغلاق", true) { show(if (ctl.running) session else home) }, Glass.lp(-2, -2))
        col.addView(top, Glass.lp().apply { bottomMargin = dp(c, 16f) })

        val grid = GridLayout(c).apply { columnCount = 3 }
        val names = listOf("إطار/ث", "kbit/s", "الإطارات (IDR)", "أطول فجوة", "أول إطار", "ضائعة في المفكك",
            "أثناء الإيقاف", "الميكروفون", "المدة")
        statViews = names.map { n ->
            val cell = Glass.card(c, 14f)
            cell.addView(Glass.text(c, n, 13f, Glass.MUTED))
            val v = Glass.text(c, "—", 22f, Glass.TEXT, true)
            cell.addView(v)
            grid.addView(cell, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0
                setMargins(dp(c, 5f), dp(c, 5f), dp(c, 5f), dp(c, 5f))
            })
            v
        }
        col.addView(grid)
        channelText = Glass.text(c, "", 14f, Glass.TEXT2).apply { typeface = Typeface.MONOSPACE; textDirection = View.TEXT_DIRECTION_LTR }
        col.addView(channelText, Glass.lp().apply { topMargin = dp(c, 12f); bottomMargin = dp(c, 12f) })

        val logCard = Glass.card(c, 14f)
        logText = Glass.text(c, "", 12f, Glass.TEXT2).apply {
            typeface = Typeface.MONOSPACE
            textDirection = View.TEXT_DIRECTION_LTR
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(c).apply { addView(logText) }
        logCard.addView(logScroll, Glass.lp(-1, -1))
        col.addView(logCard, Glass.lp(-1, 0, 1f))
        return col
    }

    private fun refreshDiag() {
        val s = lastSnap
        if (s != null) {
            val vals = listOf("%.1f".format(s.fps), "${s.kbps}", "${s.frames} (${s.idr})", "${s.maxGapMs} مللي ث",
                (s.firstFrameMs?.let { "$it مللي ث" } ?: "—") + (s.resumeMs?.let { " · ⟲$it" } ?: ""), "${s.drops}", "${s.framesWhilePaused}", "${s.micBytes / 1024} KB",
                "%d:%02d".format(s.durationMs / 60000, s.durationMs / 1000 % 60))
            statViews.forEachIndexed { i, v -> v.text = vals[i] }
            channelText.text = "${s.phone.ifBlank { "?" }} · auth=${s.authOk ?: "—"} · ${s.videoW}x${s.videoH} · ${s.state}\n" +
                "rx " + (1..6).joinToString("  ") { "${Ch.name(it)} ${s.rx[it]}" } + "\n" +
                "tx " + (1..6).joinToString("  ") { "${Ch.name(it)} ${s.tx[it]}" } + "\n" +
                "modules " + (if (s.modules.isEmpty()) "—" else s.modules.entries.joinToString(" ") { "${Module.name(it.key)}=${it.value}" }) +
                "  ·  subscribed " + (if (s.subscribed.isEmpty()) "—" else s.subscribed.joinToString(",") { Module.subscribeName(it) })
        }
        pauseBtn.text = if (paused) "استئناف" else "إيقاف مؤقت"
        if (ctl.log.version != logVersion) {
            logVersion = ctl.log.version
            logText.text = ctl.log.tail(LOG_LINES).joinToString("\n")
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun summaryText(): String {
        val s = lastSnap ?: return "لا توجد جلسة بعد"
        return "CarLife HU emulator ${BuildConfig.VERSION_NAME}\n" + EmuController.summary(s)
    }

    private fun copySummary() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("CarLife summary", summaryText()))
        statusPill.text = "نُسخ الملخص"
    }

    private fun export() {
        val text = summaryText() + "\n\n" + ctl.log.all()
        val f = java.io.File(getExternalFilesDir(null) ?: filesDir, "carlife-emu-${System.currentTimeMillis() / 1000}.log")
        try { f.writeText(text) } catch (_: Exception) {}
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, f.name)
            putExtra(Intent.EXTRA_TEXT, if (text.length > EXPORT_MAX) text.takeLast(EXPORT_MAX) else text)
        }
        try { startActivity(Intent.createChooser(send, "تصدير السجل")) } catch (_: Exception) {}
    }

    companion object {
        /** What AutoBridge and FT ask a computer for. FT's helper needs its own token: paste FT's "computer command". */
        val ADB_PRESETS = listOf(
            "تفعيل Wi-Fi ADB" to "tcpip 5555",
            "فتح AutoBridge" to "am start -n com.autobridge.app/.MainActivity",
            "فتح FT" to "monkey -p app.ft -c android.intent.category.LAUNCHER 1",
            "حالة الهاتف" to "getprop ro.product.model; getprop ro.build.version.release; getprop service.adb.tcp.port",
        )
        const val BAR_DP = 84f
        const val MOVE_MS = 16L
        const val LOG_LINES = 400
        const val EXPORT_MAX = 400_000

        /** View position to a video pixel: both edges map to the edge pixels. */
        fun pixel(pos: Float, viewExtent: Int, videoExtent: Int): Int {
            if (viewExtent <= 1 || videoExtent <= 1) return 0
            val p = Math.round(pos * (videoExtent - 1) / (viewExtent - 1))
            return p.coerceIn(0, videoExtent - 1)
        }
    }
}
