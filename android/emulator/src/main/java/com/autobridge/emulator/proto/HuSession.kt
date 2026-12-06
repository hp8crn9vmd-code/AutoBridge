package com.autobridge.emulator.proto

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The head unit's side of one CarLife 2.0 session, as a real car does it (pc-headunit/carlife_hu.py is the reference):
 * HU_PROTOCOL_VERSION on connect; on MD_INFO the init burst (STATISTIC_INFO, HU_INFO, HU_AUTHEN_REQUEST, 1804C,
 * VIDEO_ENCODER_INIT, feature config, START); auth check; VIDEO_HEARTBEAT every second; pause/resume; touch, wheel keys,
 * voice key; car microphone to the phone on MIC_RECORD_*; audio channels with ducking; MEDIA_INFO / navigation.
 *
 * Transport-free: [send] gets inner messages, [onInner] is fed what the phone sent. Not thread-safe: callers serialise.
 */
class HuSession(
    val profile: HuProfile,
    private val send: (chan: Int, inner: ByteArray) -> Unit,
    private val events: Events = object : Events {},
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val randomValue: () -> String = { "2.0;" + SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(Date()) },
    /**
     * true: a wrong MD_AUTHEN_RESPONSE ends the session (AutoBridge must pass). false: logged and shown as auth=false, the
     * session goes on as most cars do, so phone apps that answer best-effort (FT echoes the random) still project.
     */
    private val strictAuth: Boolean = true,
) {
    enum class State { IDLE, WAIT_MD_INFO, AUTHENTICATING, NEGOTIATING, STREAMING, PAUSED, ENDED }

    interface Events {
        fun state(s: State, note: String) {}
        fun log(line: String) {}
        /** The size the phone agreed to (INIT_DONE): the decoder and touch mapping follow it. */
        fun videoSize(w: Int, h: Int) {}
        fun video(frame: ByteArray, idr: Boolean) {}
        fun audioInit(chan: Int, rate: Int, channels: Int) {}
        /** PCM16 for MEDIA/TTS/VR with the gain the head unit applies (ducking under speech). */
        fun audio(chan: Int, pcm: ByteArray, gain: Float) {}
        fun audioStop(chan: Int) {}
        fun mic(on: Boolean) {}
        fun nowPlaying(title: String?, artist: String?) {}
        fun navigation(road: String?, remainMeters: Int?) {}
        /** The session cannot go on (auth failed, protocol error, phone left, quirk tripped). */
        fun failed(reason: String) {}
    }

    var state = State.IDLE
        private set
    val stats = Stats()
    var videoW = profile.width
        private set
    var videoH = profile.height
        private set
    var authOk: Boolean? = null
        private set
    var phone: String = ""
        private set
    /** Last MODULE_STATUS per phone module (moduleID -> statusID). */
    val modules = java.util.TreeMap<Int, Int>()
    /** Data the phone agreed to send (CARLIFE_DATA_SUBSCRIBE_DONE). */
    var subscribed: List<Int> = emptyList()
        private set

    private var t0 = 0L
    private var brand = ""
    private var model = ""
    private var sdk = ""
    private var random: String? = null
    private var authSentAt = 0L
    /** The auth step is over and the session may go on: passed, or wrong but accepted ([strictAuth] off). */
    private var authPassed = false
    private var gotMdInfo = false
    private val contentCrypto = HuContentCrypto()
    private var contentRequestedAt: Long? = null
    private var contentReady = false
    private var initDone = false
    private var startSent = false
    private var lastHeartbeat = 0L
    private var pausedAt = 0L
    private var lastPhoneVideoAt = 0L
    /** Last inbound message on any channel; [silenceLogged] - «phone silent» already written for this gap. */
    private var lastPhoneAt = 0L
    private var silenceLogged = false
    private var micOn = false
    private val voiceOpen = HashSet<Int>()
    private var voiceEndedAt = 0L

    // ---------------- lifecycle ----------------

    fun start() {
        check(state == State.IDLE) { "session already started" }
        t0 = clock()
        lastHeartbeat = t0
        setState(State.WAIT_MD_INFO, "بانتظار تطبيق الهاتف")
        cmd(Msg.HU_PROTOCOL_VERSION, Pb.join(Pb.int(1, 4), Pb.int(2, 2)))
    }

    /** Called about every 100 ms: heartbeat, auth timeout, quirks. */
    fun tick() {
        if (state == State.IDLE || state == State.ENDED) return
        val now = clock()
        if (profile.requireContentEncryption && !contentReady && contentRequestedAt?.let { now - it >= AUTH_TIMEOUT_MS } == true) {
            fail("Content encryption negotiation timeout")
            return
        }
        // no heartbeat before the phone's app has spoken: an AOA write blocks until the app opens the accessory, and
        // a queue of heartbeats behind the protocol version only fills the phone's USB buffer (photo 05.12, ADR 0124)
        if (lastPhoneAt > 0 && now - lastHeartbeat >= HEARTBEAT_MS) {
            lastHeartbeat = now
            send(Ch.VIDEO, Frames.dataInner(Msg.VIDEO_HEARTBEAT))
            stats.tx(Ch.VIDEO)
        }
        if (random != null && authSentAt > 0 && now - authSentAt >= AUTH_TIMEOUT_MS) {
            authSentAt = 0
            log("AUTH NO RESPONSE in ${AUTH_TIMEOUT_MS / 1000} s")
        }
        if (live() && lastPhoneAt > 0 && !silenceLogged && now - lastPhoneAt >= PHONE_SILENCE_LOG_MS) {
            // a real head unit keeps waiting; the log line marks a phone-side stall (app frozen, encoder stuck)
            silenceLogged = true
            log("no data from the phone for ${(now - lastPhoneAt) / 1000} s (${state.name})")
        }
        if (state == State.PAUSED && profile.pauseSilenceLimitMs > 0) {
            val quiet = now - maxOf(pausedAt, lastPhoneVideoAt)
            if (quiet >= profile.pauseSilenceLimitMs) fail("${profile.title}: ${quiet} ms paused without VIDEO_HEARTBEAT from the phone, the car drops USB")
        }
    }

    fun end(reason: String) {
        if (state == State.ENDED) return
        contentCrypto.close()
        log("session ended: $reason")
        setState(State.ENDED, reason)
    }

    // ---------------- from the phone ----------------

    fun onInner(chan: Int, inner: ByteArray) {
        if (state == State.ENDED) return
        val raw = Frames.parseInner(chan, inner)
        val m = try {
            if (raw != null && profile.requireContentEncryption && contentCrypto.hasKey) {
                require(!raw.truncated)
                Message(chan, raw.type, contentCrypto.decrypt(raw.body), raw.time)
            } else raw
        } catch (_: Exception) {
            fail("Encrypted phone packet rejected")
            return
        }
        if (m == null) {
            log("← ${Ch.name(chan)} short inner ${inner.size} B")
            return
        }
        stats.rx(chan, m.type)
        val now = clock()
        lastPhoneAt = now
        if (silenceLogged) { silenceLogged = false; log("phone talks again") }
        if (profile.requireContentEncryption && !contentReady && chan != Ch.CMD && m.body.isNotEmpty()) {
            fail("Content arrived before encryption ready")
            return
        }
        if (chan == Ch.VIDEO) {
            lastPhoneVideoAt = now
            when (m.type) {
                Msg.VIDEO_DATA -> onVideo(m.body, now)
                Msg.VIDEO_HEARTBEAT -> {}
                else -> log("← VIDEO ${Msg.name(m.type)} ${m.body.size} B")
            }
            return
        }
        if (chan == Ch.MEDIA || chan == Ch.TTS || chan == Ch.VR) {
            onAudio(chan, m)
            return
        }
        if (m.type != Msg.MEDIA_PROGRESS_BAR) {
            val detail = if (m.type == Msg.MD_AES_KEY_SEND_REQUEST || contentCrypto.hasKey) "${m.body.size} B" else Pb.render(m.body)
            log("← ${Ch.name(chan)} ${Msg.name(m.type)} $detail${if (m.truncated) " TRUNCATED" else ""}")
        }
        if (chan != Ch.CMD) return
        when (m.type) {
            Msg.MD_INFO -> onMdInfo(m.body)
            Msg.MD_AUTHEN_RESPONSE -> onAuthResponse(m.body)
            Msg.VIDEO_ENCODER_INIT_DONE -> {
                if (profile.requireContentEncryption && !contentReady) fail("Video INIT_DONE before encryption ready") else onInitDone(m.body)
            }
            Msg.MD_FEATURE_CONFIG_REQUEST -> if (!profile.requireContentEncryption || authPassed) cmd(Msg.HU_FEATURE_CONFIG_RESPONSE, featureConfig())
            Msg.MD_RSA_PUBLIC_KEY_REQUEST -> {
                if (!profile.requireContentEncryption) log("phone asks for content encryption: not offered, the session stays in plaintext")
                else if (authPassed && !contentCrypto.hasKey && !m.truncated && m.body.isEmpty()) {
                    try { cmd(Msg.HU_RSA_PUBLIC_KEY_RESPONSE, Pb.str(1, contentCrypto.publicKey()), "LAB public key") }
                    catch (_: Exception) { fail("RSA setup failed") }
                } else fail("Unexpected RSA request")
            }
            Msg.MD_AES_KEY_SEND_REQUEST -> {
                if (profile.requireContentEncryption && authPassed && !contentCrypto.hasKey && !m.truncated) {
                    try {
                        contentCrypto.accept(requireNotNull(Pb.parse(m.body)?.str(1)))
                        cmd(Msg.HU_AES_REC_RESPONSE, ByteArray(0))
                    } catch (_: Exception) { fail("Wrapped AES key rejected") }
                } else if (profile.requireContentEncryption) fail("Unexpected AES request")
            }
            Msg.MD_ENCRYPT_READY -> {
                if (profile.requireContentEncryption && contentCrypto.hasKey && !contentReady && !m.truncated && m.body.isEmpty()) {
                    contentReady = true
                    log("LAB content encryption active")
                    sendVideoInit()
                    if (profile.subscribe.isNotEmpty()) cmd(Msg.CARLIFE_DATA_SUBSCRIBE, Module.subscribeList(profile.subscribe))
                } else if (profile.requireContentEncryption) fail("Unexpected encryption READY")
            }
            Msg.MIC_RECORD_WAKEUP_START, Msg.MIC_RECORD_RECOG_START -> setMic(true)
            Msg.MIC_RECORD_END -> setMic(false)
            Msg.MEDIA_INFO -> Pb.parse(m.body)?.let { events.nowPlaying(it.str(2), it.str(3)) }
            Msg.NAVI_NEXT_TURN_INFO -> Pb.parse(m.body)?.let { events.navigation(it.str(3), it.int(5)) }
            Msg.MD_EXIT -> end("الهاتف أنهى CarLife (MD_EXIT)")
            Msg.MODULE_STATUS -> for ((id, st) in Module.parseList(m.body)) {
                val old = modules.put(id, st)
                if (old != null && old != st) log("module ${Module.name(id)} $old -> $st")
            }
            Msg.CARLIFE_DATA_SUBSCRIBE_DONE -> {
                subscribed = Module.subscribeSupported(m.body)
                log("phone sends: ${if (subscribed.isEmpty()) "nothing" else subscribed.joinToString { Module.subscribeName(it) }}")
                if (subscribed.isNotEmpty()) cmd(Msg.CARLIFE_DATA_SUBSCRIBE_START, Module.subscribeList(subscribed))
            }
        }
    }

    private fun onMdInfo(body: ByteArray) {
        val f = Pb.parse(body)
        brand = f?.str(4) ?: ""
        model = f?.str(14) ?: ""
        sdk = f?.str(20) ?: ""
        phone = listOf(brand, model).filter { it.isNotBlank() }.joinToString(" ")
        if (gotMdInfo) return
        gotMdInfo = true
        setState(State.AUTHENTICATING, "المصادقة مع $phone")
        cmd(Msg.STATISTIC_INFO, Pb.join(Pb.str(1, "304AC406514A"), Pb.str(2, "v2.3.4"), Pb.int(3, 2055), Pb.str(4, profile.channel),
            Pb.int(5, 0), Pb.int(6, 0), Pb.int(7, 0)))
        cmd(Msg.HU_INFO, Pb.join(Pb.str(1, "Android"), Pb.str(2, profile.board), Pb.str(13, profile.manufacturer),
            Pb.str(14, profile.model), Pb.str(15, profile.board), Pb.str(19, "12"), Pb.str(20, "31"), Pb.int(21, 31),
            Pb.str(24, "v2.3.4")))
        random = randomValue()
        authSentAt = clock()
        cmd(Msg.HU_AUTHEN_REQUEST, Pb.str(1, random!!))
        cmd(Msg.HU_1804C, ByteArray(0))
        if (!profile.requireContentEncryption) {
            sendVideoInit()
            cmd(Msg.HU_FEATURE_CONFIG_RESPONSE, featureConfig())
            if (profile.startInBurst) sendStart("init burst")
        }
    }

    private fun onAuthResponse(body: ByteArray) {
        val r = random
        if (r == null) {
            log("MD_AUTHEN_RESPONSE without our request, ignored")
            return
        }
        val got = Pb.parse(body)?.str(1) ?: ""
        val expected = Auth.expected(brand, model, sdk, r.substringAfter(';'))
        val ok = got == expected
        random = null
        authSentAt = 0
        authOk = ok
        cmd(Msg.HU_AUTHEN_RESULT, Pb.int(1, if (ok || !strictAuth) 1 else 0))
        if (!ok && strictAuth) {
            log("AUTH FAIL expected=$expected got=$got")
            fail("المصادقة فشلت: رد الهاتف غير صحيح")
            return
        }
        authPassed = true
        log(if (ok) "AUTH OK" else "AUTH MISMATCH expected=$expected got=${got.take(40)}${if (got == r) " (echo of the random)" else ""}, accepted (lenient)")
        if (profile.requireContentEncryption) {
            contentRequestedAt = clock()
            cmd(Msg.HU_FEATURE_CONFIG_RESPONSE, featureConfig())
        } else if (profile.subscribe.isNotEmpty()) cmd(Msg.CARLIFE_DATA_SUBSCRIBE, Module.subscribeList(profile.subscribe),
            profile.subscribe.joinToString { Module.subscribeName(it) })
        setState(State.NEGOTIATING, "الاتفاق على الفيديو")
        maybeStart()
    }

    private fun sendVideoInit() = cmd(Msg.VIDEO_ENCODER_INIT, Pb.join(Pb.int(1, profile.width), Pb.int(2, profile.height), Pb.int(3, profile.fps), Pb.int(4, 2)))

    private fun onInitDone(body: ByteArray) {
        val f = Pb.parse(body)
        val w = f?.int(1) ?: 0
        val h = f?.int(2) ?: 0
        if (w < 16 || h < 16 || w > 4096 || h > 4096) {
            fail("مقاس فيديو غير صالح من الهاتف: ${w}x$h")
            return
        }
        videoW = w
        videoH = h
        initDone = true
        val note = if (w == profile.width && h == profile.height) "as asked" else "asked ${profile.width}x${profile.height}"
        log("video ${w}x$h fps=${f?.int(3) ?: 0} ($note)")
        events.videoSize(w, h)
        maybeStart()
    }

    private fun maybeStart() {
        if (!startSent && authPassed && initDone) sendStart("auth + INIT_DONE")
        if (authPassed && initDone && state == State.NEGOTIATING) setState(State.STREAMING, "بانتظار أول إطار")
    }

    private fun sendStart(why: String) {
        startSent = true
        stats.startSent(clock())
        cmd(Msg.VIDEO_ENCODER_START, ByteArray(0), why)
    }

    private fun onVideo(body: ByteArray, now: Long) {
        val idr = nalTypes(body).contains(5)
        val gap = stats.video(body.size, idr, now)
        stats.takeResumeMs()?.let { log("picture back $it ms after resume") }
        if (stats.frames == 1L) log("first frame ${body.size} B ${if (idr) "IDR" else "no IDR"}, ${stats.firstFrameMs ?: "?"} ms after START")
        if (gap >= GAP_LOG_MS) log("gap $gap ms in VIDEO")
        if (state == State.PAUSED) stats.framesWhilePaused++
        // frames before the auth result are shown too, as cars do
        if (state == State.STREAMING && stats.frames == 1L) setState(State.STREAMING, "عرض الفيديو")
        events.video(body, idr)
    }

    private fun onAudio(chan: Int, m: Message) {
        when (m.type) {
            Msg.MEDIA_INIT, Msg.TTS_INIT, Msg.VR_INIT -> {
                val f = Pb.parse(m.body)
                val rate = f?.int(1) ?: 0
                val channels = f?.int(2) ?: 1
                log("← ${Ch.name(chan)} ${Msg.name(m.type)} ${Pb.render(m.body)}")
                if (rate in 8000..192000) events.audioInit(chan, rate, if (channels == 2) 2 else 1)
                if (chan != Ch.MEDIA) voiceOpen += chan
            }
            Msg.MEDIA_DATA, Msg.TTS_DATA, Msg.VR_DATA -> {
                if (chan != Ch.MEDIA) voiceOpen += chan
                events.audio(chan, m.body, gain(chan))
            }
            Msg.TTS_STOP, Msg.VR_STOP, Msg.MEDIA_STOP, Msg.MEDIA_PAUSE -> {
                log("← ${Ch.name(chan)} ${Msg.name(m.type)}")
                if (chan != Ch.MEDIA) {
                    voiceOpen -= chan
                    voiceEndedAt = clock()
                }
                events.audioStop(chan)
            }
            else -> log("← ${Ch.name(chan)} ${Msg.name(m.type)} ${m.body.size} B")
        }
    }

    /** As typical head units (ADR 0060/0071): assistant speech (VR) silences music, TTS ducks it. */
    fun gain(chan: Int): Float {
        if (chan != Ch.MEDIA) return 1f
        val recent = clock() - voiceEndedAt < DUCK_TAIL_MS
        if (Ch.VR in voiceOpen) return 0f
        if (Ch.TTS in voiceOpen || recent) return DUCK_GAIN
        return 1f
    }

    private fun setMic(on: Boolean) {
        if (micOn == on) return
        micOn = on
        log(if (on) "car microphone ON (phone asked)" else "car microphone OFF")
        events.mic(on)
    }

    // ---------------- from the driver ----------------

    /** Touch in video pixels; action as MotionEvent (0 down, 1 up, 2 move). */
    fun touch(action: Int, x: Int, y: Int) {
        if (!live()) return
        val inner = Frames.cmdInner(Msg.TOUCH_ACTION, Pb.join(Pb.int(1, action), Pb.int(2, x.coerceIn(0, videoW - 1)), Pb.int(3, y.coerceIn(0, videoH - 1))))
        wireSend(Ch.TOUCH, inner)
        stats.tx(Ch.TOUCH)
        if (action != 2) log("→ TOUCH ${if (action == 0) "DOWN" else "UP"} $x,$y")
    }

    fun hardKey(code: Int) {
        if (!live()) return
        wireSend(Ch.TOUCH, Frames.cmdInner(Msg.TOUCH_CAR_HARD_KEY_CODE, Pb.int(1, code)))
        stats.tx(Ch.TOUCH)
        log("→ TOUCH_CAR_HARD_KEY_CODE 0x%02X".format(code))
    }

    /** Voice button as Vezel does it: MODULE_CONTROL moduleID=4 (VR) statusID=1. */
    fun voiceKey() {
        if (!live()) return
        cmd(Msg.MODULE_CONTROL, Pb.join(Pb.int(1, 4), Pb.int(2, 1)), "VR=1 (voice button)")
    }

    /** Car microphone PCM16 mono 16 kHz, only while the phone asked for it. */
    fun micData(pcm: ByteArray): Boolean {
        if (!micOn || !live()) return false
        wireSend(Ch.VR, Frames.dataInner(Msg.VR_MIC_DATA, pcm, (clock() and 0xFFFFFFFFL).toInt()))
        stats.tx(Ch.VR)
        stats.micBytes += pcm.size
        return true
    }

    /** The driver left CarLife for the car's own screen. */
    fun pause() {
        if (state != State.STREAMING) return
        pausedAt = clock()
        setState(State.PAUSED, "متوقف مؤقتًا")
        cmd(Msg.VIDEO_ENCODER_PAUSE, ByteArray(0))
    }

    fun resume() {
        if (state != State.PAUSED) return
        setState(State.STREAMING, "عرض الفيديو")
        stats.resumeSent(clock())
        cmd(Msg.VIDEO_ENCODER_START, ByteArray(0), "resume")
    }

    val micActive: Boolean get() = micOn

    private fun live() = (!profile.requireContentEncryption || contentReady) && (state == State.STREAMING || state == State.PAUSED || state == State.NEGOTIATING || state == State.AUTHENTICATING)

    // ---------------- helpers ----------------

    private fun featureConfig(): ByteArray {
        val parts = ArrayList<ByteArray>()
        val features = if (profile.requireContentEncryption) FEATURES + ("CONTENT_ENCRYPTION" to 1) else FEATURES
        parts += Pb.int(1, features.size)
        for ((k, v) in features) parts += Pb.bytes(2, Pb.join(Pb.str(1, k), Pb.int(2, v)))
        return Pb.join(*parts.toTypedArray())
    }

    private fun cmd(type: Int, body: ByteArray, note: String = "") {
        wireSend(Ch.CMD, Frames.cmdInner(type, body))
        stats.tx(Ch.CMD)
        val detail = if (note.isNotEmpty()) note else if (contentCrypto.hasKey) "${body.size} B" else Pb.render(body)
        log("→ ${Msg.name(type)} $detail")
    }

    private fun wireSend(chan: Int, inner: ByteArray) {
        if (!contentCrypto.hasKey) { send(chan, inner); return }
        val m = requireNotNull(Frames.parseInner(chan, inner))
        require(!m.truncated)
        send(chan, Frames.inner(chan, m.type, contentCrypto.encrypt(m.body), m.time))
    }

    private fun fail(reason: String) {
        if (state == State.ENDED) return
        contentCrypto.close()
        log("FAIL: $reason")
        setState(State.ENDED, reason)
        events.failed(reason)
    }

    private fun setState(s: State, note: String) {
        state = s
        events.state(s, note)
    }

    private fun log(line: String) {
        val ms = if (t0 == 0L) 0 else clock() - t0
        events.log("%02d:%02d.%03d %s".format(ms / 60000, ms / 1000 % 60, ms % 1000, line))
    }

    companion object {
        const val HEARTBEAT_MS = 1000L
        const val PHONE_SILENCE_LOG_MS = 10_000L
        const val AUTH_TIMEOUT_MS = 10_000L
        const val GAP_LOG_MS = 250L
        const val DUCK_GAIN = 0.25f
        const val DUCK_TAIL_MS = 300L

        val FEATURES = listOf(
            "I_FRAME_INTERVAL" to 300, "USB_MTU" to 16384, "MUSIC_HUD" to 1, "BLUETOOTH_AUTO_CONNECT" to 0,
            "FOCUS_UI" to 0, "VOICE_WAKEUP" to 1, "VOICE_MIC" to 0, "CONNECT_TYPE" to 2, "BLUETOOTH_INTERNAL_UI" to 0,
        )
    }
}
