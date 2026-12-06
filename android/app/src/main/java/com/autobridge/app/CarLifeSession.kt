package com.autobridge.app

import android.os.SystemClock
import android.graphics.Rect
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.CarlifeAudio
import com.autobridge.app.aa.AaTranscoder
import com.autobridge.app.aa.BitratePolicy
import com.autobridge.app.aa.BitrateProfile
import com.autobridge.app.aa.DesktopVideoQuality
import com.autobridge.app.aa.DesktopVideoSelection
import com.autobridge.app.aa.DesktopVideoGeometry
import com.autobridge.app.aa.CallStateSource
import com.autobridge.app.aa.CarlifeLink
import com.autobridge.app.aa.FpsSetting
import com.autobridge.app.aa.IdrBitrateCeiling
import com.autobridge.app.aa.IdrThrottle
import com.autobridge.app.aa.CarlifeMediaInfo
import com.autobridge.app.aa.LinkVideoStats
import com.autobridge.app.aa.NaviField6
import com.autobridge.app.aa.NaviTurnInfo
import com.autobridge.app.aa.ThermalLevel
import com.autobridge.app.aa.ThermalSource
import com.autobridge.app.aa.ThermalThrottle
import com.autobridge.app.aa.TranscodeOutput
import com.autobridge.app.aa.VideoGeometry
import com.autobridge.app.aa.VideoQueueLimit
import com.autobridge.app.aa.VideoTranscoder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import com.autobridge.app.dex.DesktopAudioOutputLease
import com.autobridge.app.dex.DesktopVideoDelivery
import java.util.concurrent.atomic.AtomicBoolean
import com.autobridge.app.link.CarTransport
import com.autobridge.app.link.TransportCaps
import com.autobridge.app.link.diag.WLog

/** Session settings captured at start. */
class SessionConfig(
    val screenOn: Boolean = true,
    /** Send MODULE_STATUS VR 1/0 together with MIC_RECORD_*, like Baidu (prepareShowVr / prepareCloseVr). */
    val micVrStatus: Boolean = true,
    /** Frame rate: Auto (as the HU asks) or fixed. Has no effect in passthrough. */
    val fpsSetting: FpsSetting = FpsSetting.DEFAULT,
    /** Track, artwork and progress from AA (MEDIA_INFO / MEDIA_PROGRESS_BAR). */
    val metaMusic: Boolean = true,
    /** Artwork in MEDIA_INFO no larger than [MetaImages.MAX_BYTES_16K] (clusters that reject ~25 KB). */
    val metaArt16k: Boolean = false,
    /** Turn hints from AA (NAVI_NEXT_TURN_INFO on HU subscription moduleID=0). */
    val metaNavi: Boolean = true,
    /** Field 6 of NAVI_NEXT_TURN_INFO: icon and/or time. */
    val naviField6: NaviField6 = NaviField6.BOTH,
    val desktopVideo: DesktopVideoSelection? = null,
)

/**
 * One session with the HU over a transport (USB stream or 6 sockets): answers as the MD, hands video/audio/touch to the bridge, logs everything.
 * Threads: transport read and write (sink and onWritten are serialized), enc-drain/render (stub VideoSource),
 * scheduler (statistics, silence watchdog, delayed MODULE_STATUS).
 * CarLife 2.0 protocol following the behavior of the Baidu CarLife 8.6.7 MD, see docs/carlife-v2-handshake.md.
 */
class CarLifeSession(
    private val transport: CarTransport,
    private val cfg: SessionConfig,
    private val bridge: AaBridgeCore,
    /** Phone heating: based on it transcoding lowers fps and bitrate. */
    private val thermal: ThermalSource = ThermalSource.NONE,
    /** Phone call state: reported to the HU, like Baidu (h428). */
    private val calls: CallStateSource = CallStateSource.NONE,
    /** Frame size from the HU's VIDEO_ENCODER_INIT (for the "As the HU asks" hint in the developer section). */
    private val onHuSize: (Int, Int) -> Unit = { _, _ -> },
    /** Desktop encoder ladder (ADR 0088): codec probing and per-HU memory; NONE - no ladder. */
    private val encoderProbe: com.autobridge.app.aa.EncoderProbe = com.autobridge.app.aa.EncoderProbe.NONE,
    private val encoderMemory: com.autobridge.app.aa.EncoderMemory = com.autobridge.app.aa.EncoderMemory.NONE,
    /** Desktop settings per HU screen (ADR 0090); NONE - shared. */
    private val screenMemory: com.autobridge.app.aa.ScreenMemory = com.autobridge.app.aa.ScreenMemory.NONE,
    private val onClosed: (String) -> Unit,
) : VideoSource.Listener, CarlifeLink {

    /** Host video mode captured at connection: the same for INIT_DONE, the encoder and touch for the whole session. */
    @Volatile private var mode: VideoGeometry = bridge.videoMode

    /** Session transport: usb-aoa, tcp-debug or tcp6. */
    val transportKind: String get() = transport.caps.kind

    /** Air (6 sockets): its own bitrate ladder, more frequent PAUSE keepalive, WL video lines. USB and tcp-debug - as before. */
    private val air = transport.caps == TransportCaps.TCP6
    private val bitrateProfile = if (air) BitrateProfile.WIFI else BitrateProfile.USB
    private val legacyBitratePolicy = BitratePolicy(mode.bitrate, profile = bitrateProfile)
    private val surfaceBitratePolicy: BitratePolicy by lazy { DesktopVideoQuality.bitratePolicy(bitrateProfile, mode.bitrate, crv = bridge.crvDesktopPacing) }
    @Volatile private var encodingSurface = false
    // The source starts after this session is constructed. Select its independent policy
    // only when the direct Surface encoder is requested, never from an early source flag.
    private val bitratePolicy: BitratePolicy get() = if (encodingSurface) surfaceBitratePolicy else legacyBitratePolicy
    /** Bitrate ceilings per HU (VW ID, Pioneer, Mazda, Bon-Auto, Honda 20772122) and IDR-size safeguards. */
    private val ceilings = HuBitrateCeilings(bridge) { bitratePolicy }
    /** Heating (ADR 0104): polling and level; cl-sched thread only. */
    private val sessionThermal = SessionThermal(thermal, bridge, air, targetFps = { wantedFps() }, policy = { bitratePolicy })
    private val thermalThrottle: ThermalThrottle get() = sessionThermal.throttle
    private val pauseKeepaliveMs = if (air) PAUSE_KEEPALIVE_AIR_MS else PAUSE_KEEPALIVE_MS
    private var overflows = 0
    private var maxQueueFrames = 0
    private val placeholderIdr = IdrThrottle()
    @Volatile private var lastOverflowMs = NEVER_MS
    private var passthroughBitrateLogged = false
    private var spsFixLogged = false
    private var splitLogged = false
    private val closed = AtomicBoolean(false)
    private val sched: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "cl-sched") }
    private val meta = CarLifeMeta(cfg, bridge, sched, closed, smallPackets = { huSmallPackets }) { type, body -> sendCmd(type, body) }

    private val t0 = SystemClock.elapsedRealtime()
    private val desktopAudioOutputLease = DesktopAudioOutputLease(t0)
    private val desktopVideoDelivery = DesktopVideoDelivery()

    /** No enqueue/capture counter can substitute for successful transport writes. */
    fun canCaptureDesktopAudio(): Boolean = !closed.get() &&
        desktopAudioOutputLease.canCapture(SystemClock.elapsedRealtime())
    fun hasFreshDesktopVideo(): Boolean = !closed.get() &&
        desktopVideoDelivery.isFlowing(SystemClock.elapsedRealtime())

    // protocol
    @Volatile private var matchSent = false
    private val protocolHandshake = ProtocolHandshake(cfg.screenOn, PhoneDeviceInfo::read)
    private var pendingW = 0
    private var pendingH = 0
    private var pendingFps = FPS

    /** Transcoder target fps: from INIT (per setting), in Auto changes on FRAME_RATE_CHANGE; a new transcoder starts from it. */
    @Volatile private var targetFps = FPS
    /** Frame-rate cap from link congestion (ADR 0142); cl-sched thread. */
    private val congestionFps = com.autobridge.app.aa.CongestionFps(com.autobridge.app.aa.CongestionFps.MAX_FPS)
    @Volatile private var congestionCap = com.autobridge.app.aa.CongestionFps.MAX_FPS
    /** Bridge audio was refused (shared queue full) since the last congestion sample. */
    private val audioRefused = AtomicBoolean(false)
    /** The frame rate wanted before heat: the head unit's/setting's, lowered by link congestion. */
    private fun wantedFps(): Int = minOf(targetFps, congestionCap)
    private var videoInited = false
    private var source: VideoSource? = null
    @Volatile private var csd: ByteArray? = null
    @Volatile private var stubCropped = false      // stub in the AA frame, its SPS is cut like AA's (h529)
    @Volatile private var csdPending = true
    @Volatile private var paused = false

    // Mobis CCNC (h242)
    private var mobisApplied = false                    // read thread: flag reactions already enabled
    private var mobisMicScheduled = false
    @Volatile private var huFeatureItems: List<Pair<String, Int>>? = null
    private var mobisBeatLogged = false
    private var mobisAdaptLogged = false
    // IDR size ceiling (h242): the transcoder and the stub each have their own, each drives its encoder's bitrate
    private val mobisAaCeiling = IdrBitrateCeiling(AaBridgeCore.MOBIS_BITRATE)
    private val mobisStubCeiling = IdrBitrateCeiling(AaBridgeCore.MOBIS_BITRATE)

    // findings for the final summary
    private var huVersion = "-"
    private var sawAuthRequest = false
    private var authRandom: String? = null
    /** brand + model + sdk from the sent MD_INFO: key of the 2.0 authorization branch. */
    private var mdInfoKey = ""
    private var huAuthResult: String? = null
    /** Stage 2 (ADR 0103): touch -> next frame. Declared before [touchInput]: it receives it in the constructor. */
    private val touchToFrame = TouchToFrame()
    /** HU touches and buttons (ADR 0104). */
    private val touchInput = CarLifeTouchInput(bridge, touchToFrame)
    private val rxByType = java.util.TreeMap<Int, Int>()
    private var huInfo: String? = null
    private var huStatistic: String? = null
    private var huFeature: String? = null
    private var encryptionNeeded: Boolean? = null
    private val contentCrypto = CarLifeContentCrypto()
    private val tcp6ContentGate = if (transport.caps.separateSockets) CarLifeTcp6EncryptionGate() else null
    // Protected by contentCrypto monitor; bound the transition queue, never log key material.
    private val deferredEncrypted = ArrayList<Pair<Int, ByteArray>>()
    private var deferredEncryptedBytes = 0
    // Identity-keyed metadata for encrypted video awaiting the writer callback. Ciphertext is not H.264.
    private val encryptedVideoNals = java.util.IdentityHashMap<ByteArray, List<Int>>()
    private var requested = "-"
    private var chosen = "-"

    // video statistics
    @Volatile private var lastVideoTx = 0L
    private var idleBeatLogged = false
    private var vFrames = 0L
    private var vBytes = 0L
    private var vKeys = 0L
    @Volatile private var vMaxWin = 0        // max frame per statistics window, B (h1111)
    @Volatile private var vMaxKeyWin = 0     // max key frame per statistics window, B
    @Volatile private var vSplitWin = 0      // frames cut into chunks per statistics window
    private var vBeats = 0L
    private var vDropped = 0L
    private var audioTx = 0L
    private var ttsTxSinceInit = 0       // TTS_DATA after the last TTS_INIT: the first TTS_TX_LOGGED with send time
    @Volatile private var micRxPackets = 0L
    @Volatile private var micRxBytes = 0L
    /** When we sent MODULE_STATUS VR=1 ourselves: a MODULE_CONTROL VR=1 reply right after it is treated as an echo. */
    @Volatile private var lastOwnVrOnMs = 0L

    // stub (VideoSource with text) or AA video; switched by the bridge core
    private val videoLock = Any()
    private val srcLock = Any()
    @Volatile private var bannerText: String? = null
    @Volatile private var acceptEncoder = true
    @Volatile private var carlifeStarted = false
    private val vrReassembler = DataReassembler()  // h425: Delphi cuts VR MIC_DATA into 256 B frames

    fun start() {
        bridge.attach(this)
        AppLog.i("сессия: старт")
        com.autobridge.app.metrics.Metrics.sessionStart(com.autobridge.app.metrics.SessionSummary(System.currentTimeMillis(),
            transport.caps.kind, BuildConfig.VERSION_NAME, "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}", android.os.Build.VERSION.SDK_INT))
        CarLifeState.resetSession()
        SettingsLedger.reset()
        CarLifeState.videoMode = mode
        CarLifeState.densityOverride = bridge.densityOverride
        AppLog.i(mode.describe(bridge.densityOverride))
        AppLog.i("сессия: транспорт=${transport.caps.kind} (${transport.label})")
        WLog.ev(WLog.LINK, "session", "transport" to transport.caps.kind)
        if (air) {
            WLog.ev(WLog.VIDEO, "policy", "profile" to bitratePolicy.profile.name, "startKbps" to bitratePolicy.startBps / 1000,
                "ceilingKbps" to bitratePolicy.ceilingBps / 1000, "mode" to mode.label, "transcode" to bridge.transcodeEnabled)
        }
        CarLifeState.status = "соединено, жду HU_PROTOCOL_VERSION"
        transport.start(::dispatch, ::logTx, ::close)
        sched.scheduleWithFixedDelay({ tick() }, 1, 1, TimeUnit.SECONDS)
        sched.scheduleWithFixedDelay({ pauseHeartbeat() }, PAUSE_HEARTBEAT_MS, PAUSE_HEARTBEAT_MS, TimeUnit.MILLISECONDS)
        sched.scheduleWithFixedDelay({ adaptBitrate() }, 1000, BITRATE_POLL_MS, TimeUnit.MILLISECONDS)
        sched.scheduleWithFixedDelay({ mobisKeepalive() }, MOBIS_KEEPALIVE_POLL_MS, MOBIS_KEEPALIVE_POLL_MS, TimeUnit.MILLISECONDS)
        callsOn = calls.start { state ->
            try {
                sched.execute { onCallState(state) }
            } catch (_: java.util.concurrent.RejectedExecutionException) {   // the session is already closing
            }
        }
        AppLog.i("звонки: ${if (callsOn) "слежу (VW CNS2 Delphi, VW CNS3 20082122: сообщаю ГУ MODULE_STATUS PHONE + TELE_STATE)" else "не слежу (флажок выкл или нет READ_PHONE_STATE)"}")
    }

    /** Call subscription succeeded (checkbox on and permission granted); settings log line - once after START. */
    @Volatile private var callsOn = false
    private var callsLedgered = false

    /** cl-sched thread. The last call state sent to the HU. */
    private var callState = CallStateSource.IDLE

    /**
     * Like Baidu PhoneManager.onCallStateChanged: RINGING - MODULE_STATUS PHONE=1 + TELE_STATE_CHANGE_INCOMING,
     * OFFHOOK - PHONE=2 + OUTGOING, IDLE - PHONE=0 + IDLE + FOREGROUND. No number in INCOMING (no READ_CALL_LOG).
     * The first IDLE on subscription is not sent: PHONE=0 already went out in the initial module list.
     */
    private fun onCallState(state: Int) {
        if (closed.get()) return
        // h425: the bridge learns about the call first, independently of the handshake and dedup below: on VW CNS2 Delphi the music tail
        // must be silenced before the HU switches to its call window; the initial state of a new session must reach the bridge too
        bridge.onPhoneCallState(state)
        if (state == callState) return
        callState = state
        if (!matchSent) {
            AppLog.i("звонки: state=$state до рукопожатия, ГУ не сообщаю")
            return
        }
        if (!bridge.huReportsCalls) {       // h428 path: VW CNS2 Delphi (h425), VW CNS3 20082122 (h1239); calls are not reported to other HUs
            AppLog.i("звонки: state=$state, ГУ не VW CNS2 Delphi/CNS3 20082122, не сообщаю")
            return
        }
        when (state) {
            CallStateSource.RINGING -> {
                AppLog.i("-> ГУ: звонок входящий: MODULE_STATUS PHONE=1 + TELE_STATE_CHANGE_INCOMING", true)
                sendCmd(Msg.MODULE_STATUS, Msgs.moduleStatusSingle(MODULE_PHONE, 1))
                sendCmd(Msg.TELE_STATE_CHANGE_INCOMING, null)
            }
            CallStateSource.OFFHOOK -> {
                AppLog.i("-> ГУ: звонок разговор/исходящий: MODULE_STATUS PHONE=2 + TELE_STATE_CHANGE_OUTGOING", true)
                sendCmd(Msg.MODULE_STATUS, Msgs.moduleStatusSingle(MODULE_PHONE, 2))
                sendCmd(Msg.TELE_STATE_CHANGE_OUTGOING, null)
            }
            else -> {
                AppLog.i("-> ГУ: звонок закончен: MODULE_STATUS PHONE=0 + TELE_STATE_CHANGE_IDLE + FOREGROUND", true)
                sendCmd(Msg.MODULE_STATUS, Msgs.moduleStatusSingle(MODULE_PHONE, 0))
                sendCmd(Msg.TELE_STATE_CHANGE_IDLE, null)
                sendCmd(Msg.FOREGROUND, null)
            }
        }
    }

    fun close(reason: String) {
        if (!closed.compareAndSet(false, true)) return
        synchronized(contentCrypto) {
            contentCrypto.close()
            tcp6ContentGate?.close()
            deferredEncrypted.clear()
            deferredEncryptedBytes = 0
            encryptedVideoNals.clear()
        }
        desktopVideoDelivery.close()
        desktopAudioOutputLease.close()
        AppLog.i("сессия: закрытие, причина: $reason")
        bridge.onCarlifeClosed(this)
        if (air) {
            WLog.ev(WLog.VIDEO, "summary", "frames" to vFrames, "dropped" to vDropped, "overflows" to overflows, "maxQueue" to maxQueueFrames,
                "downs" to bitratePolicy.downs, "ups" to bitratePolicy.ups, "minKbps" to bitratePolicy.minBps / 1000,
                "lastKbps" to bitratePolicy.current / 1000)
        }
        WLog.ev(WLog.LINK, "session-end", "transport" to transport.caps.kind, "aliveS" to (SystemClock.elapsedRealtime() - t0) / 1000, "why" to reason)
        logSummary(reason)
        com.autobridge.app.metrics.Metrics.sessionEnd(reason)?.let { com.autobridge.app.metrics.MetricsStore.write(AppLog.file?.parentFile, it) }
        calls.stop()
        CarLifeState.status = "закрыто: $reason"
        try {
            sched.shutdownNow()
            meta.shutdownNow()
        } catch (_: Exception) {
        }
        try {
            source?.stop()
        } catch (e: Exception) {
            AppLog.e("остановка видео", e)
        }
        source = null
        transport.close()
        AppLog.i("сессия: закрыта")
        onClosed(reason)
    }

    // ---------------- reading ----------------

    private fun dispatch(chan: Int, inner: ByteArray) {
        if (closed.get()) return
        if (tcp6ContentGate != null && chan != Ch.CMD) {
            val header = if (Ch.isCmdStyle(chan)) 8 else 12
            synchronized(contentCrypto) { tcp6ContentGate.observeClearPayload(chan, (inner.size - header).coerceAtLeast(0)) }
            if (!tcp6ContentGate.allowsIncoming(chan, (inner.size - header).coerceAtLeast(0))) {
                if (contentCrypto.pending) close("TCP6 non-CMD payload before encryption acknowledgement")
                // After ACK a different socket can overtake encrypted INIT. Never dispatch early touch/mic.
                return
            }
        }
        if (Ch.isCmdStyle(chan)) {
            val raw = Wire.parseCmd(inner)
            val m = try {
                if (contentCrypto.pending || contentCrypto.active) {
                    require(raw != null && !raw.truncated && inner.size == 8 + raw.declaredLen)
                    val body = contentCrypto.unprotect(raw.body)
                    CmdMsg(raw.type, raw.resv, body.size, body, false)
                } else raw
            } catch (_: Exception) {
                close("CarLife encrypted command rejected")
                return
            }
            if (m == null) {
                AppLog.i("RX ${Ch.name(chan)} слишком короткое inner (${inner.size} байт): ${Hex.compact(inner, 32)}")
                AppLog.detail(Hex.dump(inner))
                return
            }
            rxByType.merge(m.type, 1, Int::plus)
            val decoded = if (m.body.isEmpty()) null else PbText.render(m.body, Schemas.byType[m.type])
            val note = (if (m.truncated) " [TRUNCATED declared=${m.declaredLen}]" else "") +
                (if (m.resv != 0) " [resv=${m.resv}]" else "") +
                (if (Schemas.byType[m.type] == null && m.body.isNotEmpty()) " [схемы нет]" else "")
            val quiet = touchInput.quiet(m)
            if (contentCrypto.pending || contentCrypto.active || m.type == Msg.HU_RSA_PUBLIC_KEY_RESPONSE || m.type == Msg.HU_AES_REC_RESPONSE) {
                if (m.truncated) { close("CarLife encrypted command truncated"); return }
                AppLog.i("RX ${Ch.name(chan)} ${Msg.name(m.type)} len=${m.declaredLen}", ui = false)
            } else AppLog.msg("RX", chan, inner.size, m.type, m.declaredLen, decoded, inner, ui = !quiet, note = note)
            if (chan == Ch.CMD) onCmd(m) else touchInput.onTouch(m)
        } else {
            val whole = if (chan == Ch.VR) vrReassembler.feed(inner) ?: return else inner
            if (chan == Ch.VR && vrReassembler.assembled == 1 && whole !== inner) {
                AppLog.i("RX VR: ГУ режет сообщение на кадры по ${vrReassembler.firstFragment} Б, собираю (${whole.size} Б)")
            }
            val raw = Wire.parseData(whole)
            val m = try {
                if (contentCrypto.pending || contentCrypto.active) {
                    require(raw != null && !raw.truncated && whole.size == 12 + raw.declaredLen)
                    require(!contentCrypto.pending || raw.data.isEmpty())
                    val body = contentCrypto.unprotect(raw.data)
                    DataMsg(raw.type, raw.time, body.size, body, false)
                } else raw
            } catch (_: Exception) {
                close("CarLife encrypted data rejected")
                return
            }
            if (m == null) {
                AppLog.i("RX ${Ch.name(chan)} слишком короткое inner (${inner.size} байт): ${Hex.compact(inner, 32)}")
                return
            }
            rxByType.merge(m.type, 1, Int::plus)
            if (chan == Ch.VR && m.type == Msg.VR_MIC_DATA) {
                onMicData(m)
                return
            }
            val note = " time=${m.time}" + (if (m.truncated) " [TRUNCATED declared=${m.declaredLen}]" else "")
            AppLog.msg("RX", chan, inner.size, m.type, m.declaredLen, null, inner, note = note)
        }
    }

    /** HU microphone (VR 0x58001): PCM16 mono 16 kHz after optional content decryption. */
    private fun onMicData(m: DataMsg) {
        micRxPackets++
        micRxBytes += m.data.size
        if (micRxPackets == 1L || micRxPackets % 200 == 0L) {
            AppLog.i("RX VR MIC_DATA len=${m.data.size} time=${m.time}${if (m.truncated) " [TRUNCATED declared=${m.declaredLen}]" else ""} #$micRxPackets, всего $micRxBytes Б", ui = micRxPackets == 1L)
        }
        if (m.truncated || m.data.isEmpty()) return
        bridge.onCarlifeMicData(m.data)
    }

    // ---------------- CMD ----------------

    private fun onCmd(m: CmdMsg) {
        when (m.type) {
            Msg.HU_PROTOCOL_VERSION -> {
                val reply = protocolHandshake.accept(m)
                if (reply == null) {
                    AppLog.i("== HU_PROTOCOL_VERSION некорректен или отличается от принятой версии $huVersion; игнор")
                    return
                }
                if (reply.repeated) {
                    if (cfg.desktopVideo == null) {
                        // Baidu: ConnectClient.geHasMatch() -> a second MATCH is not sent (CarlifeConnectHsgHandler :308-310)
                        AppLog.i("== ПОВТОРНЫЙ HU_PROTOCOL_VERSION $huVersion, второй MATCH не шлю (как Baidu)")
                        return
                    }
                    // Software reconnect can leave AOA open. Replay our greeting, preserving
                    // the active display/encoder; the following START requests a fresh IDR.
                    AppLog.i("== ПОВТОРНЫЙ HU_PROTOCOL_VERSION $huVersion: повторяю стартовую пачку без перезапуска рабочего стола")
                    for (c in reply.commands) sendCmd(c.type, c.body)
                    return
                }
                huVersion = "${reply.major}.${reply.minor}"
                CarLifeState.protocol = "ГУ шлёт версию $huVersion"
                // box: TCP to the box was LINK, the HU spoke - the session is running
                if (CarLifeState.wlStage == com.autobridge.app.link.car.WlStage.LINK) CarLifeState.wlStage = com.autobridge.app.link.car.WlStage.UP
                AppLog.i("== ВЕРСИЯ ПРОТОКОЛА ГУ: major=${reply.major} minor=${reply.minor}")
                WLog.ev(WLog.HS, "HU_PROTOCOL_VERSION", "version" to huVersion)
                matchSent = true
                // initial batch right away, nothing awaited from the HU: MATCH, FOREGROUND, SCREEN_ON, MD_INFO
                mdInfoKey = reply.mdInfoKey
                for (c in reply.commands) sendCmd(c.type, c.body)
                val mod = Handshake.moduleStatus(reply.major)
                try {
                    sched.schedule({
                        sendCmd(mod.type, mod.body)
                        bridge.onModuleListSent()   // the batch reset everything: restore MUSIC/NAVI if already up (h1054)
                    }, Handshake.MODULE_STATUS_DELAY_MS, TimeUnit.MILLISECONDS)
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    // the session is already closing
                }
                CarLifeState.status = "handshake: стартовая пачка отправлена"
            }
            Msg.HU_INFO -> {
                huInfo = PbText.render(m.body, Schemas.deviceInfo)
                AppLog.i("== HU_INFO: $huInfo")
                PbReader.parse(m.body)?.let {
                    WLog.ev(WLog.HS, "HU_INFO", "manufacturer" to PbReader.str(it, 13), "model" to PbReader.str(it, 14))
                    val huName = listOfNotNull(PbReader.str(it, 13), PbReader.str(it, 14)).joinToString(" ")
                    com.autobridge.app.metrics.Metrics.summary?.headUnit(huName)
                    com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.LINK, "hu", "name" to huName, "channel" to PbReader.str(it, 15))
                    bridge.onHuInfo(PbReader.str(it, 13), PbReader.str(it, 14), PbReader.str(it, 15), PbReader.str(it, 2))
                    CarLifeState.huName = listOfNotNull(PbReader.str(it, 13), PbReader.str(it, 14))
                        .filter { s -> s.isNotBlank() }.joinToString(" ").ifEmpty { null }
                    CarLifeState.huCarlifeVersion = PbReader.str(it, 24)?.takeIf { s -> s.isNotBlank() }
                }
                applyMobis()
                logDesay()
                // no reply: Baidu only stores it (CarlifeDeviceInfoManager.setCarDeviceInfo)
            }
            Msg.STATISTIC_INFO -> {
                huStatistic = PbText.render(m.body, Schemas.statisticsInfo)
                AppLog.i("== STATISTIC_INFO: $huStatistic")
                PbReader.parse(m.body)?.let {
                    WLog.ev(WLog.HS, "STATISTIC_INFO", "channel" to PbReader.str(it, 4))
                    bridge.onHuStatistic(PbReader.str(it, 4))
                    CarLifeState.huChannel = PbReader.str(it, 4)?.takeIf { s -> s.isNotBlank() }
                    CarLifeState.huStatVersion = PbReader.str(it, 2)?.takeIf { s -> s.isNotBlank() }
                }
                applyMobis()
                scheduleMobisMic()
                logDesay()
                for (c in Handshake.onStatisticInfo(sendFeatureConfigRequest = true)) sendCmd(c.type, c.body)
            }
            Msg.HU_AUTHEN_REQUEST -> {
                sawAuthRequest = true
                val f = PbReader.parse(m.body)
                val rnd = f?.firstOrNull { it.number == 1 && it.wire == 2 }?.data
                val rndStr = rnd?.toString(Charsets.UTF_8)
                authRandom = rnd?.let { PbText.quote(it) + " hex=" + Hex.compact(it, 64) }
                val v2 = Handshake.isAuthV2(rndStr)
                AppLog.i("== ГУ ШЛЁТ HU_AUTHEN_REQUEST randomValue=$authRandom")
                AppLog.i("== AUTHEN randomValue ${if (v2) "начинается с \"2.0;\"" else "не начинается с \"2.0;\""}")
                CarLifeState.auth = "HU_AUTHEN_REQUEST пришёл, ${if (v2) "2.0;" else "не 2.0;"}"
                // like Baidu 8.6.7 (PrivateKeyManager.encryptContentProcess): signed with the Baidu private key right on request,
                // for "2.0;" an md5 code from MD_INFO; MD_AUTHEN_RESULT{true} still goes out after STATISTIC_INFO
                // Mobis CCNC (h242) sends "1": in Baidu versionVerify fails on substring(-1), no reply at all - we do the same
                val baiduSilent = bridge.huMobisNx4c && rndStr != null && !HuAuth.isV2Branch(rndStr) && !rndStr.contains('_')
                val enc = if (rndStr == null || baiduSilent) null else try {
                    HuAuth.encryptValue(rndStr, mdInfoKey)
                } catch (e: Exception) {
                    AppLog.e("подпись HU_AUTHEN_REQUEST", e)
                    null
                }
                if (enc == null) {
                    AppLog.i("на HU_AUTHEN_REQUEST не отвечаю (${when {
                        rndStr == null -> "нет randomValue"
                        baiduSilent -> "Mobis CCNC: randomValue без \"2.0;\" и \"_\", Baidu тут молчит"
                        else -> "подпись не вышла"
                    }})")
                } else {
                    if (rndStr != null && HuAuth.isV2Branch(rndStr)) AppLog.i("== AUTHEN 2.0: md5 от \"CARLIFE\" + \"$mdInfoKey\" + дата")
                    AppLog.i("== отвечаю MD_AUTHEN_RESPONSE encryptValue=$enc")
                    CarLifeState.auth += ", MD_AUTHEN_RESPONSE отправлен"
                    sendCmd(Msg.MD_AUTHEN_RESPONSE, Msgs.authenResponse(enc))
                }
            }
            Msg.HU_FEATURE_CONFIG_RESPONSE -> onFeatureConfig(m)
            Msg.HU_RSA_PUBLIC_KEY_RESPONSE -> onContentRsa(m)
            Msg.HU_AES_REC_RESPONSE -> onContentAck(m)
            Msg.BT_START_IDENTIFY_REQ -> {
                // Baidu BtDeviceManager :436-457: without HFP with the HU and BLUETOOTH_AUTO_CONNECT - status=0 with the HU address.
                // Other HUs get no reply, as before (they work without one)
                val addr = PbReader.parse(m.body)?.let { PbReader.str(it, 1) }
                if (bridge.huMobisNx4c && !addr.isNullOrEmpty()) {
                    AppLog.i("== BT_START_IDENTIFY_REQ $addr: Mobis CCNC, отвечаю BT_IDENTIFY_RESULT_IND status=0")
                    sendCmd(Msg.BT_IDENTIFY_RESULT_IND, Msgs.btIdentifyResult(0, addr))
                }
            }
            Msg.CARLIFE_DATA_SUBSCRIBE -> {
                val done = Msgs.subscribeDone(m.body)
                if (done == null) {
                    AppLog.i("== CARLIFE_DATA_SUBSCRIBE не разобрался, не отвечаю (как Baidu)")
                } else {
                    AppLog.i("== CARLIFE_DATA_SUBSCRIBE moduleID=${Msgs.subscribeIds(m.body)}, отвечаю DONE")
                    sendCmd(Msg.CARLIFE_DATA_SUBSCRIBE_DONE, done)
                }
            }
            Msg.CARLIFE_DATA_SUBSCRIBE_START, Msg.CARLIFE_DATA_SUBSCRIBE_STOP -> {
                val on = m.type == Msg.CARLIFE_DATA_SUBSCRIBE_START
                val ids = Msgs.subscribeIds(m.body)
                // navigation disabled in settings: the HU subscription is not passed on, NAVI_NEXT_TURN_INFO will not go out
                val pass = ids.filter { it != SUB_NAVI || cfg.metaNavi }
                AppLog.i("== SUBSCRIBE_${if (on) "START" else "STOP"} moduleID=$ids" +
                    (if (pass.size != ids.size) ", навигация выключена в настройках" else ""))
                bridge.onCarlifeSubscribe(pass, on)
            }
            Msg.VIDEO_ENCODER_JPEG -> {
                AppLog.i("== ГУ просит JPEG-режим видео: отвечаю ACK, но шлю только H.264")
                sendCmd(Msg.VIDEO_ENCODER_JPEG_ACK, null)
            }
            Msg.REQUEST_MD_THEME_STATE -> {
                // our theme = the last one the HU sent (AA shows it too); light until CHANGE_MD_THEME
                val mode = bridge.huTheme
                AppLog.i("== REQUEST_MD_THEME_STATE: отвечаю themeModes=$mode (${AaBridgeCore.themeName(mode)})")
                sendCmd(Msg.RESPONSE_MD_THEME_STATE, Msgs.themeState(mode))
            }
            Msg.CHANGE_MD_THEME -> {
                AppLog.i("== CHANGE_MD_THEME ${PbText.render(m.body, Schemas.themeState)}")
                val mode = PbReader.parse(m.body)?.let { PbReader.int(it, 1) }
                if (mode != null) CarLifeState.huTheme = mode
                bridge.onCarlifeTheme(mode)
            }
            Msg.HU_AUTHEN_RESULT -> {
                val f = PbReader.parse(m.body)
                val ok = f?.let { PbReader.int(it, 1) }
                huAuthResult = "authenResult=$ok"
                AppLog.i("== HU_AUTHEN_RESULT: $ok")
                CarLifeState.auth += " -> HU_AUTHEN_RESULT=$ok"
            }
            Msg.VIDEO_ENCODER_INIT -> {
                if (contentCrypto.pending) close("CarLife video INIT before encryption ready")
                else {
                    if (tcp6ContentGate?.state == CarLifeTcp6EncryptionGate.State.WAIT_INIT) {
                        val f = PbReader.parse(m.body)
                        val w = f?.let { PbReader.int(it, 1) } ?: 0
                        val h = f?.let { PbReader.int(it, 2) } ?: 0
                        if (w !in 16..8192 || h !in 16..8192) {
                            close("TCP6 invalid encrypted video INIT")
                            return
                        }
                        synchronized(contentCrypto) { tcp6ContentGate.videoInit() }
                    }
                    onVideoInit(m)
                }
            }
            Msg.VIDEO_ENCODER_START -> {
                if (contentCrypto.pending || tcp6ContentGate?.state == CarLifeTcp6EncryptionGate.State.WAIT_INIT)
                    close("CarLife video START before encryption ready") else onVideoStart()
            }
            Msg.VIDEO_ENCODER_PAUSE -> {
                paused = true
                desktopVideoDelivery.pause()
                if (pauseHeartbeatHu) { // first heartbeat right away; Desay over USB - as before, after 2 s
                    lastVideoTx = 0L
                    pauseHeartbeat()
                }
                bridge.onCarlifePause()
                AppLog.i("видео: PAUSE, кадры не шлю")
            }
            Msg.VIDEO_ENCODER_RESET -> {
                AppLog.i("видео: RESET, прошу ключевой кадр")
                source?.requestKeyFrame()
                bridge.onCarlifeKeyFrameRequest()
            }
            Msg.VIDEO_ENCODER_FRAME_RATE_CHANGE -> {
                // Legacy AA accepts 3..30; the direct desktop also supports requests through 60 fps.
                val fps = PbReader.parse(m.body)?.let { PbReader.int(it, 1) } ?: -1
                val allowed = if (cfg.desktopVideo != null) DesktopVideoQuality.frameRateChangeAllowed(fps)
                    else Handshake.frameRateChangeAllowed(fps)
                if (allowed) {
                    onFrameRateChange(fps)
                    sendCmd(Msg.VIDEO_ENCODER_FRAME_RATE_CHANGE_DONE, Msgs.frameRate(fps))
                    // h1254: CN7 waits for SPS/PPS after the camera; a second time after 2 s in case the queue ate the first IDR
                    bridge.onCarlifeFrameRateChange()
                    sched.schedule({ bridge.onCarlifeFrameRateChange() }, FRC_IDR_REPEAT_MS, TimeUnit.MILLISECONDS)
                } else {
                    AppLog.i("видео: FRAME_RATE_CHANGE fps=$fps вне 3..${if (cfg.desktopVideo != null) 60 else 30}, игнор")
                }
            }
            Msg.MODULE_CONTROL -> {
                // the HU asks for a module state (moduleID=3 MUSIC; Desay G6S sends a batch of status=1 after the handshake and
                // on return to CarLife music): answer with the facts, whether MEDIA is playing, or per the bridge's decision
                val f = PbReader.parse(m.body)
                val module = f?.let { PbReader.int(it, 1) }
                val status = f?.let { PbReader.int(it, 2) }
                if (module == CarlifeAudio.MODULE_MUSIC) {
                    val on = bridge.onCarlifeMusicControl(status)
                    AppLog.i("== MODULE_CONTROL MUSIC status=$status, отвечаю MODULE_STATUS MUSIC=${if (on) 1 else 0}", ui = false)
                    sendModuleStatus(CarlifeAudio.MODULE_MUSIC, if (on) 1 else 0)
                } else if (module == MODULE_VR) {
                    // Voice button on the HU/wheel: Baidu opens voice input on VR=1 (openVrAndDialog), 0/3 closes it
                    val sinceOwn = SystemClock.elapsedRealtime() - lastOwnVrOnMs
                    when {
                        status != 1 -> AppLog.i("== MODULE_CONTROL VR status=$status: игнор")
                        sinceOwn < VR_ECHO_MS -> AppLog.i("== MODULE_CONTROL VR=1 через $sinceOwn мс после нашего VR=1: эхо, игнор")
                        else -> bridge.onCarlifeVoiceKey()
                    }
                }
            }
            Msg.BT_HFP_CONNECTION -> {
                // field 1: 2 = phone connected to the HU over BT, 0 = disconnected; after connecting AA starts autoplay itself
                val state = PbReader.parse(m.body)?.let { PbReader.int(it, 1) }
                bridge.onHuBtHfpConnection(state)
            }
            Msg.BT_HFP_INDICATION -> {
                // no schema; f1: 1 incoming, 2 outgoing, 3 in call, 4 call ended (logs h1049, Hyundai CN7)
                val state = PbReader.parse(m.body)?.let { PbReader.int(it, 1) }
                bridge.onHuBtHfpIndication(state)
            }
            Msg.LAUNCH_MODE_PHONE -> bridge.onCarlifeLaunchPhone()
            Msg.HU_GEAR_INFO -> {
                val gear = PbReader.parse(m.body)?.let { PbReader.int(it, 1) }
                if (bridge.onHuGear(gear)) {
                    for (d in AaBridgeCore.GEAR_IDR_DELAYS_MS) sched.schedule({
                        source?.requestKeyFrame()
                        bridge.onCarlifeKeyFrameRequest()
                    }, d, TimeUnit.MILLISECONDS)
                }
            }
            Msg.MD_EXIT -> close("ГУ прислало MD_EXIT")
            else -> Unit // everything else only in the log
        }
    }

    /** Auto: transcoder target fps = max(HU fps, 10) on the fly; fixed setting: only the DONE reply. Passthrough is not touched (dropping P-frames breaks the stream). */
    private fun onFrameRateChange(fps: Int) {
        if (bridge.huMobisNx4c) {
            AppLog.i("видео: FRAME_RATE_CHANGE fps=$fps, Mobis CCNC: отвечаю DONE, энкодер держит ${AaBridgeCore.MOBIS_FPS} fps, как Baidu")
            return
        }
        if (!bridge.transcodeEnabled) {
            AppLog.i("видео: FRAME_RATE_CHANGE fps=$fps, passthrough: частота не регулируется, энкодер AA не трогаю")
            return
        }
        val fixed = fpsSetting.fixed
        if (fixed != null) {
            AppLog.i("видео: FRAME_RATE_CHANGE fps=$fps, настройка фиксирована на $fixed: отвечаю DONE, частоту не меняю")
            return
        }
        val wanted = maxOf(fps, Handshake.MIN_APPLIED_FPS)
        val applied = Handshake.capFps(wanted, ceilings.maxFps())
        val old = targetFps
        targetFps = applied
        val capped = thermalThrottle.capFps(minOf(applied, congestionCap))
        val live = bridge.setTargetFps(capped)
        val hu = if (applied != wanted) ", потолок ГУ $applied" else ""
        val heat = if (capped != applied) ", из-за нагрева $capped" else ""
        AppLog.i("видео: FRAME_RATE_CHANGE fps=$fps, целевой fps $old -> $applied$hu$heat${if (live) "" else " (транскодер ещё не создан, применится при старте)"}")
    }

    /** Frame rate from settings; the HU screen profile may replace it before INIT_DONE (ADR 0090). */
    @Volatile private var fpsSetting: com.autobridge.app.aa.FpsSetting = cfg.fpsSetting

    /** HU screen recognized (HU_INFO/STATISTIC_INFO before INIT + size from INIT): its frame rate, density and range. */
    private fun applyScreenProfile(reqW: Int, reqH: Int) {
        val selection = cfg.desktopVideo ?: return
        val key = com.autobridge.app.aa.EncoderMemory.key(CarLifeState.huName, CarLifeState.huChannel, reqW, reqH)
        val label = (CarLifeState.huName ?: CarLifeState.huChannel ?: "?") + " ${reqW}x$reqH"
        val s = screenMemory.enter(key, label) ?: return
        CarLifeState.screenLabel = label
        fpsSetting = s.fps
        runCatching { selection.densityOverride = s.density }
        bridge.videoLimitedRange = s.limitedRange
    }

    private fun resolveDesktopGeometry(width: Int = 0, height: Int = 0) {
        val selection = cfg.desktopVideo ?: return
        // HU portrait - at full size: codec declarations are stricter than the hardware, the downscale (4.6.1) was unnecessary
        applyDesktopGeometry(selection.resolve(width, height, crvWired = bridge.crvDesktopPacing && !air))
    }

    private fun applyDesktopGeometry(geometry: VideoGeometry) {
        val selection = cfg.desktopVideo ?: return
        mode = geometry
        bridge.configureDesktopVideo(this, mode, selection.densityFor(mode))
        CarLifeState.videoMode = mode
        CarLifeState.densityOverride = selection.densityFor(mode)
        AppLog.i(SettingsLedger.record(SettingsLedger.Row("desktop.dpi", if (selection.densityOverride == 0) "auto" else "${selection.densityOverride}",
            "-", "${selection.densityFor(mode)}")), false)
    }

    private val ladder = DesktopEncoderLadder(encoderProbe, encoderMemory, bridge) { mode }

    private fun chooseVideoFps(requested: Int): Int = if (cfg.desktopVideo != null)
        DesktopVideoQuality.chooseFps(fpsSetting, requested, ceilings.maxFps(), cap30 = bridge.crvDesktopPacing)
        else Handshake.chooseFps(fpsSetting, requested, ceilings.maxFps())

    /** The size the HU asked for in the first INIT of this session (the one INIT_DONE answered). */
    private var firstReqW = 0
    private var firstReqH = 0

    @Synchronized private fun onVideoInit(m: CmdMsg) {
        val f = PbReader.parse(m.body)
        val rw = f?.let { PbReader.int(it, 1) } ?: 0
        val rh = f?.let { PbReader.int(it, 2) } ?: 0
        val rf = f?.let { PbReader.int(it, 3) } ?: 0
        requested = "${rw}x$rh fps=$rf"
        if (rw > 0 && rh > 0) onHuSize(rw, rh)
        AppLog.i("== ГУ ПРОСИТ РАЗРЕШЕНИЕ: ${rw}x$rh fps=$rf")
        WLog.ev(WLog.HS, "VIDEO_ENCODER_INIT", "size" to "${rw}x$rh", "fps" to rf)
        if (!videoInited) com.autobridge.app.metrics.Metrics.summary?.videoInit(rw, rh, rf)
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.LINK, "video-init", "size" to "${rw}x$rh", "fps" to rf, "repeat" to videoInited)
        if (videoInited && pendingW > 0) {
            // A new size in a repeated INIT is the evidence for renegotiation (e:NS1 full screen, H02): log it, do not act yet.
            // tools/carmetrics.py counts this line; the format is a contract (ADR 0016).
            if (rw > 0 && rh > 0 && (rw != firstReqW || rh != firstReqH)) {
                AppLog.i("== ГУ ПРОСИТ НОВЫЙ РАЗМЕР: ${rw}x$rh fps=$rf, было ${firstReqW}x$firstReqH, отвечаю прежним ${pendingW}x$pendingH")
            }
            // like VideoMsgHandler (:84-88): a repeated INIT -> only INIT_DONE with the previous size
            AppLog.i("== повторный INIT, отвечаю INIT_DONE ${pendingW}x$pendingH fps=$pendingFps")
            sendCmd(Msg.VIDEO_ENCODER_INIT_DONE, Msgs.videoEncoderInfo(pendingW, pendingH, pendingFps))
            return
        }
        firstReqW = rw
        firstReqH = rh
        applyScreenProfile(rw, rh)
        resolveDesktopGeometry(rw, rh)
        // Mobis CCNC (h242): INIT_DONE with the fps the HU asked for, while the Baidu encoder runs at 20 fps
        val mobis = bridge.huMobisNx4c
        var fps = if (mobis) (if (rf in 1..30) rf else Handshake.DEFAULT_FPS) else chooseVideoFps(rf)
        // encoder ladder: size and frame rate the phone codec can really handle (before INIT_DONE - the size cannot change later)
        if (cfg.desktopVideo != null && !mobis) ladder.climb(rw, rh, fps)?.let { t ->
            if (t.w != mode.outW || t.h != mode.outH) applyDesktopGeometry(com.autobridge.app.aa.NativeDesktopGeometry(t.w, t.h, mode.bitrate))
            fps = t.fps
        }
        // the size is set by the video mode (default 1280x720 fps 30: the Honda HU accepts and shows it whole, verified in the car)
        val (w, h, why) = Triple(mode.outW, mode.outH, "мост: режим ${mode.label}")
        pendingW = w
        pendingH = h
        pendingFps = fps
        targetFps = if (mobis) AaBridgeCore.MOBIS_FPS else fps
        if (mobis) AppLog.i("видео: Mobis CCNC, INIT_DONE fps=$fps, энкодер ${AaBridgeCore.MOBIS_FPS} fps ${AaBridgeCore.MOBIS_BITRATE / 1000} кбит/с VBR")
        videoInited = true
        chosen = "${w}x$h ($why)"
        AppLog.i("== ОТВЕЧАЮ INIT_DONE ${w}x$h fps=$fps ($why; ГУ просит fps=$rf, настройка ${fpsSetting.name}${if (bridge.transcodeEnabled) "" else ", passthrough: частота не регулируется"})")
        CarLifeState.video = "ГУ просит $requested, кодирую ${w}x$h"
        updateReport { it.copy(reqW = rw, reqH = rh, reqFps = rf, appW = w, appH = h, appFps = fps) }
        sendCmd(Msg.VIDEO_ENCODER_INIT_DONE, Msgs.videoEncoderInfo(w, h, fps))
        sendCmd(Msg.FOREGROUND, null)
        // VW Tharu XR 2026 (CarLife 2.1) does not send START after INIT_DONE, waits for video and drops USB after ~5.5 s
        try {
            sched.schedule({
                if (!closed.get() && !carlifeStarted) {
                    AppLog.i("== START не пришёл за ${Handshake.START_FALLBACK_MS} мс после INIT_DONE: стартую видео сам")
                    onVideoStart()
                }
            }, Handshake.START_FALLBACK_MS, TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // the session is already closing
        }
    }

    private var desayLogged = false

    private fun logDesay() {
        if (!bridge.huDesayG6S || desayLogged) return
        desayLogged = true
        AppLog.i("== ГУ Desay G6S: маршрутный NAVI=1 выключен")
    }

    /**
     * Mobis CCNC (h242): Baidu-mode reactions that need the flag even before STATISTIC_INFO. The flag comes via HU_INFO
     * (fallback sign - the channel in STATISTIC_INFO), so this is called after both. Once per session.
     */
    private fun applyMobis() {
        if (!bridge.huMobisNx4c || mobisApplied) return
        mobisApplied = true
        transport.setWholeWrites(true)
        AppLog.i("== Mobis CCNC: запись в AOA как у Baidu (8 байт заголовка и весь inner по одному write), пустой VIDEO_DATA после ${MOBIS_KEEPALIVE_MS} мс тишины")
    }

    /** [Handshake.MIC_INIT_DELAY_MS] after STATISTIC_INFO Baidu initializes voice (CarlifeConnectHsgHandler :490-495). */
    private fun scheduleMobisMic() {
        if (!bridge.huMobisNx4c || mobisMicScheduled) return
        mobisMicScheduled = true
        try {
            sched.schedule({ sendMobisMic() }, Handshake.MIC_INIT_DELAY_MS, TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // the session is already closing
        }
    }

    private fun sendMobisMic() {
        if (closed.get()) return
        val items = huFeatureItems
        val what = Handshake.baiduMicStart(items ?: emptyList())
        val src = if (items == null) "FEATURE_CONFIG ещё не пришёл, решаю по умолчаниям Baidu" else "FEATURE_CONFIG: ${huFeature ?: "пусто"}"
        when (what) {
            Handshake.MicStart.END -> {
                AppLog.i("MIC -> ГУ: Mobis CCNC, MIC_RECORD_END как Baidu ($src)")
                sendCmd(Msg.MIC_RECORD_END, null)
            }
            Handshake.MicStart.WAKEUP_START -> {
                AppLog.i("MIC -> ГУ: Mobis CCNC, MIC_RECORD_WAKEUP_START как Baidu ($src)")
                sendCmd(Msg.MIC_RECORD_WAKEUP_START, null)
            }
            Handshake.MicStart.NONE -> AppLog.i("MIC: Mobis CCNC, Baidu тут ГУ ничего не шлёт ($src)")
        }
    }

    private fun onFeatureConfig(m: CmdMsg) {
        val fc = FeatureConfig.parse(m.body)
        if (fc == null) {
            AppLog.i("== FEATURE_CONFIG не разобрался: ${Hex.compact(m.body, 64)}")
            return
        }
        huFeature = fc.items.joinToString(" ") { "${it.first}=${it.second}" }
        huFeatureItems = fc.items
        bridge.onHuFeatureConfig(fc.value("AUDIO_TRANSMISSION_MODE"))
        // Baidu FeatureConfigManager.excute :241-243: VOICE_MIC -> MODULE_STATUS{moduleID=6, statusID=value} right away
        val voiceMic = fc.value("VOICE_MIC")
        if (bridge.huMobisNx4c && voiceMic != null) {
            AppLog.i("== VOICE_MIC=$voiceMic: Mobis CCNC, шлю MODULE_STATUS moduleID=$MODULE_MIC statusID=$voiceMic, как Baidu")
            sendCmd(Msg.MODULE_STATUS, Msgs.moduleStatusSingle(MODULE_MIC, voiceMic))
        }
        AppLog.i("== HU FEATURE_CONFIG (${fc.items.size} ключей), btAudio=${fc.huBtAudioSupport} btName=${fc.huBtName} btMAC=${fc.huBtMac}")
        for ((k, v) in fc.items) AppLog.i("   feature $k = $v")
        val enc = fc.value(FEATURE_CONTENT_ENCRYPTION)
        encryptionNeeded = enc?.let { it == 1 }
        AppLog.i("== CONTENT_ENCRYPTION=${enc ?: "нет в списке"}, CONNECT_TYPE=${fc.value("CONNECT_TYPE") ?: "нет"}")
        WLog.ev(WLog.HS, "FEATURE_CONFIG", "keys" to fc.items.size, "CONNECT_TYPE" to fc.value("CONNECT_TYPE"), "CONTENT_ENCRYPTION" to enc)
        if (enc == 1 && contentCrypto.state == CarLifeContentCrypto.State.CLEAR) {
            // Never upgrade a live projection or a TCP6 connection with prior non-CMD payloads.
            if ((!transport.caps.outerHeader && tcp6ContentGate == null) || videoInited) {
                close("CarLife content encryption requires a fresh session")
                return
            }
            try {
                synchronized(contentCrypto) {
                    if (closed.get()) return
                    check(tcp6ContentGate == null || tcp6ContentGate.begin())
                    if (!contentCrypto.begin()) return
                    AppLog.i("CarLife: content encryption requested by HU")
                    // Previous clear control/audio/video must leave before the RSA marker; priority must not reorder it.
                    // Normal submissions now enter the deferred queue until the ACK.
                    val request = Wire.cmdInner(Msg.MD_RSA_PUBLIC_KEY_REQUEST, null)
                    if (tcp6ContentGate != null) transport.send(Ch.CMD, request)
                    else transport.sendAfterPending(Ch.CMD, request)
                    sched.schedule({
                        if (contentCrypto.pending || tcp6ContentGate?.state == CarLifeTcp6EncryptionGate.State.WAIT_INIT)
                            close("CarLife content encryption timeout")
                    }, 10, TimeUnit.SECONDS)
                }
            } catch (_: Exception) {
                close("CarLife ordered encryption transition failed")
            }
        }
    }

    private fun onContentRsa(m: CmdMsg) {
        if (contentCrypto.state != CarLifeContentCrypto.State.WAIT_RSA) return
        try {
            synchronized(contentCrypto) {
                val fields = requireNotNull(PbReader.parse(m.body))
                val wrapped = contentCrypto.prepareKey(requireNotNull(PbReader.str(fields, 1)))
                sendCmd(Msg.MD_AES_KEY_SEND_REQUEST, PbWriter().string(1, wrapped).toByteArray())
            }
        } catch (_: Exception) {
            close("CarLife content encryption key rejected")
        }
    }

    private fun onContentAck(m: CmdMsg) {
        if (contentCrypto.state != CarLifeContentCrypto.State.WAIT_ACK) return
        if (m.truncated || m.body.isNotEmpty()) {
            close("CarLife invalid encryption acknowledgement")
            return
        }
        try {
            synchronized(contentCrypto) {
                if (!contentCrypto.acknowledge()) return
                check(tcp6ContentGate == null || tcp6ContentGate.acknowledged())
                // Queue READY before any deferred command. No projection is accepted while pending.
                sendCmd(Msg.MD_ENCRYPT_READY, null)
                val queued = deferredEncrypted.toList()
                deferredEncrypted.clear()
                deferredEncryptedBytes = 0
                for ((chan, inner) in queued) send(chan, inner)
            }
            AppLog.i("CarLife: content encryption active")
        } catch (_: Exception) {
            close("CarLife content encryption activation failed")
        }
    }

    /** START: the AA gate is reset, the stub (if active) starts with SPS+PPS+IDR. */
    @Synchronized private fun onVideoStart() {
        paused = false
        desktopVideoDelivery.start(SystemClock.elapsedRealtime())
        if (pendingW <= 0) {
            resolveDesktopGeometry()
            if (cfg.desktopVideo != null) {
                pendingFps = chooseVideoFps(0)
                targetFps = pendingFps
                videoInited = true // A late INIT must not resize a running Surface.
            }
            pendingW = mode.outW
            pendingH = mode.outH
            chosen = "${mode.outW}x${mode.outH} (START без INIT, мост, режим ${mode.label})"
        }
        carlifeStarted = true
        synchronized(videoLock) {
            csdPending = true
            lastVideoTx = SystemClock.elapsedRealtime()
        }
        CarLifeState.status = "видео: мост"
        bridge.onCarlifeStart()
        if (bannerText != null) startOrUpdatePlaceholder()
    }

    private fun startOrUpdatePlaceholder() {
        synchronized(srcLock) {
            val text = bannerText ?: return
            val cur = source
            if (cur != null) {
                cur.banner = text
                cur.requestKeyFrame()
                return
            }
            // Pioneer RM56E8B (h277), Mazda 20622111 (h359): the stub on USB also stays under the HU ceiling (without setEncoderBitrate: srcLock is held here)
            val stubBps = when {
                bridge.huPioneerRm56 -> minOf(mode.bitrate, AaBridgeCore.PIONEER_RM56_CEILING_BPS)
                bridge.huMazda20622111 -> minOf(mode.bitrate, AaBridgeCore.MAZDA_20622111_CEILING_BPS)
                bridge.huBonAuto20362105 -> minOf(mode.bitrate, AaBridgeCore.BONAUTO_20362105_CEILING_BPS)
                bridge.huHonda20772122 -> minOf(mode.bitrate, AaBridgeCore.HONDA_20772122_CEILING_BPS)
                else -> mode.bitrate
            }
            // h529: in passthrough with SPS cropping the stub is in the AA frame with the same margins, the HU sees no size change on AA.
            // On air too: with the "Also over Wi-Fi" checkbox it is passthrough there (stubInAaGeometry checks transcoding itself)
            val mobis = bridge.huMobisNx4c
            stubCropped = !mobis && bridge.stubInAaGeometry
            val s = if (mobis) {
                VideoSource(pendingW, pendingH, AaBridgeCore.MOBIS_FPS, mobisStubCeiling.current, this, baidu = true)
            } else if (stubCropped) {
                val (x, y) = bridge.spsCropOrigin
                VideoSource(mode.aaW, mode.aaH, pendingFps, stubBps, this, Rect(x, y, x + mode.outW, y + mode.outH))
            } else {
                VideoSource(pendingW, pendingH, pendingFps, if (air) bitratePolicy.current else stubBps, this,
                    matchDesktopSps = cfg.desktopVideo != null)
            }
            s.banner = text
            try {
                s.start()
                source = s
                AppLog.i("BRIDGE заглушка: энкодер ${s.encoderName} ${s.width}x${s.height}" +
                    (if (stubCropped) " (кадр AA, SPS-кроп до ${mode.outW}x${mode.outH})" else "") + ", текст '$text'")
            } catch (e: Exception) {
                AppLog.e("не удалось запустить энкодер заглушки", e)
                s.stop()
            }
        }
    }

    override fun sendVideo(payload: ByteArray): Boolean {
        if (closed.get() || paused) return false
        synchronized(videoLock) {
            if (videoOverflow()) return false
            lastVideoTx = SystemClock.elapsedRealtime()
            sendVideoData(withFixedSps(payload))
            return true
        }
    }

    override val isAir: Boolean get() = air

    override fun sendVideoTakeover(payload: ByteArray): Boolean {
        if (closed.get() || paused) return false
        synchronized(videoLock) {
            if (videoOverflow()) return false
            // under the same lock as the stub's onFrame: after an AA IDR none of its frames will go out
            acceptEncoder = false
            lastVideoTx = SystemClock.elapsedRealtime()
            sendVideoData(withFixedSps(payload))
            return true
        }
    }

    /**
     * Mazda 20622111 (h238/h359): on VIDEO_DATA larger than ~16 KiB the HU stops reading USB entirely. The frame is cut into chunks
     * of [AaBridgeCore.MAZDA_20622111_MAX_VIDEO_PACKET] bytes, each as a separate consecutive VIDEO_DATA (assuming the HU
     * joins the stream before the decoder). Other HUs get the frame in one packet, as before.
     */
    /** HUs that cut/hang USB on packets larger than ~16 KiB: Mazda 20622111 (h359), Bon-Auto 20362105 (h1111: IDR > ~18 KB = garbage, then the HU stops reading). */
    private val huSmallPackets get() = bridge.huMazda20622111 || bridge.huBonAuto20362105

    /** Stage 2 (ADR 0103): process CPU and memory and touch -> frame; logged every [RESOURCE_LOG_MS]. */
    private val cpuMeter = CpuMeter()
    private var resourceLoggedAt = 0L

    private fun logResources(now: Long) {
        if (now - resourceLoggedAt < RESOURCE_LOG_MS) return
        resourceLoggedAt = now
        val cpu = cpuMeter.sample(now, android.os.Process.getElapsedCpuTime()) ?: return
        val rt = Runtime.getRuntime()
        val heapMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val nativeMb = android.os.Debug.getNativeHeapAllocatedSize() / (1024 * 1024)
        val touch = touchToFrame.stats()?.let { "касание->кадр медиана ${it.medianMs} мс, p95 ${it.p95Ms} мс, макс ${it.maxMs} мс (n=${it.count})" }
            ?: "касание->кадр замеров нет"
        AppLog.i("ресурсы: CPU $cpu% ядра, heap $heapMb МБ, native $nativeMb МБ, потоков ${Thread.activeCount()}; $touch")
        val tf = touchToFrame.stats()
        val batt = runCatching { com.autobridge.app.metrics.Metrics.battery() }.getOrNull()
        if (batt != null) com.autobridge.app.metrics.Metrics.summary?.battery(batt.level, batt.tempC, batt.charging,
            com.autobridge.app.metrics.Metrics.sinceStart() / 1000)
        com.autobridge.app.metrics.Metrics.summary?.resources(cpu, heapMb, nativeMb, tf?.medianMs ?: -1, tf?.p95Ms ?: -1, sessionThermal.statusName)
        // user experience (ADR 0138): memory, battery current, launcher frames, slow touches
        val mem = runCatching { com.autobridge.app.metrics.Metrics.memory() }.getOrNull()
        val frames = com.autobridge.app.metrics.Metrics.frames.take()
        com.autobridge.app.metrics.Metrics.summary?.let { s ->
            if (mem != null) s.memory(mem.first, mem.second)
            batt?.currentMa?.let { s.current(it) }
            s.uiFrames(frames.frames, frames.jank, frames.freezes, frames.maxMs)
            if (tf != null) s.touches(tf.slow, tf.total)
        }
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.RES, "sample", "cpu" to cpu, "heapMb" to heapMb,
            "nativeMb" to nativeMb, "threads" to Thread.activeCount(), "touchP50" to tf?.medianMs, "touchP95" to tf?.p95Ms,
            "touchN" to tf?.count, "touchSlow" to tf?.slow, "thermal" to sessionThermal.statusName, "throttle" to thermalThrottle.level.name,
            "headroom" to sessionThermal.headroomOrNull(), "batt" to batt?.level, "battTemp" to batt?.tempC, "charging" to batt?.charging,
            "currentMa" to batt?.currentMa, "memAvailMb" to mem?.first, "memLow" to mem?.second,
            "uiFrames" to frames.frames, "uiJank" to frames.jank, "uiFreezes" to frames.freezes, "uiFrameMaxMs" to frames.maxMs)
    }

    private fun sendVideoData(data: ByteArray) {
        if (data.isNotEmpty()) touchToFrame.onFrame(SystemClock.elapsedRealtime())
        // whole frame size, before slicing: TX sees only chunks, where the maximum always hits the limit (h1063)
        if (data.size > vMaxWin) vMaxWin = data.size
        if (data.size > vMaxKeyWin && AnnexB.nalTypes(data).contains(5)) vMaxKeyWin = data.size
        val max = AaBridgeCore.MAZDA_20622111_MAX_VIDEO_PACKET - if (contentCrypto.active) 16 else 0
        if (huSmallPackets && data.size > max) vSplitWin++
        if (!huSmallPackets || data.size <= max) {
            send(Ch.VIDEO, Wire.dataInner(Msg.VIDEO_DATA, videoTimeMs(), data))
            return
        }
        if (!splitLogged) {
            splitLogged = true
            AppLog.i("видео: ${if (bridge.huBonAuto20362105) "Bon-Auto 20362105" else "Mazda 20622111"}, кадр ${data.size} Б режу на ${(data.size + max - 1) / max} VIDEO_DATA по ≤ $max Б")
        }
        val ts = videoTimeMs()
        var off = 0
        while (off < data.size) {
            val end = minOf(off + max, data.size)
            send(Ch.VIDEO, Wire.dataInner(Msg.VIDEO_DATA, ts, data.copyOfRange(off, end)))
            off = end
        }
    }

    /** All H.264 to the HU (bridge, interception, stub) goes through AnnexB.fixSps: the HU does not accept the Exynos SPS signature. */
    private fun withFixedSps(payload: ByteArray): ByteArray {
        val out = AnnexB.fixSps(payload, pendingW, pendingH)
        if (out !== payload && !spsFixLogged) {
            spsFixLogged = true
            val i = payload.indices.firstOrNull { payload[it] != out[it] } ?: return out
            val from = maxOf(0, i - 4)
            AppLog.i("видео: SPS в ГУ исправлен под ${pendingW}x$pendingH: ${Hex.compact(payload.copyOfRange(from, i + 4), 8)}" +
                " -> ${Hex.compact(out.copyOfRange(from, i + 4), 8)}")
        }
        return out
    }

    /**
     * Video queue overflow: more than 30 frames already queued or their bytes exceed ~500 ms of drain (512 KB until the drain is measured).
     * Checked before adding a new frame: an IDR is always accepted into an empty queue. Rejection = the caller drops the frame
     * and waits for an IDR (bridge: outGotIdr=false; stub: csdPending=true); a P-frame after a lost frame must not be sent.
     */
    private fun videoOverflow(): Boolean {
        val over = VideoQueueLimit.overflow(transport.queuedVideoFrames, transport.queuedVideoBytes, transport.drainBytesPerSec)
        if (over) {
            lastOverflowMs = SystemClock.elapsedRealtime()
            overflows++
        }
        return over
    }

    override fun videoStats(): LinkVideoStats {
        val bytes = transport.queuedVideoBytes
        val rate = transport.drainBytesPerSec
        return LinkVideoStats(rate, VideoQueueLimit.backlogMs(bytes, rate), transport.queuedVideoFrames, bytes)
    }

    /**
     * Encoder bitrate adaptation (every 100 ms): backlog and drain -> BitratePolicy -> MediaCodec.setParameters on the fly.
     * Transcoding only: in passthrough AA H.264 goes as is, the bitrate would not change.
     */
    private fun adaptBitrate() {
        try {
            if (closed.get() || !carlifeStarted) return
            if (bridge.huMobisNx4c) {
                if (!mobisAdaptLogged) {
                    mobisAdaptLogged = true
                    AppLog.i("видео: Mobis CCNC, адаптация по бэклогу выключена: энкодер ${AaBridgeCore.MOBIS_BITRATE / 1000} кбит/с VBR, как Baidu, вниз только по размеру IDR > ${IdrBitrateCeiling.LIMIT_BYTES / 1024} КБ")
                }
                return
            }
            if (!bridge.transcodeEnabled) {
                if (!passthroughBitrateLogged) {
                    passthroughBitrateLogged = true
                    AppLog.i("видео: passthrough, адаптация битрейта недоступна (H.264 AA идёт как есть)")
                }
                return
            }
            // on air the policy also drives the stub (CBR at the ceiling while AA starts); on USB the stub is not touched
            val placeholder = if (air && !bridge.isTranscoding) source else null
            if (!bridge.isTranscoding && placeholder == null) return
            val now = SystemClock.elapsedRealtime()
            val rate = transport.drainBytesPerSec
            val qf = transport.queuedVideoFrames
            if (qf > maxQueueFrames) maxQueueFrames = qf
            val real = VideoQueueLimit.backlogMs(transport.queuedVideoBytes, rate)
            val sinceOverflow = lastOverflowMs.let { if (it == NEVER_MS) -1L else now - it }
            ceilings.applyAll()
            val old = bitratePolicy.current
            adaptFps(now, real)
            val bps = bitratePolicy.update(now, VideoQueueLimit.policyBacklogMs(real, sinceOverflow), rate) ?: return
            if (placeholder?.setBitrate(bps) ?: bridge.setEncoderBitrate(bps)) {
                val who = if (placeholder != null) "заглушки" else "энкодера"
                AppLog.i("видео: битрейт $who ${old / 1000} -> ${bps / 1000} кбит/с (${bitratePolicy.lastReason}; потолок ${bitratePolicy.ceilingBps / 1000})")
                if (air) WLog.ev(WLog.VIDEO, "bitrate", "fromKbps" to old / 1000, "toKbps" to bps / 1000,
                    "src" to if (placeholder != null) "placeholder" else "aa", "why" to bitratePolicy.lastReason)
            }
        } catch (e: Exception) {
            AppLog.e("адаптация битрейта", e)
        }
    }

    /**
     * ADR 0142: the link stays congested although the bitrate went down - fewer frames per second. Not with a fixed
     * frame-rate setting or the CR-V 2026 fixed pacer (both are the user's or the head unit's choice). Mobis and
     * passthrough never get here (returned earlier in [adaptBitrate]).
     */
    private fun adaptFps(now: Long, backlogMs: Long) {
        val refused = audioRefused.getAndSet(false)
        if (fpsSetting.fixed != null || bridge.crvDesktopPacing || !bridge.isTranscoding) return
        val stalled = transport.writeStallMs >= LINK_STALL_WARN_MS
        val old = congestionCap
        val cap = congestionFps.update(now, backlogMs, stalled, refused, targetFps) ?: return
        congestionCap = cap
        val fps = thermalThrottle.capFps(wantedFps())
        bridge.setTargetFps(fps)
        AppLog.i("видео: fps по загрузке канала $old -> $cap (${congestionFps.lastReason}; цель ГУ $targetFps, в энкодер $fps)")
        com.autobridge.app.metrics.Metrics.fpsCap(cap, congestionFps.downs)
    }

    /** VW ID / Honda 20772122 and Mobis safeguard: IDR size adjusts the bitrate ([HuBitrateCeilings]); the frame has already gone. */
    override fun onEncodedKeyFrame(size: Int) {
        if (bridge.huMobisNx4c) {
            ceilings.mobisKeyFrame(size, mobisAaCeiling, "энкодера") { bridge.setEncoderBitrate(it) }
            return
        }
        ceilings.onEncodedKeyFrame(size)
    }

    /** Bridge audio: MEDIA/TTS channel, 12-byte header; time = millis & 0xFFFFFFFF in DATA, 0 in INIT/STOP (like Baidu). */
    override fun sendAudio(channel: Int, type: Int, payload: ByteArray): Boolean {
        if (closed.get() || tcp6ContentGate?.allowsOutgoing(channel, payload.size) == false) return false
        if (payload.isNotEmpty() && transport.queueSize(channel) > MAX_AUDIO_QUEUE) {   // audio must not choke video in the queue
            audioRefused.set(true)
            return false
        }
        val isData = type == CarlifeAudio.MEDIA_DATA || type == CarlifeAudio.TTS_DATA || type == CarlifeAudio.VR_DATA
        val time = if (isData) (System.currentTimeMillis() and 0xFFFFFFFFL).toInt() else 0
        send(channel, Wire.dataInner(type, time, payload))
        return true
    }

    /** h425: the MEDIA_DATA tail not yet written to USB is dropped (the HU went into a call and does not read). The queue is shared: other channels are not touched. */
    override fun dropQueuedMedia(): Int {
        if (closed.get()) return 0
        return transport.dropQueued(Ch.MEDIA) { it.size >= 12 && Wire.u32(it, 8) == CarlifeAudio.MEDIA_DATA }
    }

    /** MODULE_STATUS about one module (NAVI before TTS, MUSIC on MEDIA INIT/PAUSE), like Baidu ModuleStatusManage. */
    override fun sendModuleStatus(module: Int, status: Int): Boolean {
        if (closed.get()) return false
        sendCmd(Msg.MODULE_STATUS, Msgs.moduleStatusSingle(module, status))
        return true
    }

    /** CMD GO_TO_DESKTOP (MD -> HU, empty body): the HU shows its own desktop. */
    override fun goToDesktop() {
        if (closed.get()) return
        AppLog.i("-> ГУ: GO_TO_DESKTOP")
        sendCmd(Msg.GO_TO_DESKTOP, null)
    }

    /**
     * Microphone recording on the HU like the Baidu MD: start = MIC_RECORD_RECOG_START (VrManager.sendStartRecogMsgToVehicle)
     * and MODULE_STATUS VR=1 (prepareShowVr); stop = MIC_RECORD_END (sendRecordEndMsgToVehicle) and VR=0 (prepareCloseVr).
     */
    override fun requestMicRecord(start: Boolean): Boolean {
        if (closed.get()) return false
        if (start) {
            micRxPackets = 0
            micRxBytes = 0
            AppLog.i("MIC -> ГУ: MIC_RECORD_RECOG_START${if (cfg.micVrStatus) " + MODULE_STATUS VR=1" else ""}")
            sendCmd(Msg.MIC_RECORD_RECOG_START, null)
            if (cfg.micVrStatus) {
                lastOwnVrOnMs = SystemClock.elapsedRealtime()
                sendCmd(Msg.MODULE_STATUS, Msgs.moduleStatusSingle(MODULE_VR, 1))
            }
        } else {
            AppLog.i("MIC -> ГУ: MIC_RECORD_END${if (cfg.micVrStatus) " + MODULE_STATUS VR=0" else ""}; с ГУ принято $micRxPackets пакетов, $micRxBytes Б")
            sendCmd(Msg.MIC_RECORD_END, null)
            if (cfg.micVrStatus) sendCmd(Msg.MODULE_STATUS, Msgs.moduleStatusSingle(MODULE_VR, 0))
        }
        return true
    }

    // ---------------- AA metadata -> CarLife: CarLifeMeta (ADR 0109, portion 9) ----------------

    override fun sendMediaInfo(info: CarlifeMediaInfo): Boolean = meta.sendMediaInfo(info)

    override fun sendMediaProgress(progressBar: Int): Boolean = meta.sendMediaProgress(progressBar)

    override fun sendNaviTurn(info: NaviTurnInfo): Boolean = meta.sendNaviTurn(info)

    /** Bridge transcoder: AA decoder (mode frame) -> crop -> encoder Surface (mode output). null if MediaCodec failed to start. */
    override fun createTranscoder(out: TranscodeOutput): VideoTranscoder? = createBridgeEncoder(out, false)

    override fun createSurfaceEncoder(out: TranscodeOutput): VideoTranscoder? = createBridgeEncoder(out, true)

    private fun createBridgeEncoder(out: TranscodeOutput, directSurface: Boolean): VideoTranscoder? =
        createBridgeEncoderInner(out, directSurface).also { t ->
            if (t != null) lastEncoder = t
            if (t != null && directSurface) ladder.onDesktopEncoder()
            val tc = t as? com.autobridge.app.aa.AaTranscoder
            updateReport { it.copy(encoder = tc?.encoderName ?: it.encoder, placeholder = !directSurface,
                appKbps = (t?.currentBitrate ?: 0) / 1000) }
        }

    /** Update [CarLifeState.report] (from any thread: a single reference write). */
    private fun updateReport(change: (VideoReport) -> VideoReport) {
        if (closed.get()) return
        CarLifeState.report = change(CarLifeState.report ?: VideoReport())
    }

    /** The last created encoder: its current (adaptive) bitrate goes into "applied". */
    @Volatile private var lastEncoder: VideoTranscoder? = null
    private var reportAt = 0L
    private var reportFrames = 0L
    private var reportBytes = 0L
    private var reportLoggedAt = 0L

    /** Every 5 s: measured frame rate and bitrate, drops, queue, desktop error; every 30 s (and on new findings) - a log line. */
    private fun measureReport(now: Long) {
        val window = now - reportAt
        val (fps, kbps) = VideoReport.measure(vFrames - reportFrames, vBytes - reportBytes, window)
        reportAt = now
        reportFrames = vFrames
        reportBytes = vBytes
        val before = CarLifeState.report?.notes()
        updateReport { it.copy(measFps = fps, measKbps = kbps, dropped = vDropped, backlogMs = videoStats().backlogMs,
            maxWriteMs = transport.takeMaxWriteMs(),
            error = bridge.desktopVideoError, placeholder = it.placeholder || bridge.desktopVideoError != null, appKbps = lastEncoder?.currentBitrate?.div(1000)?.takeIf { k -> k > 0 } ?: it.appKbps) }
        ladder.judge(now, fps)
        val r = CarLifeState.report ?: return
        if (!r.placeholder) com.autobridge.app.metrics.Metrics.summary?.video(fps, kbps, r.dropped, r.backlogMs, r.maxWriteMs, r.encoder)
        if (now - reportLoggedAt >= 30_000 || r.notes() != before) {
            reportLoggedAt = now
            AppLog.i(r.logLine())
            com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.VIDEO, "check", "fps" to fps, "kbps" to kbps,
                "appliedKbps" to r.appKbps, "dropped" to r.dropped, "backlogMs" to r.backlogMs, "writeMs" to r.maxWriteMs,
                "encoder" to r.encoder, "source" to if (r.placeholder) "placeholder" else "desktop", "notes" to r.notes().joinToString(",").ifEmpty { "-" })
        }
    }

    private fun createBridgeEncoderInner(out: TranscodeOutput, directSurface: Boolean): VideoTranscoder? = try {
        if (directSurface) {
            require(DesktopVideoGeometry.matchesNative(mode)) { "Desktop encoder requires native ${DesktopVideoGeometry.outLabel} geometry" }
            encodingSurface = true
        }
        ceilings.applyAll()
        val mobis = bridge.huMobisNx4c   // Baidu: 20 fps, VBR up to 3.84 Mbit/s, bitrate driven only by the IDR ceiling (mobisKeyFrame)
        if (directSurface) {
            // A thermal transition may have happened while the lower-bitrate placeholder
            // was active. Apply that same level to the newly selected Surface policy.
            bitratePolicy.setThermalCap(if (thermalThrottle.level == ThermalLevel.NORMAL) Int.MAX_VALUE
                else thermalThrottle.capBitrate(bitratePolicy.ceilingBps))
        }
        val actualBps = if (mobis) mobisAaCeiling.current else bitratePolicy.current
        if (directSurface) {
            AppLog.i("DEX video quality native=${mode.outW}x${mode.outH} singleEncode=true " +
                "targetKbps=${actualBps / 1000} ceilingKbps=${bitratePolicy.ceilingBps / 1000} " +
                "profile=${bitratePolicy.profile.name} adaptive=true", false)
        }
        val fps = thermalThrottle.capFps(if (mobis) AaBridgeCore.MOBIS_FPS else wantedFps())
        AaTranscoder(
            mode.outW, mode.outH, fps, actualBps, out, { AppLog.i(it, false) },
            srcWidth = if (directSurface) mode.outW else mode.aaW,
            srcHeight = if (directSurface) mode.outH else mode.aaH,
            crop = if (directSurface) com.autobridge.app.aa.VideoCrop.NONE else mode.cropFor(bridge.marginsAtBottom),
            tuning = if (bridge.huHonda20772122) "iqpmin=${AaBridgeCore.HONDA_20772122_I_QP_MIN}" else "",   // the HU flag is set by STATISTIC_INFO before the encoder is created
            baidu = mobis, directSurface = directSurface,
            preferredEncoder = if (directSurface) ladder.pick?.encoder else null,
            capabilityFps = if (mobis) AaBridgeCore.MOBIS_FPS else targetFps,
            limitedRange = bridge.videoLimitedRange,
            pacer30 = bridge.crvDesktopPacing,
        ).also { it.start() }
    } catch (e: Exception) {
        AppLog.e("BRIDGE транскодер не создан", e)
        null
    }

    override fun showPlaceholder(text: String) {
        bannerText = text
        synchronized(videoLock) {
            if (!acceptEncoder) csdPending = true
            acceptEncoder = true
        }
        if (carlifeStarted && !closed.get()) {
            synchronized(videoLock) { csdPending = true }
            startOrUpdatePlaceholder()
        }
    }

    override fun placeholderSnapshot(): android.graphics.Bitmap? = try {
        synchronized(srcLock) { source }?.snapshot()
    } catch (e: Exception) {
        AppLog.e("снимок заглушки для перехода", e)
        null
    }

    override fun hidePlaceholder() {
        synchronized(videoLock) { acceptEncoder = false }
        bannerText = null
        val old = synchronized(srcLock) {
            val o = source
            source = null
            o
        }
        if (old != null) Thread({ old.stop() }, "cl-placeholder-stop").start()
    }

    // ---------------- TOUCH ----------------

    // ---------------- writing ----------------

    private fun sendCmd(type: Int, body: ByteArray?) = send(Ch.CMD, Wire.cmdInner(type, body))

    private fun send(chan: Int, inner: ByteArray) {
        if (closed.get()) return
        try {
            synchronized(contentCrypto) {
                if (closed.get()) return
                val header = if (Ch.isCmdStyle(chan)) 8 else 12
                val bodySize = (inner.size - header).coerceAtLeast(0)
                tcp6ContentGate?.observeClearPayload(chan, bodySize)
                if (tcp6ContentGate?.allowsOutgoing(chan, bodySize) == false) return
                val type = if (chan == Ch.CMD && inner.size >= 8) Wire.u32(inner, 4) else -1
                val negotiation = type == Msg.MD_RSA_PUBLIC_KEY_REQUEST || type == Msg.MD_AES_KEY_SEND_REQUEST
                if (contentCrypto.pending && !negotiation) {
                    check(deferredEncrypted.size < 64 && inner.size <= 262144 - deferredEncryptedBytes)
                    deferredEncrypted.add(chan to inner)
                    deferredEncryptedBytes += inner.size
                    return
                }
                val packet = contentCrypto.protect(chan, inner)
                if (huSmallPackets && packet.size > AaBridgeCore.MAZDA_20622111_MAX_VIDEO_PACKET + 12) {
                    AppLog.i("CarLife: packet ch$chan ${packet.size} exceeds HU limit")
                    return
                }
                if (chan == Ch.VIDEO && packet !== inner) {
                    val frame = Wire.parseData(inner)
                    if (frame != null && frame.type == Msg.VIDEO_DATA) {
                        encryptedVideoNals[packet] = AnnexB.nalTypes(frame.data)
                    }
                }
                transport.send(chan, packet)
            }
        } catch (_: Exception) {
            close("CarLife content encryption or transport send failed")
        }
    }

    /** After writing to the transport (writer thread). */
    private fun logTx(chan: Int, inner: ByteArray) {
        if (closed.get()) return
        desktopAudioOutputLease.writeCompleted(SystemClock.elapsedRealtime())
        if (Ch.isCmdStyle(chan)) {
            val m = Wire.parseCmd(inner) ?: return
            if (contentCrypto.pending || contentCrypto.active || m.type == Msg.MD_AES_KEY_SEND_REQUEST || m.type == Msg.MD_RSA_PUBLIC_KEY_REQUEST) {
                AppLog.i("TX ${Ch.name(chan)} ${Msg.name(m.type)} len=${m.declaredLen}", ui = false)
                return
            }
            val decoded = if (m.body.isEmpty()) null else PbText.render(m.body, Schemas.byType[m.type])
            // track progress - once a second, distance update (action 2) - too: to the file, not the UI
            val quiet = m.type == Msg.MEDIA_PROGRESS_BAR ||
                (m.type == Msg.NAVI_NEXT_TURN_INFO && PbReader.parse(m.body)?.let { PbReader.int(it, 1) } == 2)
            AppLog.msg("TX", chan, inner.size, m.type, m.declaredLen, decoded, inner, ui = !quiet)
        } else {
            val m = Wire.parseData(inner) ?: return
            desktopVideoDelivery.writeCompleted(chan, m.type, m.data.size, SystemClock.elapsedRealtime())
            if (chan != Ch.VIDEO) { // bridge audio: INIT/STOP always, DATA - the first ones and every 200th
                audioTx++
                if (m.type == CarlifeAudio.TTS_INIT) ttsTxSinceInit = 0
                val ttsHead = m.type == CarlifeAudio.TTS_DATA && ++ttsTxSinceInit <= TTS_TX_LOGGED
                if (m.data.size <= 16 || audioTx <= 3 || audioTx % 200 == 0L || ttsHead) {
                    AppLog.i(
                        "TX ${Ch.name(chan)} ${Msg.hex(m.type)} ${Msg.name(m.type)} len=${m.data.size} time=${m.time} #$audioTx" +
                            (if (m.data.size <= 16) " ${Hex.compact(m.data, 16)}" else ""), ui = false
                    )
                }
                return
            }
            if (m.data.isEmpty()) { // keepalive on PAUSE: empty VIDEO_DATA (Desay) or VIDEO_HEARTBEAT (VW 20082120)
                vBeats++
                if (vBeats <= 3) AppLog.msg("TX", chan, inner.size, m.type, m.declaredLen, null, inner)
                return
            }
            vFrames++
            vBytes += m.data.size
            if (vFrames == 1L) {
                WLog.ev(WLog.HS, "first-video", "bytes" to m.data.size)
                val ms = com.autobridge.app.metrics.Metrics.sinceStart()
                com.autobridge.app.metrics.Metrics.summary?.firstVideo(ms)
                com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.LINK, "first-video", "ms" to ms, "bytes" to m.data.size)
            }
            val metadata = synchronized(contentCrypto) { encryptedVideoNals.remove(inner) }
            val nals = metadata ?: if (contentCrypto.active) emptyList() else AnnexB.nalTypes(m.data)
            val key = nals.contains(5)
            if (key) vKeys++
            if (vFrames <= 5 || key) {
                if (metadata != null || contentCrypto.active) {
                    AppLog.i("TX encrypted VIDEO len=${m.declaredLen} nal=$nals", ui = vFrames <= 5)
                } else AppLog.msg("TX", chan, inner.size, m.type, m.declaredLen, "nal=$nals", inner, ui = vFrames <= 5)
            }
        }
    }

    // ---------------- video from the encoder ----------------

    override fun onConfig(csd: ByteArray) {
        this.csd = csd
        val types = AnnexB.nalTypes(csd)
        var prof = ""
        if (csd.size > 8 && types.firstOrNull() == 7) {
            // [00 00 00 01][SPS header][profile_idc][constraints][level_idc]
            prof = " profile_idc=${csd[5].toInt() and 0xFF} constraints=0x%02X level_idc=${csd[7].toInt() and 0xFF}".format(csd[6].toInt() and 0xFF)
        }
        AppLog.i("энкодер: codec config ${csd.size} байт nal=$types$prof")
        AppLog.detail(Hex.dump(csd, 128))
    }

    override fun onFrame(data: ByteArray, key: Boolean) {
        if (closed.get() || paused) return
        synchronized(videoLock) {
            if (!acceptEncoder) return   // stub hidden (AA video running): the remaining encoder frames are not needed
            onEncoderFrame(data, key)
        }
    }

    private fun onEncoderFrame(data: ByteArray, key: Boolean) {
        if (key && bridge.huMobisNx4c) ceilings.mobisKeyFrame(data.size, mobisStubCeiling, "заглушки") { source?.setBitrate(it) }
        if (!key && csdPending) {
            vDropped++
            return // nothing is sent before the first IDR (the first packet must start with SPS)
        }
        if (videoOverflow()) {
            // frame lost: no P-frame may follow it, wait for an IDR again (csdPending), IDR requested no more than once per 1.5 s
            vDropped++
            csdPending = true
            if (placeholderIdr.tryRequest(SystemClock.elapsedRealtime())) source?.requestKeyFrame()
            return
        }
        var payload = data
        if (key) {
            val c = csd
            if (csdPending && c != null && !AnnexB.startsWithSps(data)) payload = AnnexB.glue(c, data)
            csdPending = false
            if (stubCropped) payload = bridge.stubSpsCrop(payload)
        }
        lastVideoTx = SystemClock.elapsedRealtime()
        sendVideoData(withFixedSps(payload))
    }

    override fun onError(msg: String, t: Throwable?) {
        AppLog.e(msg, t)
        CarLifeState.status = "ОШИБКА: $msg: ${t?.message}"
    }

    // ---------------- timer ----------------

    private var lastStatsAt = 0L
    private var lastStatsFrames = 0L

    // There are NO empty keepalives while video is running: frames are provided by the encoder (repeat-previous-frame-after 100 ms).
    // On PAUSE (HU in its menu/on its own source) the channel is otherwise silent:
    // - Desay G6S (Mazda CX-5) drops USB after ~22 s of silence (EIO, a tester's log 2026-10-12): empty VIDEO_DATA 0x20001,
    //   like Baidu sendEmptyPacketBackground, every 2 s over USB and every ~1 s on air (HUs on Wi-Fi drop the video socket sooner);
    // - VW channel 20082120 drops the channel 3.6-4 s after PAUSE even with 0x20001 every 1-2 s (h93, logs 2026-10-15 USB
    //   and 2026-10-16 Wi-Fi), the FOREGROUND reconnect pulled the user from the HU menu into CarLife: VIDEO_HEARTBEAT 0x20002 right away
    //   and every 100 ms, like Baidu Recorder.sendEmptyPacketBackground (~50 ms). VW CNS3 channel 20082122 the same,
    //   after ~5.6 s (h222, 2026-10-17 USB).
    // - Desay G6S on air (h211, reversing): empty VIDEO_DATA every 900 ms does not hold, after 24-28 s the HU tears down
    //   Wi-Fi Direct; only pauses up to 25 s survived. On pause Baidu sends exactly VIDEO_HEARTBEAT (Recorder:906-926),
    //   we send it every 100 ms; over USB Desay keeps VIDEO_DATA.
    /**
     * HUs that need VIDEO_HEARTBEAT every 100 ms on PAUSE: VW 20082120/20082122 (h93, h222), VW BT 1420 on air
     * (a tester 2026-10-18: without keepalive on PAUSE the HU closed the socket after ~1 min, with empty VIDEO_DATA it dropped on START)
     * and Desay G6S on air (h211).
     */
    private val pauseHeartbeatHu: Boolean
        get() = bridge.huVw20082120 || (air && (bridge.huVwBt1420 || bridge.huDesayG6S))

    private fun pauseHeartbeat() {
        if (closed.get()) return
        if (!paused) {
            idleHeartbeat()
            return
        }
        val (type, period) =
            if (pauseHeartbeatHu) Msg.VIDEO_HEARTBEAT to PAUSE_HEARTBEAT_MS else Msg.VIDEO_DATA to pauseKeepaliveMs
        val now = SystemClock.elapsedRealtime()
        if (now - lastVideoTx < period) return
        if (vBeats == 0L) AppLog.i("видео: PAUSE, шлю пустой ${Msg.name(type)} раз в $period мс, чтобы ГУ не рвало USB")
        lastVideoTx = now
        send(Ch.VIDEO, Wire.dataInner(type, videoTimeMs(), ByteArray(0)))
    }

    /**
     * VW CNS2 Delphi 20082114 (h425, log 2026-10-24): AA sends no frames on a static screen, after 6.4 s without video the HU
     * dropped USB (EIO), pauses up to 5.1 s passed. Outside PAUSE, after [IDLE_HEARTBEAT_MS] without frames send VIDEO_HEARTBEAT,
     * as on PAUSE, and then with the same step while AA is silent. Skoda CNS3 21290002 the same (h625, 2026-10-30: EIO after
     * 5.7 s of AA idle).
     */
    private fun idleHeartbeat() {
        if (!bridge.huIdleVideoHeartbeat || !carlifeStarted || vFrames == 0L) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVideoTx < IDLE_HEARTBEAT_MS) return
        if (!idleBeatLogged) {
            idleBeatLogged = true
            AppLog.i("видео: AA молчит ${now - lastVideoTx} мс, шлю пустой VIDEO_HEARTBEAT раз в $IDLE_HEARTBEAT_MS мс, чтобы ГУ не рвало USB")
        }
        lastVideoTx = now
        send(Ch.VIDEO, Wire.dataInner(Msg.VIDEO_HEARTBEAT, videoTimeMs(), ByteArray(0)))
    }

    /**
     * Mobis CCNC (h242): like Baidu (Recorder.sendEmptyPacketForeground, VideoOutputThread :404-410, :545-581) -
     * after START and until PAUSE, if no VIDEO_DATA went out for >= 200 ms, send an empty VIDEO_DATA (length 0, time = unix seconds)
     * and repeat every 200 ms of silence. Including the gap between START and the first IDR (lastVideoTx is set by onVideoStart).
     * Not VIDEO_HEARTBEAT 0x20002. On PAUSE the existing [pauseHeartbeat] works.
     */
    private fun mobisKeepalive() {
        if (closed.get() || !bridge.huMobisNx4c || !carlifeStarted || paused) return
        synchronized(videoLock) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastVideoTx < MOBIS_KEEPALIVE_MS) return
            if (!mobisBeatLogged) {
                mobisBeatLogged = true
                AppLog.i("видео: Mobis CCNC, ${now - lastVideoTx} мс без VIDEO_DATA, шлю пустой VIDEO_DATA 0x20001 раз в $MOBIS_KEEPALIVE_MS мс тишины, как Baidu")
            }
            lastVideoTx = now
            send(Ch.VIDEO, Wire.dataInner(Msg.VIDEO_DATA, videoTimeMs(), ByteArray(0)))
        }
    }

    /** Stage 4 (ADR 0089): writing hangs - the link weakens; logged once per episode, before EIO/timeout arrives. */
    private var linkStallLogged = false

    private fun checkLinkStall(now: Long) {
        val stall = transport.writeStallMs
        if (stall >= LINK_STALL_WARN_MS && !linkStallLogged) {
            linkStallLogged = true
            AppLog.i("LINK WEAK: запись в ГУ висит $stall мс (${transport.caps.kind}), видео в очереди=${transport.queuedVideoFrames}")
            com.autobridge.app.metrics.Metrics.linkWeak = true
            linkWeakBitrate(now)
        } else if (stall == 0L && linkStallLogged) {
            linkStallLogged = false
            AppLog.i("LINK OK: запись в ГУ снова идёт")
            com.autobridge.app.metrics.Metrics.linkWeak = false
        }
    }

    /** ADR 0102: on a weak link step the bitrate down right away, without waiting for EIO; Mobis and passthrough are not touched. */
    private fun linkWeakBitrate(now: Long) {
        if (!bridge.transcodeEnabled || bridge.huMobisNx4c) return
        val old = bitratePolicy.current
        val bps = bitratePolicy.linkWeak(now) ?: return
        bridge.setEncoderBitrate(bps)
        AppLog.i("LINK WEAK: битрейт ${old / 1000} -> ${bps / 1000} кбит/с")
    }

    private fun tick() {
        if (closed.get()) return
        val now = SystemClock.elapsedRealtime()
        sessionThermal.check(now)
        if (carlifeStarted && !callsLedgered) {
            callsLedgered = true
            AppLog.i(SettingsLedger.record(SettingsLedger.Row("calls.to_hu", if (callsOn) "on" else "off",
                if (bridge.huReportsCalls) "VW CNS2/CNS3" else "no", if (callsOn && bridge.huReportsCalls) "report" else "log-only")), false)
        }
        if (transport.rxBytes == 0L && now - t0 > SILENCE_MS && (now - t0) % 10_000 < 1000) {
            AppLog.i("ГУ не прислало ни одного байта за ${(now - t0) / 1000} с (ждём HU_PROTOCOL_VERSION)")
            CarLifeState.status = "ГУ молчит, байт от него нет"
        }
        checkLinkStall(now)
        logResources(now)
        if (now - reportAt >= 5000 && CarLifeState.report != null) measureReport(now)
        if (now - lastStatsAt >= 5000 && (vFrames > 0 || vBeats > 0)) {
            AppLog.i("видео: отправлено кадров=$vFrames (ключевых=$vKeys) байт=$vBytes heartbeat=$vBeats сброшено=$vDropped очередь=${transport.queueSize(Ch.VIDEO)} (+${vFrames - lastStatsFrames} за ${(now - lastStatsAt) / 1000}с) макс кадр=$vMaxWin Б, макс ключевой=$vMaxKeyWin Б" +
                if (huSmallPackets) ", порезано кадров=$vSplitWin" else "")
            vMaxWin = 0
            vMaxKeyWin = 0
            vSplitWin = 0
            lastStatsAt = now
            lastStatsFrames = vFrames
            CarLifeState.video = "$chosen; кадров=$vFrames hb=$vBeats"
        }
    }

    private fun logSummary(reason: String) {
        val sb = StringBuilder("== РЕЗЮМЕ СЕССИИ (${(SystemClock.elapsedRealtime() - t0) / 1000} с, причина: $reason)\n")
        sb.append("  принято байт: ${transport.rxBytes}\n")
        sb.append("  версия протокола ГУ: $huVersion\n")
        sb.append("  HU_AUTHEN_REQUEST: ${if (sawAuthRequest) "ПРИШЁЛ randomValue=$authRandom" else "не приходил"}\n")
        sb.append("  HU_AUTHEN_RESULT: ${huAuthResult ?: "не приходил"}\n")
        sb.append("  запрошенное разрешение: $requested; ответ: $chosen\n")
        sb.append("  тач: ${touchInput.touchMode}, событий=${touchInput.touchCount}\n")
        sb.append("  видео: кадров=$vFrames ключевых=$vKeys heartbeat=$vBeats сброшено=$vDropped\n")
        sb.append("  нагрев: статус ${sessionThermal.statusName}, макс. ступень ${thermalThrottle.maxLevel.name}, разгрузка ${thermalThrottle.throttledMs / 1000} с\n")
        sb.append("  HU_INFO: ${huInfo ?: "не приходил"}\n")
        sb.append("  принятые типы: ")
        for ((t, c) in rxByType) sb.append("${Msg.hex(t)} ${Msg.name(t)} x$c; ")
        AppLog.i(sb.toString().trimEnd(), ui = false)
        AppLog.i("резюме записано в лог (сессия ${reason})")
    }

    companion object {
        const val FPS = Handshake.DEFAULT_FPS

        private const val TTS_TX_LOGGED = 8           // TTS_DATA after INIT with the transport write time (h222)
        private const val RESOURCE_LOG_MS = 30_000L
        private const val LINK_STALL_WARN_MS = 1500L   // a longer write - "LINK WEAK" in the log (ADR 0089)
        private const val MAX_AUDIO_QUEUE = 180       // audio is not accepted if the shared queue holds more packets
        private const val BITRATE_POLL_MS = 100L
        /** Second copy of MEDIA_INFO: the HU updates the cluster icon only when re-reading the media session. */
        private const val NEVER_MS = Long.MIN_VALUE

        private const val SILENCE_MS = 10_000L
        /** How long the encoder ladder may hold INIT_DONE (the HU waits for a reply). */
        private const val PAUSE_KEEPALIVE_MS = 2_000L  // Desay G6S: empty VIDEO_DATA
        private const val PAUSE_HEARTBEAT_MS = 100L    // VW 20082120: empty VIDEO_HEARTBEAT
        private const val IDLE_HEARTBEAT_MS = 1_000L   // Delphi 20082114: AA without frames for longer than a second

        /** On air every ~1 s: HUs on Wi-Fi drop the video socket sooner (plan 5.2 item 4). */
        private const val PAUSE_KEEPALIVE_AIR_MS = 900L

        private const val FEATURE_CONTENT_ENCRYPTION = "CONTENT_ENCRYPTION"

        /** moduleID of the CARLIFE_DATA_SUBSCRIBE subscription for navigation (CarlifeDataSubscribe: 0 navigation, 2 music). */
        private const val SUB_NAVI = 0

        /** moduleID of the voice assistant in MODULE_STATUS (ModuleStatusManage: 4 = VR). */
        private const val MODULE_VR = 4

        /** moduleID of the phone in MODULE_STATUS (ModuleStatusManage: 1 = PHONE; 0 idle, 1 incoming, 2 outgoing/in call). */
        private const val MODULE_PHONE = 1
        private const val VR_ECHO_MS = 1500L
        /** h1254: repeat SPS-IDR after FRAME_RATE_CHANGE on CN7; no more often than IdrThrottle (1.5 s), so as not to clog the channel. */
        private const val FRC_IDR_REPEAT_MS = 2000L

        /** moduleID of the HU microphone in MODULE_STATUS (ModuleStatusManage.setCarlifeModuleStatus(6, VOICE_MIC)). */
        private const val MODULE_MIC = 6

        /** Mobis CCNC: empty VIDEO_DATA after >= 200 ms without video (Baidu Recorder/VideoOutputThread), polled more often than the step. */
        private const val MOBIS_KEEPALIVE_MS = 200L
        private const val MOBIS_KEEPALIVE_POLL_MS = 50L

        /**
         * Video packet time in ms (developer section, off by default). Set by BridgeService on connection
         * from AaPrefs.videoTimeMs; experiment: checking whether it fixes video on problematic HUs.
         */
        @Volatile @JvmStatic var VIDEO_TIME_MS = false

        /**
         * Video packet time field. Default is unix seconds, as in the original (Recorder.sendVideoData :930-962):
         * all frames within one second share the same time. With [VIDEO_TIME_MS] - the low 32 bits of unix milliseconds,
         * like MEDIA/TTS/VR_DATA (sendAudio).
         */
        internal fun videoTime(nowMs: Long, ms: Boolean): Int =
            if (ms) (nowMs and 0xFFFFFFFFL).toInt() else (nowMs / 1000).toInt()

        private fun videoTimeMs() = videoTime(System.currentTimeMillis(), VIDEO_TIME_MS)
    }
}
