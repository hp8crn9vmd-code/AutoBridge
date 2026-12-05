package com.autobridge.app.aa

import com.autobridge.app.AnnexB
import com.autobridge.app.Hex
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** The phone's player in desktop mode (implements dex.DesktopMediaControl). */
interface DesktopMedia {
    fun isPlaying(): Boolean
    /** A media session is playing (not a general "music sounds": assistant speech via USAGE_MEDIA does not count). */
    fun sessionPlaying(): Boolean = isPlaying()
    fun pause()
    fun resume()
    /** Change the phone's media volume by steps (+ louder); return the new level for the log. */
    fun adjustVolume(steps: Int): String = "нет"
}

/** What the bridge requires from the CarLife side (implemented by CarLifeSession). */
interface CarlifeLink {
    /** One CarLife video message (0x20001, Annex-B). false = not accepted (queue full, session closed). */
    fun sendVideo(payload: ByteArray): Boolean

    /**
     * The first IDR from AA instead of the placeholder: send it and stop the placeholder frames atomically. Otherwise a placeholder P-frame
     * slipping in between sendVideo and hidePlaceholder lands on the AA IDR and the HU draws stripes until the next IDR.
     * The placeholder must still be stopped through hidePlaceholder.
     */
    fun sendVideoTakeover(payload: ByteArray): Boolean = sendVideo(payload)

    /** Link over the air (6 TCP sockets), not USB / tcp-debug. */
    val isAir: Boolean get() = false

    /** The current placeholder frame (null = none): transcoding starts its fade into the AA picture from it. */
    fun placeholderSnapshot(): android.graphics.Bitmap? = null

    /** Show a placeholder with text on the HU (encoded by VideoSource); may be called before CarLife START - it is remembered. */
    fun showPlaceholder(text: String)

    /** Stop the placeholder: from now on video comes from AA (sendVideo). */
    fun hidePlaceholder()

    /** CarLife audio message: channel 3 MEDIA / 4 TTS, type (INIT/DATA/STOP), body. false = dropped. */
    fun sendAudio(channel: Int, type: Int, payload: ByteArray): Boolean

    /** MODULE_STATUS for one CarLife module (CarlifeAudio.MODULE_NAVI / MODULE_MUSIC / ...), like Baidu ModuleStatusManage. false = not sent. */
    fun sendModuleStatus(module: Int, status: Int): Boolean

    /** Create and start the transcoder (AA H.264 -> decoder -> encoder). null = MediaCodec did not come up, run passthrough. */
    fun createTranscoder(out: TranscodeOutput): VideoTranscoder? = null

    /** Native desktop surface -> GL pacing -> the same CarLife encoder, without an input decoder. */
    fun createSurfaceEncoder(out: TranscodeOutput): VideoTranscoder? = null

    /**
     * Ask the HU to start (true) / end (false) microphone recording, like Baidu MD (VrManager): CMD
     * MIC_RECORD_RECOG_START / MIC_RECORD_END (+ MODULE_STATUS VR). The data arrives in AaBridgeCore.onCarlifeMicData.
     * false = the message was not sent (session closed).
     */
    fun requestMicRecord(start: Boolean): Boolean = false

    /** An encoder keyframe (size in bytes) went to CarLife; called only on HUs with an IDR size limit (VW ID, h196; Mobis CCNC, h242). */
    fun onEncodedKeyFrame(size: Int) {}

    /** Video queue state (drain, backlog, length) for the bridge statistics; null = no data. */
    fun videoStats(): LinkVideoStats? = null

    /** CMD MEDIA_INFO (0x10035); the implementation re-encodes the cover (PNG from AA) without holding up the caller. false = not sent. */
    fun sendMediaInfo(info: CarlifeMediaInfo): Boolean = false

    /** CMD MEDIA_PROGRESS_BAR (0x10036). */
    fun sendMediaProgress(progressBar: Int): Boolean = false

    /** CMD NAVI_NEXT_TURN_INFO (0x10030); field 6 (icon / time) per the implementation's setting. */
    fun sendNaviTurn(info: NaviTurnInfo): Boolean = false

    /** CMD GO_TO_DESKTOP (0x10021): the HU goes to its own desktop (the "Exit" tile in AA). */
    fun goToDesktop() {}

    /** Drop MEDIA_DATA not yet written from the transport queue (INIT/PAUSE/STOP, video, TTS and commands stay); returns how many were dropped. */
    fun dropQueuedMedia(): Int = 0
}

/** A link to a dead CarLife session (USB broken): drops everything. */
private object NoLink : CarlifeLink {
    override fun sendVideo(payload: ByteArray) = false
    override fun showPlaceholder(text: String) {}
    override fun hidePlaceholder() {}
    override fun sendAudio(channel: Int, type: Int, payload: ByteArray) = false
    override fun sendModuleStatus(module: Int, status: Int) = false
    override fun goToDesktop() {}
}

/** Phone call: IDLE - none, RINGING - incoming is ringing, ACTIVE - in a call (AudioManager MODE_IN_CALL). */
enum class PhoneCall { IDLE, RINGING, ACTIVE }

/**
 * AA -> CarLife bridge logic without Android and sockets: receiving video from AA as AaVideoSink, the rules of the first
 * CarLife message (SPS+PPS+IDR in one), placeholder/AA switching, touch mapping, keyframe requests.
 */
class AaBridgeCore(
    private val log: (String, Boolean) -> Unit,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val clockUs: () -> Long = { System.nanoTime() / 1_000 },
    micSchedule: ((Long, Runnable) -> MicTimerHandle)? = null,
    audioSchedule: ((Long, Runnable) -> MicTimerHandle)? = null,
    private val connectingText: String = TEXT_CONNECTING,
    private val waitingText: String = TEXT_WAIT_FRAME,
    private val disconnectedText: String = TEXT_AA_LOST,
    /** "Start the HU server" on the placeholder; in the app from resources (UI language), in tests a constant. */
    val startServerText: String = TEXT_START_SERVER,
) : AaVideoSink, AaAudioSink, AaMicSink, AaMetaSink, TranscodeOutput {
    enum class Source { PLACEHOLDER, AA }

    @Volatile var peer: AaPeer? = null
        set(v) {
            touch.reset { field = v }
            v?.sendNightMode(huTheme == THEME_DARK)
        }
    @Volatile private var link: CarlifeLink = NoLink

    /** The last CHANGE_MD_THEME from the HU (0 light, 1 dark, 2 auto); light until then. */
    @Volatile var huTheme: Int = THEME_LIGHT
        private set

    @Volatile private var carlifeStarted = false
    private var aaConfig: ByteArray? = null
    private var aaVideoSeen = false
    private var gotIdr = false
    private var active = Source.PLACEHOLDER
    private var placeholderText = connectingText
    private var waitSince = 0L
    private var lastKeyframeRequest = NEVER
    private var lastIdrSentMs = NEVER              // when the last passthrough IDR went to CarLife

    var dropped = 0L
        private set
    var sent = 0L
        private set
    var idrSent = 0L
        private set
    var keyframeRequests = 0
        private set
    private var dropLogged = 0L
    private var touchDown = false

    // --- video: transcoding (the app default) or passthrough ---
    /** Bridge video mode: true = AA -> decoder -> encoder (frames repeat on static content), false = H.264 as is. */
    @Volatile var transcodeEnabled = false

    /** Encode the final stream as limited range (16-235). Set per session from the car preset / manual choice. */
    @Volatile var videoLimitedRange = false

    /** CR-V 2026 desktop pacing: fixed 30 fps pacer, AUTO up to 30, 6 Mbit/s Wi-Fi ceiling without growth. */
    @Volatile var crvDesktopPacing = false

    /**
     * Video resolution taken once when the host is created (passthrough already accounted for): AA (SDR) is built with it,
     * and the CarLife session (INIT_DONE, encoder) and touch mapping use the same one. Prefs are not read from here.
     */
    @Volatile var videoMode: VideoGeometry = VideoMode.DEFAULT

    /** Manual AA UI DPI, taken together with videoMode (AaDensity.AUTO = the mode's density). SDR only, does not affect crop or touch. */
    @Volatile var densityOverride: Int = AaDensity.AUTO

    /** Desktop sources handle CarLife HOME themselves; AA leaves that key to the head unit. */
    @Volatile var mapHomeKey: Boolean = false

    /** Desktop input accepts explicit CANCEL and releases contacts when CarLife disconnects. */
    @Volatile var desktopInputEnabled: Boolean = false

    /** Desktop source bitrate exceeds CarLife's limit, so encoder failure must never bypass it. */
    @Volatile var desktopVideoError: String? = null
        private set

    /** Desktop: music is played by the phone's player, not AA - MUSIC=0/1 from the HU pause and resume it. */
    @Volatile var desktopMedia: DesktopMedia? = null

    @Volatile var desktopSurfaceEnabled: Boolean = false
        private set
    private var desktopSurfaceListener: DesktopSurfaceListener? = null
    private var desktopSurfaceExecutor: ExecutorService? = null
    private var desktopSurfaceSequence = 0L
    private var desktopSurfaceGeneration = 0L
    private var desktopSurfaceReady = false
    private var desktopSurfaceFirstFrame = false
    private var desktopSurfaceCsdVerified = false
    private var desktopSurfaceCreating = false
    private var desktopSurfaceStopped = false
    private var desktopSurfaceStopComplete = false
    private val desktopSurfaceStopCallbacks = ArrayList<() -> Unit>()
    private data class RetiredSurfaceEncoder(val encoder: VideoTranscoder, val listener: DesktopSurfaceListener?)
    private val retiredSurfaceEncoders = LinkedHashMap<Long, RetiredSurfaceEncoder>()
    private val closedSurfaceProducers = HashSet<Long>()

    /** Register before CarLife START. The source receives a new lease after every USB reconnect. */
    @Synchronized
    fun enableDesktopSurface(listener: DesktopSurfaceListener) {
        check(!desktopSurfaceStopped) { "Desktop surface source was already stopped" }
        check(desktopSurfaceListener == null || desktopSurfaceListener === listener) { "Desktop surface source is already registered" }
        check(transcoder == null || desktopSurfaceEnabled) { "Compressed source encoder is already active" }
        desktopSurfaceListener = listener
        desktopSurfaceEnabled = true
        desktopInputEnabled = true
        transcodeEnabled = true
        if (carlifeStarted) startTranscoder()
    }

    /** Call only after the source has created and verified its own native desktop display. */
    @Synchronized
    fun desktopSurfaceReady(generation: Long): Boolean {
        if (!desktopSurfaceEnabled || desktopSurfaceStopped || generation != desktopSurfaceGeneration ||
            generation == 0L || transcoder == null || !carlifeStarted || desktopVideoError != null) return false
        desktopSurfaceReady = true
        aaVideoSeen = true
        gotIdr = true // No compressed source IDR exists in this mode.
        outputEnabled = !carlifePaused
        outGotIdr = false
        waitSince = 0L
        transcoder?.requestSyncFrame()
        return true
    }

    @Synchronized
    fun desktopSurfaceFailed(generation: Long, message: String) {
        if (generation != 0L && generation == desktopSurfaceGeneration && !desktopSurfaceStopped) stopDesktopVideo(message)
    }

    /** Callback runs after source closure and encoder disposal, outside the bridge monitor. */
    @Synchronized
    fun stopDesktopSurface(onDone: () -> Unit) {
        if (desktopSurfaceStopComplete) {
            Thread(onDone, "dex-surface-stopped").start()
            return
        }
        desktopSurfaceStopCallbacks.add(onDone)
        if (desktopSurfaceStopped) return
        desktopSurfaceStopped = true
        stopTranscoderAsync()
        desktopSurfaceWorker().execute { finishDesktopSurfaceStop() }
    }

    /** Keep the current CarLife handshake, but never reuse a producer/encoder generation.
     * The owner may call this only after its source stop callback has completed. */
    @Synchronized
    fun rearmDesktopSurfaceAfterStop(): Boolean {
        if (!desktopSurfaceEnabled || !desktopSurfaceStopped || !desktopSurfaceStopComplete ||
            desktopSurfaceCreating || transcoder != null || desktopSurfaceGeneration != 0L ||
            retiredSurfaceEncoders.isNotEmpty() || desktopSurfaceStopCallbacks.isNotEmpty() || link === NoLink) return false
        desktopSurfaceEnabled = false
        desktopSurfaceStopped = false
        desktopSurfaceStopComplete = false
        desktopSurfaceListener = null
        desktopSurfaceExecutor = null
        desktopVideoError = null
        closedSurfaceProducers.clear()
        // desktopSurfaceSequence deliberately survives: old codec/death callbacks stay stale.
        return true
    }

    /** Proof from the producer's Binder death recipient. Safe before, during, or after a failed close. */
    @Synchronized
    fun desktopSurfaceProducerClosed(generation: Long) {
        if (generation <= 0L || generation > desktopSurfaceSequence || desktopSurfaceStopComplete) return
        closedSurfaceProducers.add(generation)
        if (generation in retiredSurfaceEncoders) {
            desktopSurfaceWorker().execute { disposeRetiredSurfaceEncoder(generation) }
        }
    }

    /** Lifecycle-worker only. A failed source close never authorizes releasing its consumer surface. */
    private fun disposeRetiredSurfaceEncoder(generation: Long) {
        val retired = synchronized(this) {
            if (generation in closedSurfaceProducers) retiredSurfaceEncoders[generation] else null
        } ?: return
        try { retired.encoder.stop() } finally {
            synchronized(this) { retiredSurfaceEncoders.remove(generation); closedSurfaceProducers.remove(generation) }
            finishDesktopSurfaceStop()
        }
    }

    private fun finishDesktopSurfaceStop() {
        val (callbacks, worker) = synchronized(this) {
            if (!desktopSurfaceStopped || desktopSurfaceStopComplete || retiredSurfaceEncoders.isNotEmpty() || desktopSurfaceCreating) return
            desktopSurfaceStopComplete = true
            desktopSurfaceStopCallbacks.toList().also { desktopSurfaceStopCallbacks.clear() } to desktopSurfaceExecutor
        }
        // Capture/retire the old worker before callbacks can rearm the same live CarLife link.
        worker?.shutdown()
        callbacks.forEach { runCatching { it() } }
    }

    private fun desktopSurfaceWorker(): ExecutorService {
        return desktopSurfaceExecutor ?: Executors.newSingleThreadExecutor { task ->
            Thread(task, "dex-surface-lifecycle").also { it.isDaemon = true }
        }.also { desktopSurfaceExecutor = it }
    }

    /** SDR went out with all margins on the right and bottom (h529, ui_config): the SPS crop cuts only right and bottom. Taken together with videoMode. */
    @Volatile var marginsAtBottom = false

    private var transcoder: VideoTranscoder? = null
    private var encCsd: ByteArray? = null
    private var outGotIdr = false
    private val idrThrottle = IdrThrottle()            // IDR requests when the CarLife queue overflows
    private val hondaIdrGuard = IdrSizeGuard(HONDA_20772122_IDR_HARD_LIMIT)   // Honda 20772122: do not send an IDR that is too large to the HU
    private var overflowIdrRequests = 0L
    private var lastStatsIdrRequests = 0L
    private var outputEnabled = false
    private var lastAaFrameAt = 0L
    private var lastStatsAt = 0L
    private var lastStatsSent = 0L
    private var lastStatsAaFrames = 0L
    private var aaFrames = 0L
    private var encDropped = 0L
    val isTranscoding: Boolean @Synchronized get() = transcoder != null

    // --- AA audio -> CarLife ---
    /** The "Audio over USB" UI switch. */
    @Volatile var usbAudioEnabled = true

    /** Whether to wait for the HU's FEATURE_CONFIG before connecting to AA (to decide whether to announce audio sinks). */
    @Volatile var expectFeatureConfig = false
    @Volatile var featureConfigSeen = false
    @Volatile private var btAudio = false
    /** This session's HU flags (ADR 0122, step 1): one place, one [HuQuirks.reset] in [attach]. */
    internal val quirks = HuQuirks()
    var huDesayG6S: Boolean by quirks::huDesayG6S
        private set
    var huHondaVezel: Boolean by quirks::huHondaVezel
        private set
    var huToyotaDesay: Boolean by quirks::huToyotaDesay
        private set
    var huHonda20772104: Boolean by quirks::huHonda20772104
        private set
    var huHonda: Boolean by quirks::huHonda
        private set
    private var naviRaisedAt = NEVER          // Honda: when MODULE_STATUS NAVI=1 last went out
    private var naviShownSinceRaise = false   // Honda: a SHOW already happened after the last NAVI=1 (the 0->1 transition was "used up" by the cluster)
    var huVwBt1420: Boolean by quirks::huVwBt1420
    var huVwCns2Delphi: Boolean by quirks::huVwCns2Delphi
    var huVwCns3_20082122: Boolean by quirks::huVwCns3_20082122
    /** Calls (the "Tell the HU about calls" checkbox) are reported to the HU and MEDIA is muted: VW CNS2 Delphi (h425), VW CNS3 20082122 (h1239). */
    val huReportsCalls: Boolean get() = huVwCns2Delphi || huVwCns3_20082122
    var huIdleVideoHeartbeat: Boolean by quirks::huIdleVideoHeartbeat
    private var vrReply = false                // the assistant reply stream is open on the VR channel (VR_INIT sent)
    private var navVr = false                  // h1318: the navigation prompt stream is open on the VR channel (VR_INIT sent), without NAVI=1
    private var navVrPackets = 0
    private var desktopVoiceOn = false             // h1318: the launcher's Alice panel is open (MODULE_STATUS VR=1): a prompt does not clear VR=0
    var huVw20082120: Boolean by quirks::huVw20082120
        private set
    var huVw20082138: Boolean by quirks::huVw20082138
        private set
    var huKia20032131: Boolean by quirks::huKia20032131
        private set
    private var lastLaunchPhoneMs = NEVER       // h672: the HU sends LAUNCH_MODE_PHONE as a pair ~200 ms apart for one press
    private var huGear = -1                     // h672: the last gear from HU_GEAR_INFO, -1 = none received
    var huHyundaiCn7: Boolean by quirks::huHyundaiCn7
        private set
    var huPioneerRm56: Boolean by quirks::huPioneerRm56
        private set
    var huMazda20622111: Boolean by quirks::huMazda20622111
        private set
    var huSemidriveX9: Boolean by quirks::huSemidriveX9
        private set
    var huHonda20772122: Boolean by quirks::huHonda20772122
    var huBonAuto20362105: Boolean by quirks::huBonAuto20362105
        private set
    var huMobisNx4c: Boolean by quirks::huMobisNx4c
        private set
    @Volatile var musicRateProvider: () -> MusicRate = { MusicRate.DEFAULT }
    @Volatile var mediaChunkProvider: () -> MediaChunk = { MediaChunk.DEFAULT }
    @Volatile var voiceChunkProvider: () -> VoiceChunk = { VoiceChunk.DEFAULT }
    private var voiceChunkLogged = CarlifeAudio.MAX_CHUNK
    @Volatile var ttsPrerollProvider: () -> TtsPreroll = { TtsPreroll.DEFAULT }
    /** h1318: navigation prompt channel. Without a provider (tests, no settings yet) - the old TTS; in the app BridgeService sets it. */
    @Volatile var navChannelProvider: () -> NavChannel = { NavChannel.TTS }
    private val audioInited = HashMap<Int, Boolean>()
    private val audioLogged = HashMap<Int, Long>()

    /** Music equalizer settings (CarLife MEDIA only): read on every buffer, changed from the UI on the fly. */
    var eqProvider: () -> EqSettings = { EqLive.settings }
    /** Equalizer, resampling and music settings log ([MediaPcmChain]). */
    private val mediaPcm = MediaPcmChain(log) { eqProvider() }
    var audioBytes = 0L
        private set
    var audioDropped = 0L
        private set

    // Audio sequencing, after Baidu MD: NAVI before TTS, MEDIA released by PAUSE, TTS_STOP delayed.
    private val audioTimerLazy = lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "aa-audio-timer").also { it.isDaemon = true } }
    }
    private val audioTimer: ScheduledExecutorService by audioTimerLazy
    private val audioSched: (Long, Runnable) -> MicTimerHandle = audioSchedule ?: { delayMs, task ->
        try {
            val f = audioTimer.schedule(task, delayMs, TimeUnit.MILLISECONDS)
            MicTimerHandle { f.cancel(false) }
        } catch (_: RejectedExecutionException) {      // the core is already dispose()d
            MicTimerHandle { }
        }
    }

    /** One-shot cancellable timer; the task runs under the core lock, a cancelled one (even if already queued) does not run. */
    private inner class AudioTimer {
        private var gen = 0
        private var handle: MicTimerHandle? = null
        val pending: Boolean get() = handle != null

        fun start(delayMs: Long, task: () -> Unit) {
            cancel()
            val g = gen
            handle = audioSched(delayMs, Runnable {
                synchronized(this@AaBridgeCore) {
                    if (g == gen && handle != null) {
                        handle = null
                        task()
                    }
                }
            })
        }

        fun cancel(): Boolean {
            val h = handle ?: return false
            handle = null
            gen++
            h.cancel()
            return true
        }
    }

    private val ttsStopTimer = AudioTimer()

    /** h1318: delayed VR_STOP of navigation prompts (same debounce as TTS: AA toggles START/STOP between phrase pieces). */
    private val navStopTimer = AudioTimer()

    /** h425: Delphi swallows a TTS_INIT in the same millisecond as NAVI=1; speech is buffered, INIT goes out after [TTS_INIT_AFTER_NAVI_MS]. */
    private val ttsInitTimer = AudioTimer()
    private val ttsPending = ArrayList<ByteArray>()
    private var ttsPendingChan = 0
    private var ttsPendingStop = false          // AA STOP arrived while speech was waiting for INIT: repeat it after the flush

    /** h425: VW CNS2 Delphi buffers MOVE for ~190 ms and sends them in a burst; spread the burst evenly. Only with [huVwCns2Delphi]. */
    private val touchPacer = TouchBurstPacer(clockMs, audioSched) { a, x, y, px, py -> touch.dispatch(a, x, y, px, py) }
    @Volatile private var touchPacerLogged = false

    /** MOVE decimation ([TouchDecimation]) sits before the pacer and the direct send. */
    @Volatile var touchDecimationProvider: () -> TouchDecimation = { TouchDecimation.DEFAULT }
    private val touchDecimator = TouchDecimator { a, x, y, px, py -> routeTouch(a, x, y, px, py) }

    /** Desktop: two-finger volume at the right edge (a setting; always on Vezel). */
    @Volatile var volumeSwipeProvider: () -> Boolean = { false }
    /** Volume gesture enabled: always on Vezel, otherwise per setting. Audio over USB then follows STREAM_MUSIC. */
    val volumeSwipeEnabled: Boolean get() = huHondaVezel || volumeSwipeProvider()
    /** Software volume of audio over USB: with the gesture, and in portrait desktop (h921) also with the "−"/"+" buttons of the bottom rail. */
    val volumeGainEnabled: Boolean get() = volumeSwipeEnabled || videoMode.outH > videoMode.outW
    private val volumeSwipe = VolumeSwipe(
        onCancel = {
            log("BRIDGE тач: два пальца у правого края - жест громкости, касание отменяю", true)
            touchDecimator.reset()
            touchPacer.reset()
            touch.dispatch(3, 0, 0, 0, 0)
        },
        onStep = { steps ->
            val media = desktopMedia
            if (media == null) log("BRIDGE громкость ${if (steps > 0) "+" else ""}$steps: плеера рабочего стола нет", true)
            else log("BRIDGE громкость ${if (steps > 0) "+" else ""}$steps -> ${media.adjustVolume(steps)}", true)
        },
    )

    /** Desktop: launcher rail hidden (true) / visible (false); null - nothing to hide (another launcher, no activity, portrait). */
    @Volatile var railHiddenProvider: () -> Boolean? = { null }
    /** A swipe hid (hide = true) or restored the launcher rail. Called from the touch thread. */
    @Volatile var railToggle: (hide: Boolean) -> Unit = {}
    private val railSwipe = RailSwipe(
        onCancel = {
            log("BRIDGE тач: свайп рейки, касание отменяю", true)
            touchDecimator.reset()
            touchPacer.reset()
            touch.dispatch(3, 0, 0, 0, 0)
        },
        onToggle = { hide ->
            log("BRIDGE рейка лаунчера: ${if (hide) "скрываю" else "показываю"}", true)
            railToggle(hide)
        },
    )
    @Volatile private var touchDecimationLogged = 1

    /** Mode of the repeated-DOWN-without-UP filter ([DupDownFilter]), read on every touch. */
    @Volatile var dupDownFilterProvider: () -> DupDownFilter = { DupDownFilter.DEFAULT }
    fun dupDownFilter() = dupDownFilterProvider()
    private val mediaReleaseTimer = AudioTimer()
    private val voiceExitTimer = AudioTimer()
    private var carlifePaused = false          // VIDEO_ENCODER_PAUSE after the last START
    private var exitPending = false            // "Exit" in AA: GO_TO_DESKTOP went out, waiting for PAUSE from the HU to give AA NATIVE
    private var huPausedAa = false             // the AA player was paused when the HU switched to its own source; MEDIA is not forwarded until play
    private var callPausedAa = false           // huPausedAa was set by a call (muteMediaOnCall), not by the HU going to the radio: clear it ourselves when the call ends
    private var resumeOnHuMusic = false        // we set the pause (127 while AA was playing): on MUSIC=1 from the HU we may resume play
    private var lastHuResumeMs = NEVER         // when KEYCODE 126 was sent to AA on MUSIC=1 from the HU
    @Volatile private var lastUserInputMs = NEVER   // the last touch DOWN / key / knob / voice from the HU
    @Volatile private var lastVoiceKeyMs = NEVER    // the last KEYCODE_SEARCH to AA (debounce, h425)
    private var cn7CallActive = false          // CN7 (h1049): the HU sent BT_HFP_INDICATION 1..3, no end (4) yet
    private var cn7CallEndMs = NEVER           // CN7: when BT_HFP_INDICATION 4 arrived; NEVER - not waiting for MUSIC=1
    private var cn7HoldLogged = false
    private var lastHfpConnectMs = NEVER      // the HU sent BT_HFP_CONNECTION=connected (AA then starts autoplay over BT by itself)
    private var lastPauseKeyMs = NEVER         // when KEYCODE 127 was last sent to AA (desktop: pause for the phone's player)
    private var lastDesktopPlayCheckMs = NEVER // desktop: when we last asked "is the player playing" with MEDIA closed
    private var lastExternalStopMs = NEVER     // the AA player stopped not because of our 127 and not because of user input (Honda 20772104)
    private var naviSent = false               // MODULE_STATUS NAVI=1 went out (held by TTS and/or the route)
    private var naviEndPending = false           // the route ended while TTS held NAVI=1: NAVI=0 goes out after TTS STOP
    private var ttsNaviHeld = false            // NAVI=1 is needed for TTS (until stopAllAudio)
    private var routeNaviHeld = false          // NAVI=1 is needed for the route (MetaRelay)
    private var mediaPaused = false            // MEDIA on the HU is on PAUSE (STOP not sent yet)
    private var mediaGuard = false             // TTS_STOP already went out, waiting +300 ms before MEDIA control packets
    private var pendingMediaPause = false      // desired MEDIA state = paused, applied after TTS
    private var voice = false
    private var mediaGateDrops = 0L
    private var ttsPackets = 0

    /** MEDIA is initialized on the HU and playing (for the MODULE_CONTROL MUSIC reply). */
    val isMediaInited: Boolean @Synchronized get() = audioInited[CarlifeAudio.CH_MEDIA] == true

    /** Reply to MODULE_CONTROL MUSIC: with audio over USB - by MEDIA INIT, otherwise by the AA player state (ch9). */
    val musicActive: Boolean @Synchronized get() = isMediaInited || (!audioViaUsb && meta.playing)

    // --- AA metadata (ch9/ch10) -> CarLife MEDIA_INFO / PROGRESS / NAVI_NEXT_TURN_INFO ---
    private val meta = MetaRelay(
        log = log,
        clockMs = clockMs,
        link = { link },
        ready = { carlifeStarted && link !== NoLink },
        navHold = { on -> routeNavi(on) },
        musicState = { on -> musicByState(on) },
        navRearm = { rearmNavi() },
        emptyRoadText = { huHonda },
    )

    val metaRelay: MetaRelay get() = meta

    /** Audio goes over USB: enabled in the UI and the HU does not ask for Bluetooth. Read by AapOptions.sdProvider (which sinks to announce). */
    val audioViaUsb: Boolean get() = usbAudioEnabled && !btAudio

    val activeSource: Source @Synchronized get() = active
    val currentPlaceholderText: String @Synchronized get() = placeholderText
    val isCarlifeStarted: Boolean @Synchronized get() = carlifeStarted

    /** There is a live (not closed) CarLife session: USB connected. Read without locking. */
    val hasCarlifeLink: Boolean get() = link !== NoLink

    /**
     * Change the placeholder text on the HU ("Starting server...", "Unlock the phone"); left alone once AA video is running.
     * Also remembered for a future CarLife session.
     */
    @Synchronized
    fun showStatus(text: String) {
        if (active == Source.AA || text == placeholderText) return
        placeholderText = text
        link.showPlaceholder(text)
        log("BRIDGE заглушка: '$text'", true)
    }

    // --- AA microphone: the phone opened the request, audio is taken from the HU (CarLife VR) or the phone's microphone ---
    /** The microphone mode is read on every open: the UI switch takes effect immediately. */
    @Volatile var micModeProvider: () -> MicMode = { MicMode.AUTO }
    /** Call state on the phone (AudioManager.mode): on [huVwCns2Delphi] the wheel seek buttons answer/hang up during a call. */
    @Volatile var phoneCallProvider: () -> PhoneCall = { PhoneCall.IDLE }

    /** Call state from TelephonyManager (CarLifeSession.onCallState); null = telephony has not reported (no READ_PHONE_STATE) - then [phoneCallProvider]. */
    @Volatile private var telephonyCall: PhoneCall? = null

    /** Call: telephony takes precedence over AudioManager.mode (RINGING arrives before mode becomes RINGTONE). */
    private fun currentCall(): PhoneCall = telephonyCall ?: phoneCallProvider()

    /** Phone microphone (AudioRecord); null = none. One instance for the whole time: the router calls start/stop in turn. */
    @Volatile var phoneMic: PhoneMic? = null

    private val micTimerLazy = lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "aa-mic-timer").also { it.isDaemon = true } }
    }
    private val micTimer: ScheduledExecutorService by micTimerLazy

    private val mic = AaMicRouter(
        log = log,
        mode = { micModeProvider() },
        huLinkUp = { carlifeStarted && link !== NoLink },
        huRecord = { start -> link.requestMicRecord(start) },
        phone = { phoneMic },
        toAa = { pcm, ts -> peer?.sendMicPcm(pcm, ts) },
        schedule = micSchedule ?: { delayMs, task ->
            try {
                val f = micTimer.schedule(task, delayMs, TimeUnit.MILLISECONDS)
                MicTimerHandle { f.cancel(false) }
            } catch (_: RejectedExecutionException) {      // the core is already dispose()d
                MicTimerHandle { }
            }
        },
        nowMs = clockMs,
        nowUs = clockUs,
    )

    override fun onMicOpen(): Boolean {
        assistantActive(true, "микрофон AA")
        return mic.open()
    }

    override fun onMicClose(why: String) {
        mic.close(why)
        assistantActive(false, "микрофон AA")
    }

    // --- audio not through AutoBridge: the phone's player is paused while the assistant / navigator speaks in VR mode (ADR 0077) ---
    private val assistantHold = AssistantMusicHold()
    private val assistantHoldTimer = AudioTimer()

    /** Audio goes to the HU through AutoBridge (CarLife): the HU itself pauses for voice. Desktop: audio capture is running. */
    @Volatile var audioViaHuProvider: () -> Boolean = { audioViaUsb }

    /** The phone's player: on the desktop - media sessions, in AA - the AA player (keys via AA). */
    private fun playerControllable() = desktopMedia != null || peer != null
    private fun playerPlaying() = desktopMedia?.sessionPlaying() ?: meta.playing
    private fun pausePlayer() {
        val d = desktopMedia
        if (d != null) { lastPauseKeyMs = clockMs(); d.pause() } else peer?.let { sendPauseKey(it) }
    }

    /** The assistant is listening (true) / stopped listening. AA: the AA microphone; desktop: the Alice/Gemini panel (AliceVoice). */
    @Synchronized
    fun assistantActive(active: Boolean, what: String) {
        val now = clockMs()
        if (!active) {
            assistantHold.micClosed(now)
            assistantHoldCheck()
            return
        }
        assistantHoldTimer.cancel()
        if (assistantHold.micOpened(btAudio = !audioViaHuProvider() && playerControllable(), playing = playerPlaying(), now = now)) {
            log("BRIDGE $what, звук не через AutoBridge: музыка играла - пауза плеера, верну после ответа", true)
            pausePlayer()
        }
    }

    /** The phone plays speech (CONTENT_TYPE_SPEECH); [nav] - a navigator prompt among it. From the service's AudioPlaybackCallback. */
    @Synchronized
    fun onPhoneSpeech(active: Boolean, nav: Boolean) {
        val now = clockMs()
        if (active && nav && navChannelProvider() == NavChannel.VR &&
            assistantHold.navStarted(btAudio = !audioViaHuProvider() && playerControllable(), playing = playerPlaying(), now = now)) {
            log("BRIDGE подсказка навигатора (режим VR), звук не через AutoBridge: пауза плеера на время фразы", true)
            pausePlayer()
        }
        if (!assistantHold.held) return
        assistantHold.speech(active, now)
        if (active) assistantHoldTimer.cancel() else assistantHoldCheck()
    }

    private fun assistantHoldCheck() {
        when (val wait = assistantHold.resumeInMs(clockMs())) {
            null -> assistantHoldTimer.cancel()
            0L -> {
                assistantHoldTimer.cancel()
                val d = desktopMedia
                val p = peer
                when {
                    !playerControllable() -> log("BRIDGE голос договорил, но плеера уже нет: музыку не возвращаю", true)
                    huPausedAa -> log("BRIDGE голос договорил, ГУ на своём источнике: музыку не возвращаю", true)
                    playerPlaying() -> log("BRIDGE голос договорил, музыка уже играет", true)
                    d != null -> { log("BRIDGE голос договорил: play плееру телефона", true); d.resume() }
                    p != null -> { log("BRIDGE голос договорил: AA KEYCODE $KEYCODE_MEDIA_PLAY", true); p.sendKey(KEYCODE_MEDIA_PLAY) }
                }
            }
            else -> assistantHoldTimer.start(wait) { assistantHoldCheck() }
        }
    }

    /** HU microphone PCM (VR 0x00058001, message body) -> AA. */
    fun onCarlifeMicData(pcm: ByteArray) = mic.onHuData(pcm)

    /**
     * Call when a CarLife session starts: placeholder. If AA is already alive and playing (USB came back within the grace window),
     * the text is "waiting for a frame" instead of "start the server", and the keyframe goes out on CarLife START.
     */
    @Synchronized
    fun attach(link: CarlifeLink) {
        if (desktopSurfaceEnabled && this.link !== link) stopTranscoderAsync()
        this.link = link
        active = Source.PLACEHOLDER
        carlifeStarted = false
        carlifePaused = false
        exitPending = false
        huPausedAa = false
        callPausedAa = false
        cn7CallActive = false
        cn7CallEndMs = NEVER
        cn7HoldLogged = false
        telephonyCall = null                  // CarLifeSession.calls will send the current state again
        resumeOnHuMusic = false
        lastHuResumeMs = NEVER
        lastExternalStopMs = NEVER
        gotIdr = false
        quirks.reset()                         // HU_INFO / STATISTIC_INFO will arrive again in this session
        lastLaunchPhoneMs = NEVER
        huGear = -1
        vwIdName = null
        vwIdChannel = null
        hondaIdrGuard.reset()
        vrReply = false
        navVr = false
        navStopTimer.cancel()
        desktopVoiceOn = false                 // new CarLife session: the launcher panel is closed
        touchDecimator.reset()
        touchDecimationLogged = 1
        touchPacer.reset()
        touchPacerLogged = false
        sessionKickDone = false
        latStats.resetSession()
        mediaPcm.newSession()
        voiceChunkLogged = CarlifeAudio.MAX_CHUNK
        if (aaVideoSeen) placeholderText = waitingText
        meta.onAttach()
        link.showPlaceholder(placeholderText)
        log("BRIDGE CarLife-сессия подключена: источник = заглушка '$placeholderText' (AA ${if (aaVideoSeen) "жива" else "нет видео"})", true)
    }

    // --- CarLife events ---
    @Synchronized
    fun onCarlifeStart() {
        // Desay G6S (Mazda) sends START without PAUSE on every NAVI/MEDIA press: audio is already running, and a repeated INIT
        // mid-track breaks it on the HU (log 2026-10-11). Audio is reset only on the first START and after PAUSE.
        val warm = carlifeStarted && !carlifePaused
        // Wireless, resuming after PAUSE: the decoder ate AA frames during the whole pause (the gate dropped only encoder output), its
        // state is alive. Do not wait for an IDR from AA (the VideoFocus cycle, 0.2-2 s of silence), take an IDR from the encoder right away.
        // VW BT 1420 (a tester's log 2026-10-16) closed the socket 0.16-0.42 s after such a START. Only for it:
        // other HUs (Mazda G6S wireless, reverse gear) - as before, via an IDR from AA.
        val resume = huVwBt1420 && link.isAir && carlifeStarted && carlifePaused &&
            transcodeEnabled && transcoder != null && gotIdr && active == Source.AA
        // START after PAUSE is the same live session: a delayed TTS STOP is sent right away, otherwise resetAudio eats it,
        // the HU keeps the prompt channel open and mutes music until the next prompt (h482, ix35 HSAE).
        if (carlifeStarted && carlifePaused && ttsStopTimer.pending) {
            log("BRIDGE CarLife START после PAUSE: отложенный TTS STOP шлю сразу", true)
            stopAudio(CarlifeAudio.CH_TTS)
        }
        if (carlifeStarted && carlifePaused && navStopTimer.pending) {
            log("BRIDGE CarLife START после PAUSE: отложенный VR STOP подсказки шлю сразу", true)
            navStopNow()
        }
        carlifeStarted = true
        carlifePaused = false
        if (warm) log("BRIDGE CarLife START без PAUSE: звук не трогаю, INIT не повторяю", true)
        else resetAudio()                      // new START: MEDIA/TTS init again on the first packet
        if (desktopSurfaceEnabled) {
            startTranscoder()
            if (!warm) meta.onCarlifeStart()
            return
        }
        if (resume) {
            lastKeyframeRequest = NEVER
            log("BRIDGE CarLife START после PAUSE (воздух): декодер жив, сразу IDR энкодера, AA не жду", true)
            startTranscoder()
            outputEnabled = true
            if (!warm) meta.onCarlifeStart()
            if (huPausedAa) log("BRIDGE CarLife START: AA на паузе после ухода ГУ на свой источник, музыку не запускаю", true)
            return
        }
        gotIdr = false
        spsCropKickAt = NEVER
        waitSince = if (aaVideoSeen) clockMs() - KEYFRAME_WAIT_MS else 0L
        lastKeyframeRequest = NEVER
        log("BRIDGE CarLife START: источник=$active, AA видео ${if (aaVideoSeen) "идёт, запрашиваю ключевой кадр" else "ещё нет"}", true)
        if (transcodeEnabled) startTranscoder()
        else log("BRIDGE видео: режим passthrough (H.264 AA как есть)", true)
        if (aaVideoSeen) {
            // AA is already playing (warm session): do not wait for the tick, run the NATIVE -> PROJECTED cycle right away (the decoder needs an IDR from AA)
            lastKeyframeRequest = clockMs()
            keyframeRequests++
            peer?.requestKeyFrame()
        }
        if (!warm) meta.onCarlifeStart()
        // no play on START: CarLife audio immediately takes the radio away from the HU, and listening to the radio during navigation is a real scenario (h33).
        // Music comes back only on an explicit MUSIC=1 from the HU (onCarlifeMusicControl).
        if (huPausedAa) log("BRIDGE CarLife START: AA на паузе после ухода ГУ на свой источник, музыку не запускаю", true)
    }

    /**
     * MODULE_CONTROL MUSIC from the HU; the reply is MODULE_STATUS MUSIC. status=0 - the HU switched to its own source (radio): Desay G6S
     * (Mazda) sends it after PAUSE, other HUs without PAUSE. Pause the AA player, do not forward its buffer tail until
     * the next play, reply MUSIC=0 - otherwise the HU sees CarLife music as active and fights with the radio.
     * The tail is held even when AA is already paused (Honda: MUSIC=0 after a pause by the assistant, the buffer tail produced MEDIA INIT
     * 40 ms later), and MUSIC=0 is replied even if MEDIA PAUSE is deferred until the end of TTS (the owner's log 2026-10-13).
     *
     * status=1 - Desay G6S went back to CarLife music (a burst of 10-20 MUSIC=1 around START). After our pause this is the user's
     * choice on the HU: AA KEYCODE 126 and MUSIC=1 for the whole burst (log h214 2026-10-17). A plain return to the map
     * (NAVI) comes without MUSIC=1 - the radio is left alone there. A fresh session also sends MUSIC=1, but there is no pause of ours there.
     */
    @Synchronized
    fun onCarlifeMusicControl(status: Int?): Boolean {
        if (hondaBtMusic) {
            // Civic 2021 (h629): audio over BT, the HU's "own source" is BT audio from this same phone. Pausing AA would mute it,
            // and MUSIC=1 in reply moves the HU to the CarLife source: it pauses BT (log 2026-10-31 20:58-21:07).
            log("BRIDGE Honda 20772104: MODULE_CONTROL MUSIC=$status, звук по BT - AA не трогаю, CarLife-музыки нет", true)
            return false
        }
        desktopMedia?.let { return onDesktopMusicControl(it, status) }
        if (status == 0 && carlifeStarted) {
            val p = peer
            if (meta.playing && !huPausedAa && p != null) {
                log("BRIDGE ГУ ушло на свой источник (MUSIC=0${if (carlifePaused) " после PAUSE" else ""}): AA KEYCODE $KEYCODE_MEDIA_PAUSE, MEDIA на паузу", true)
                sendPauseKey(p)
                resumeOnHuMusic = true
            } else if (!huPausedAa) {
                log("BRIDGE ГУ ушло на свой источник (MUSIC=0), AA не играет: хвост MEDIA не пересылаю до play", true)
                resumeOnHuMusic = false
            }
            huPausedAa = true
            requestMediaPause("ГУ MODULE_CONTROL MUSIC=0")
            return false
        }
        // Toyota Desay G6SA (h1334, bZ4X 21050016): MUSIC=0 on a call, after the call MUSIC=0 once more in reply to our MUSIC=1
        // (the HU has not left the call), MUSIC=1 ~1.4 s later - that is when play is resumed (log 2026-11-21, three calls).
        if (status == 1 && (huDesayG6S || huHondaVezel || huToyotaDesay)) {
            val now = clockMs()
            val p = peer
            if (huPausedAa && resumeOnHuMusic && p != null) {
                huPausedAa = false
                callPausedAa = false
                resumeOnHuMusic = false
                lastHuResumeMs = now
                lastUserInputMs = now              // choosing the source on the HU is user input, the BT guard does not override it
                log("BRIDGE ГУ вернулось на CarLife-музыку (MUSIC=1) после нашей паузы: AA KEYCODE $KEYCODE_MEDIA_PLAY", true)
                p.sendKey(KEYCODE_MEDIA_PLAY)
                return true
            }
            if (now - lastHuResumeMs < HU_RESUME_ANSWER_MS) return true   // a burst of MUSIC=1 while AA spins up
        }
        // Honda Civic 2021 (h629, audio over BT): after reverse the AA player is paused externally, 50-100 ms later the HU sends MUSIC=1.
        // The HU repeats a MUSIC=0 reply once, then switches to its own source and never comes back (log 2026-10-31).
        if (status == 1 && huHonda20772104) {
            val now = clockMs()
            val p = peer
            if (!meta.playing && p != null && now - lastExternalStopMs < HONDA_RESUME_AFTER_STOP_MS &&
                now - lastHuResumeMs >= HONDA_RESUME_MIN_INTERVAL_MS) {
                log("BRIDGE Honda 20772104: ГУ просит музыку (MUSIC=1) через ${now - lastExternalStopMs} мс после паузы AA извне: AA KEYCODE $KEYCODE_MEDIA_PLAY", true)
                lastExternalStopMs = NEVER
                huPausedAa = false
                callPausedAa = false
                resumeOnHuMusic = false
                lastHuResumeMs = now
                p.sendKey(KEYCODE_MEDIA_PLAY)
                return true
            }
            if (now - lastHuResumeMs < HU_RESUME_ANSWER_MS) return true   // a repeated MUSIC=1 while AA spins up
        }
        return musicActive
    }

    /**
     * MODULE_CONTROL MUSIC in desktop mode: no AA, music is played by the phone's player. MUSIC=0 - the HU switched to its own
     * source or is shutting down (Vezel sends it ~1 s before USB drops when the car is turned off, log 2026-11-03): pause the player.
     * MUSIC=1 - the HU went back to CarLife music: MEDIA is forwarded again, and for Desay G6S/Vezel after our pause - play.
     */
    private fun onDesktopMusicControl(media: DesktopMedia, status: Int?): Boolean {
        val now = clockMs()
        if (status == 0 && carlifeStarted) {
            if (!huPausedAa) {
                if (media.isPlaying()) {
                    log("BRIDGE ГУ ушло на свой источник (MUSIC=0): плеер телефона на паузу", true)
                    lastPauseKeyMs = now
                    media.pause()
                    resumeOnHuMusic = true
                } else {
                    log("BRIDGE ГУ ушло на свой источник (MUSIC=0), плеер телефона не играет: хвост MEDIA не пересылаю до play", true)
                    resumeOnHuMusic = false
                }
            }
            huPausedAa = true
            requestMediaPause("ГУ MODULE_CONTROL MUSIC=0")
            return false
        }
        if (status == 1 && huPausedAa) {
            huPausedAa = false
            callPausedAa = false
            if (cn7CallEndMs != NEVER) log("BRIDGE CN7: ГУ вернула MUSIC=1 через ${clockMs() - cn7CallEndMs} мс после звонка", true)
            cn7CallActive = false
            cn7CallEndMs = NEVER
            if (resumeOnHuMusic && (huDesayG6S || huHondaVezel || huToyotaDesay)) {
                resumeOnHuMusic = false
                lastHuResumeMs = now
                lastUserInputMs = now
                log("BRIDGE ГУ вернулось на CarLife-музыку (MUSIC=1) после нашей паузы: play плееру телефона", true)
                media.resume()
                return true
            }
            resumeOnHuMusic = false
            log("BRIDGE ГУ вернулось на CarLife-музыку (MUSIC=1): MEDIA снова пересылаю", true)
            return musicActive
        }
        if (status == 1 && now - lastHuResumeMs < HU_RESUME_ANSWER_MS) return true   // a burst of MUSIC=1 while the player spins up
        return musicActive
    }

    /** Desktop: the phone's player plays again after MUSIC=0 (play on the phone or on the desktop) - audio is forwarded again. */
    private fun releaseDesktopPauseIfPlaying() {
        val media = desktopMedia ?: return
        val now = clockMs()
        if (now - lastPauseKeyMs < DESKTOP_RESUME_GUARD_MS || now - lastDesktopPlayCheckMs < DESKTOP_PLAY_CHECK_MS) return
        lastDesktopPlayCheckMs = now
        if (!media.isPlaying()) return
        if (cn7CallHold(now)) return
        huPausedAa = false
        callPausedAa = false
        resumeOnHuMusic = false
        log("BRIDGE плеер телефона снова играет после MUSIC=0: MEDIA снова пересылаю", true)
    }

    /**
     * h1049, Hyundai CN7 (Desktop): on a call the HU sends MUSIC=0 and switches to HFP. If the phone's player started playing before
     * the HU closed the call, and we ourselves sent MEDIA INIT + MUSIC=1 (0.1 s after HFP f1=4), the HU stays on BT Audio
     * forever (log 17.11 14:28, 14:35). When the bridge kept quiet, the HU itself sent MUSIC=1 back after 0.8 s (log 17.11 09:54).
     * So on CN7 during a call and for CN7_CALL_HOLD_MS after it we wait for MUSIC=1 from the HU, then as before.
     */
    private fun cn7CallHold(now: Long): Boolean {
        if (!huHyundaiCn7) return false
        val hold = cn7CallActive || (cn7CallEndMs != NEVER && now - cn7CallEndMs < CN7_CALL_HOLD_MS)
        if (hold && !cn7HoldLogged) {
            cn7HoldLogged = true
            log("BRIDGE CN7: плеер играет, но звонок ${if (cn7CallActive) "идёт" else "закончен ${ago(cn7CallEndMs)}"}: жду MUSIC=1 от ГУ, MEDIA INIT не шлю", true)
        }
        if (!hold && cn7CallEndMs != NEVER) {
            log("BRIDGE CN7: MUSIC=1 от ГУ за $CN7_CALL_HOLD_MS мс после звонка не пришёл, MEDIA пересылаю сам", true)
            cn7CallEndMs = NEVER
        }
        return hold
    }

    /** BT_HFP_INDICATION from the HU (no schema): f1 1 incoming, 2 outgoing, 3 in call, 4 call ended (logs h1049). */
    @Synchronized
    fun onHuBtHfpIndication(state: Int?) {
        if (!huHyundaiCn7) return
        if (state == 4) {
            if (cn7CallActive) {
                cn7CallActive = false
                cn7CallEndMs = clockMs()
                cn7HoldLogged = false
                log("BRIDGE CN7: HFP звонок закончен, $CN7_CALL_HOLD_MS мс жду MUSIC=1 от ГУ", true)
            }
        } else if (state in 1..3 && !cn7CallActive) {
            cn7CallActive = true
            cn7CallEndMs = NEVER
            cn7HoldLogged = false
            log("BRIDGE CN7: HFP звонок (f1=$state), MEDIA после него только по MUSIC=1 от ГУ", true)
        }
    }

    private fun sendPauseKey(p: AaPeer) {
        lastPauseKeyMs = clockMs()
        p.sendKey(KEYCODE_MEDIA_PAUSE)
    }

    /** BT_HFP_CONNECTION from the HU: state=2 - the phone connected to the HU over Bluetooth (0 - disconnected). */
    @Synchronized
    fun onHuBtHfpConnection(state: Int?) {
        if (state == 2) {
            lastHfpConnectMs = clockMs()
            log("BRIDGE ГУ: BT HFP подключён (автоплей AA в ближайшие $BT_AUTOPLAY_WINDOW_MS мс не снимет паузу)", true)
        } else {
            log("BRIDGE ГУ: BT HFP состояние=$state", true)
        }
    }

    /** AA started playing again by itself (user play): audio is forwarded again. After BT HFP with no input from the HU this is autoplay - keep the pause. */
    private fun releaseHuPause(why: String) {
        if (!huPausedAa) return
        val now = clockMs()
        val p = peer
        if (p != null && now - lastHfpConnectMs < BT_AUTOPLAY_WINDOW_MS &&
            now - lastUserInputMs > USER_INPUT_WINDOW_MS) {
            if (now - lastPauseKeyMs >= REPAUSE_MIN_MS) {
                log("BRIDGE $why через ${now - lastHfpConnectMs} мс после BT HFP без ввода пользователя: автоплей, снова KEYCODE $KEYCODE_MEDIA_PAUSE", true)
                sendPauseKey(p)
            }
            return
        }
        huPausedAa = false
        callPausedAa = false
        resumeOnHuMusic = false
        log("BRIDGE $why: MEDIA снова пересылаю", true)
    }

    private fun ago(t: Long): String = if (t == NEVER) "не было" else "${clockMs() - t} мс назад"

    /** CARLIFE_DATA_SUBSCRIBE_START (on=true) / STOP from the HU; subscription moduleID: 0 navigation, 2 music. */
    @Synchronized
    fun onCarlifeSubscribe(moduleIds: List<Int>, on: Boolean) {
        for (id in moduleIds) meta.onSubscribe(id, on)
    }

    /** CHANGE_MD_THEME from the HU (h294): dark -> AA night mode, light -> day; auto (2) and anything else - day. */
    fun onCarlifeTheme(mode: Int?) {
        val m = mode ?: return log("BRIDGE CHANGE_MD_THEME без themeModes, тему не меняю", true)
        val prev = huTheme
        huTheme = m
        val night = m == THEME_DARK
        log("BRIDGE тема ГУ $prev -> $m (${themeName(m)}): AA night=$night${if (peer == null) ", AA не подключён, отдам при подключении" else ""}", true)
        peer?.sendNightMode(night)
    }

    /** VIDEO_ENCODER_PAUSE from the HU: the next START is a full one, with an audio reset. */
    @Synchronized
    fun onCarlifePause() {
        carlifePaused = true
        if (desktopSurfaceEnabled) outputEnabled = false
        if (exitPending) {
            // The HU left CarLife after our GO_TO_DESKTOP: tell AA there is no projection (NATIVE), return is via START
            exitPending = false
            log("BRIDGE ГУ вышел из CarLife (PAUSE) после «Выйти»: AA VideoFocus NATIVE", true)
            peer?.sendVideoFocusNative()
        }
    }

    /** The "Exit" tile in AA: VIDEO_FOCUS_REQUEST NATIVE. Ask the HU to go to its desktop; NATIVE for AA - when the HU sends PAUSE. */
    @Synchronized
    override fun onAaNativeFocusRequest() {
        if (link === NoLink || !carlifeStarted) {
            log("BRIDGE AA: «Выйти» (VIDEO_FOCUS NATIVE) проигнорирован: CarLife ${if (link === NoLink) "не подключён" else "ещё не START"}", true)
            return
        }
        log("BRIDGE AA: «Выйти» (VIDEO_FOCUS NATIVE) -> CarLife GO_TO_DESKTOP", true)
        exitPending = true
        link.goToDesktop()
        // AA waits for a reply to NATIVE with a black launcher area. Desay G6S (Mazda) sends neither PAUSE on exit nor START
        // on return (log 2026-10-12), so reply right away: the NATIVE -> PROJECTED cycle returns AA to the home screen.
        lastKeyframeRequest = clockMs()
        keyframeRequests++
        peer?.requestKeyFrame()
    }

    /** The HU's FEATURE_CONFIG parsed; mode = the AUDIO_TRANSMISSION_MODE value (null - no key). */
    fun onHuFeatureConfig(audioTransmissionMode: Int?) {
        featureConfigSeen = true
        if (audioTransmissionMode == CarlifeAudio.AUDIO_MODE_BT) {
            btAudio = true
            log("BRIDGE !!!!!! ГУ: AUDIO_TRANSMISSION_MODE=1 (звук по Bluetooth). Звук по USB НЕ шлю, AA-звук остаётся на телефоне (синки MEDIA/SPEECH не объявляю)", true)
        } else {
            log("BRIDGE AUDIO_TRANSMISSION_MODE=${audioTransmissionMode ?: "нет в списке"}: звук по USB ${if (usbAudioEnabled) "включён" else "выключен в UI"}", true)
        }
    }

    /**
     * The HU's HU_INFO parsed: Desay G6S is recognized by manufacturer and model (other Desay SV HUs are not caught),
     * Hyundai CN7 by product.
     */
    fun onHuInfo(manufacturer: String?, model: String?, product: String? = null, board: String? = null) {
        if (board == MOBIS_BOARD || model == MOBIS_BOARD) enableMobisNx4c()
        if (manufacturer == DESAY_MANUFACTURER && model == DESAY_G6S_MODEL) huDesayG6S = true
        vwIdName = manufacturer
        if (manufacturer == VW_BT_1420_MANUFACTURER) huVwBt1420 = true
        updateVwId()
        if (product == HYUNDAI_CN7_PRODUCT) {
            huHyundaiCn7 = true
            // with direct passthrough the screen flickers and goes dark, the channel is ~250 KiB/s (h638); BridgeService restores the field to the setting next session
            if (!transcodeEnabled) {
                transcodeEnabled = true
                log("BRIDGE ГУ Hyundai CN7: passthrough отключаю, перекодирование принудительно", true)
            }
        }
        if (manufacturer == PIONEER_MANUFACTURER && model == PIONEER_RM56_MODEL) {
            if (!huPioneerRm56) log("BRIDGE ГУ Pioneer RM56E8B: потолок ${PIONEER_RM56_CEILING_BPS / 1000} кбит/с, fps ≤ $PIONEER_RM56_MAX_FPS", true)
            huPioneerRm56 = true
            // in passthrough the cap and fps do not work (h277 test1); BridgeService restores the field to the setting next session
            if (!transcodeEnabled) {
                transcodeEnabled = true
                log("BRIDGE ГУ Pioneer RM56E8B: passthrough отключаю, перекодирование принудительно", true)
            }
        }
    }

    /**
     * Hyundai Tucson NX4 (Mobis CCNC, h242). The flag is set as early as possible (HU_INFO, fallback sign - the
     * STATISTIC_INFO channel), because some reactions (AOA write, auth, BT) are needed before STATISTIC_INFO. Direct passthrough is not
     * used under the flag: the Baidu encoder (20 fps, VBR, 3.84 Mbit/s) exists only in transcoding.
     */
    private fun enableMobisNx4c() {
        if (huMobisNx4c) return
        huMobisNx4c = true
        log("MOBIS CCNC: режим Baidu включён", true)
        if (!transcodeEnabled) {
            transcodeEnabled = true
            log("BRIDGE ГУ Mobis CCNC: passthrough отключаю, перекодирование принудительно", true)
        }
    }

    private var vwIdName: String? = null       // HU_INFO manufacturer = the HU's BT name ("VW BT NNNN", the digits differ per car)
    private var vwIdChannel: String? = null    // STATISTIC_INFO channel = HU firmware

    /** "My car" = VW ID. UNYX: a cap by IDR size and no HU recognition. BridgeService sets it for every session. */
    @Volatile var carVwId = false

    /**
     * VW ID - firmware 20082138 with any BT name except VW BT 1420 (a tester: 8 Mbit/s wireless and USB without drops,
     * log 2026-10-16); we wait for the name to tell that tester apart. Seen so far: "VW BT 1538" (h196) and "VW BT 4370" (ID. UNYX, 26.10.2026).
     * Other firmware - strictly as a pair from [VW_ID_IDR_LIMIT_HUS]: 20082128 + "VW BT 9491" (ID.6 Crozz, 24.10.2026).
     * The [carVwId] preset turns the cap on by itself.
     */
    private fun updateVwId() {
        val was = huVw20082138
        val name = vwIdName
        val channel = vwIdChannel
        huVw20082138 = carVwId || (name != null && channel != null && name != VW_BT_1420_MANUFACTURER &&
            (channel == VW_20082138_CHANNEL || channel == VW_ID_IDR_LIMIT_HUS[name]))
        if (huVw20082138 && !was) {
            val why = if (carVwId) "пресет VW ID. UNYX" else "$channel, $name"
            log("BRIDGE ГУ VW ID ($why): потолок битрейта по размеру IDR", true)
        }
    }

    /** The HU's STATISTIC_INFO parsed: a fallback sign for Desay G6S and the sign for VW 20082120 - the firmware build channel. */
    fun onHuStatistic(channel: String?) {
        if (channel == MOBIS_NX4C_CHANNEL) enableMobisNx4c()
        if (channel == DESAY_G6S_CHANNEL) huDesayG6S = true
        if (channel == HONDA_20832125_CHANNEL) huHondaVezel = true
        if (channel in TOYOTA_DESAY_CHANNELS) huToyotaDesay = true
        if (channel == HONDA_20772104_CHANNEL) huHonda20772104 = true
        if (channel == KIA_20032131_CHANNEL && !huKia20032131) {
            huKia20032131 = true
            log("BRIDGE ГУ Kia 20032131: LAUNCH_MODE_PHONE (кнопка трубки на руле) -> AA KEYCODE_CALL", true)
        }
        if (channel == MAZDA_20622111_CHANNEL && !huMazda20622111) {
            huMazda20622111 = true
            log("BRIDGE ГУ Mazda 20622111: VIDEO_DATA режу на куски ≤ $MAZDA_20622111_MAX_VIDEO_PACKET Б, потолок ${MAZDA_20622111_CEILING_BPS / 1000} кбит/с", true)
        }
        if (channel == SEMIDRIVE_X9_CHANNEL && !huSemidriveX9) {
            huSemidriveX9 = true
            log("BRIDGE ГУ SEMIDRIVE X9 21580005: MEDIA_INFO повторяю через 0,7 с (обложка на приборке)", true)
        }
        if (channel == HONDA_20772122_CHANNEL && !huHonda20772122) {
            huHonda20772122 = true
            log("BRIDGE ГУ Honda 20772122: потолок битрейта ${HONDA_20772122_CEILING_BPS / 1000} кбит/с, срез по IDR > ${HONDA_20772122_IDR_LIMIT / 1000} КБ (h1235)", true)
        }
        if (channel == BONAUTO_20362105_CHANNEL && !huBonAuto20362105) {
            huBonAuto20362105 = true
            log("BRIDGE ГУ Bon-Auto 20362105: потолок битрейта ${BONAUTO_20362105_CEILING_BPS / 1000} кбит/с (h1111)", true)
        }
        if (channel == VW_20082120_CHANNEL || channel == VW_CNS3_20082122_CHANNEL || channel == VW_CNS3_20082134_CHANNEL ||
            channel == VW_CNS2_20082114_CHANNEL || channel == SKODA_CNS3_21290002_CHANNEL) huVw20082120 = true
        if (channel == VW_CNS2_20082114_CHANNEL || channel == SKODA_CNS3_21290002_CHANNEL) huIdleVideoHeartbeat = true
        if (channel == VW_CNS3_20082122_CHANNEL && !huVwCns3_20082122) {
            huVwCns3_20082122 = true
            log("BRIDGE ГУ VW CNS3 20082122: звонок по флажку сообщаю ГУ (MODULE_STATUS PHONE + TELE_STATE), MEDIA на паузу", true)
        }
        if (channel == VW_CNS2_20082114_CHANNEL && !huVwCns2Delphi) {
            huVwCns2Delphi = true
            log("BRIDGE ГУ VW CNS2 Delphi 20082114: ответ ассистента в канал VR, антидребезг кнопки голоса", true)
        }
        if (isHondaChannel(channel) && !huHonda) {
            huHonda = true
            log("BRIDGE ГУ Honda (channel $channel): roadName под приборку, стрелки после SUBSCRIBE_START, перевзвод NAVI 0->1", true)
        }
        vwIdChannel = channel
        updateVwId()
    }

    /** MODULE_STATUS NAVI=1 went out (route / TTS / re-arm). Honda: the HU replies SUBSCRIBE_START - the arrows wait for it. */
    private fun naviRaised() {
        naviRaisedAt = clockMs()
        naviShownSinceRaise = false
        if (huHonda) meta.awaitSubscribe()
    }

    /**
     * Honda: before the first SHOW (new route, rerouting) and a repeated one after silence the cluster needs a MODULE_STATUS
     * NAVI 0->1 transition (h137, 2026-10-16 20:43:45: NAVI=1 was held by TTS, the SHOW of a new route went out without a transition - no arrows until
     * the end of the trip). A fresh NAVI=1 (younger than NAVI_REARM_FRESH_MS, no arrows after it) is left alone: the transition already happened.
     */
    @Synchronized
    private fun rearmNavi() {
        if (!huHonda || huDesayG6S) return
        if (naviSent && !naviShownSinceRaise && clockMs() - naviRaisedAt < NAVI_REARM_FRESH_MS) {
            naviShownSinceRaise = true
            return
        }
        if (naviSent) link.sendModuleStatus(CarlifeAudio.MODULE_NAVI, 0)
        if (link.sendModuleStatus(CarlifeAudio.MODULE_NAVI, 1)) {
            naviSent = true
            naviRaised()
            log("BRIDGE CarLife MODULE_STATUS NAVI 0->1 (Honda: перевзвод приборки перед SHOW)", true)
        }
    }

    /** CarLife session closed (USB EIO / detach / Stop). AA is left alone; from - the link being closed, someone else's is not detached. */
    fun onCarlifeClosed(from: CarlifeLink? = null) {
        if (closeCarlife(from)) mic.onCarlifeLost()      // outside the core lock: the microphone router takes its own
    }

    @Synchronized
    private fun closeCarlife(from: CarlifeLink?): Boolean {
        if (from != null && from !== link) {
            log("BRIDGE закрытие старой CarLife-сессии, текущая уже другая: игнор", false)
            return false
        }
        carlifeStarted = false
        exitPending = false
        gotIdr = false
        telephonyCall = null                   // the telephony subscription is closed together with the session
        callPausedAa = false
        resetAudio()
        stopTranscoderAsync()
        active = Source.PLACEHOLDER
        link = NoLink
        if (desktopInputEnabled) {
            touchDecimator.reset()
            touchPacer.reset()
            volumeSwipe.reset()
            railSwipe.reset()
        }
        touch.cancelOnClose()
        log("BRIDGE CarLife закрыт (AA ${if (aaVideoSeen) "жива" else "без видео"}, держим)", true)
        return true
    }

    /** CarLife touch fingers and sending them to AA ([TouchFingers]). */
    private val touch = TouchFingers(
        log = log, clockMs = clockMs, peer = { peer }, geometry = { videoMode },
        desktopInput = { desktopInputEnabled }, hondaVezel = { huHondaVezel }, onUserInput = { lastUserInputMs = it },
    )

    /**
     * HU TOUCH_ACTION -> AA. action as in MotionEvent: action&255 = 0 DOWN, 1 UP, 2 MOVE, 5 POINTER_DOWN, 6 POINTER_UP,
     * action>>8 = finger index. The second finger is at (px, py); 0,0 = no coordinates (then the last known ones).
     * Up to two fingers; the id of the remaining finger does not change after POINTER_UP. HU frame coordinates -> AA frame via
     * [VideoMode.mapTouch] (1:1 without margins). A single finger goes to AA the same way as before multitouch (id 0, action_index 0).
     */
    fun onCarlifeTouch(action: Int, x: Int, y: Int, px: Int = 0, py: Int = 0) {
        if (desktopInputEnabled) {
            val g = videoMode
            if (volumeSwipe.onTouch(action, x, y, px, py, g.outW, g.outH, volumeSwipeEnabled)) return
            val hidden = railHiddenProvider()
            if (railSwipe.onTouch(action, x, y, px, py, g.outW, g.outH, hidden != null, hidden == true)) return
        }
        if (desktopInputEnabled && action and 0xFF == 3) {
            // Discard delayed MOVE events instead of replaying them into an already cancelled gesture.
            touchDecimator.reset()
            touchPacer.reset()
            touch.dispatch(action, x, y, px, py)
            return
        }
        val every = touchDecimationProvider().every
        if (every != touchDecimationLogged) {
            touchDecimationLogged = every
            log("BRIDGE тач: прореживание MOVE ${if (every > 1) "×$every" else "выкл"} (настройка)", true)
        }
        touchDecimator.onTouch(action, x, y, px, py, every)
    }

    /** Decimator output: on Delphi through the burst pacer, on other HUs straight to AA. */
    private fun routeTouch(action: Int, x: Int, y: Int, px: Int, py: Int) {
        if (huVwCns2Delphi) {
            touchPacer.onTouch(action, x, y, px, py)
            if (touchPacer.bursts == 1 && !touchPacerLogged) {
                touchPacerLogged = true
                log("BRIDGE тач: ГУ шлёт MOVE пачками, раздаю равномерно между пачками (h425)", true)
            }
        } else {
            touch.dispatch(action, x, y, px, py)
        }
    }

    private var spsCropKickAt = NEVER              // h529: when to request a repeat IDR after the first one in a CarLife session
    private var sessionKickDone = false            // a repeat IDR is already scheduled in this CarLife session; after PAUSE/START the bridge sends a cycle anyway
    private var spsCropSrc: ByteArray? = null      // the last source SPS from AA and its rewritten version (null = failed)
    private var spsCropDst: ByteArray? = null

    /**
     * Passthrough with margins (WIDE*, R1024 with the SPS crop on, h529): AA's margins are added to the crop of every SPS,
     * the HU decoder cuts them off. If the SPS cannot be parsed, the original goes out (the HU shows the frame with margins), the reason is logged once.
     * Called only from the branch without a transcoder, so it also works on a fallback from a transcoder that was not created.
     */
    private fun spsCrop(au: ByteArray): ByteArray {
        if (videoMode.crop.isNone) return au
        return SpsCrop.mapSps(au) { sps ->
            if (!sps.contentEquals(spsCropSrc)) {
                spsCropSrc = sps
                spsCropDst = cropSps(sps, "")
            }
            spsCropDst ?: sps
        }
    }

    /** SPS from the AU to the log: POC, reference frames, VUI (bitstream_restriction decides whether the HU decoder holds frames in the DPB). */
    private fun logSps(who: String, au: ByteArray) {
        for (nal in AnnexB.nals(au)) {
            if (nal[0].toInt() and 0x1F != 7) continue
            val d = try {
                SpsVui.parse(nal).toString()
            } catch (e: RuntimeException) {
                "не разобрался: ${e.message}"
            }
            log("BRIDGE SPS $who: $d (${Hex.compact(nal, 48)})", true)
        }
    }

    private fun cropSps(sps: ByteArray, who: String): ByteArray? {
        val g = videoMode
        return try {
            val r = if (marginsAtBottom) SpsCrop.rewrite(sps, 0, g.marginW, 0, g.marginH)
            else SpsCrop.rewrite(sps, g.marginW / 2, g.marginW / 2, g.marginH / 2, g.marginH / 2)
            if (r.after.visibleW != g.outW || r.after.visibleH != g.outH) {
                throw SpsCrop.SpsException("видимая часть ${r.after.visibleW}x${r.after.visibleH}, ГУ ждёт ${g.outW}x${g.outH}")
            }
            log("BRIDGE SPS-кроп$who: ${r.before} -> ${r.after}, ${sps.size} -> ${r.sps.size} Б", true)
            r.sps
        } catch (e: SpsCrop.SpsException) {
            log("BRIDGE SPS-кроп$who не применён (${e.message}), SPS ${sps.joinToString("") { "%02x".format(it) }} уходит как есть", true)
            null
        }
    }

    /**
     * The placeholder in passthrough with SPS crop is encoded in the AA frame (aaW×aaH) and cut by the same crop (h529, Mazda 20622116):
     * the HU configures its decoder by the first SPS after START and cannot handle a frame size change mid-stream,
     * after a 1728x648 placeholder the 1920x1088 AA stream came out as a mess of dots until the next PAUSE/START.
     */
    val stubInAaGeometry: Boolean get() = !transcodeEnabled && !videoMode.crop.isNone

    /** Top-left corner of the visible part of the AA frame with the SPS crop: the placeholder draws its caption there. */
    val spsCropOrigin: Pair<Int, Int> get() = if (marginsAtBottom) 0 to 0 else videoMode.marginW / 2 to videoMode.marginH / 2

    private var stubCropSrc: ByteArray? = null     // same as spsCropSrc/Dst, for the placeholder encoder's SPS (the encoder drain thread)
    private var stubCropDst: ByteArray? = null

    /** The placeholder encoder's SPS with the same margins as AA ([stubInAaGeometry]). */
    fun stubSpsCrop(au: ByteArray): ByteArray = SpsCrop.mapSps(au) { sps ->
        if (!sps.contentEquals(stubCropSrc)) {
            stubCropSrc = sps
            stubCropDst = cropSps(sps, " заглушки")
        }
        stubCropDst ?: sps
    }

    /**
     * CMD LAUNCH_MODE_PHONE from the HU. Kia 20032131 (h672) sends it from the handset button on the wheel instead of hard key PHONE_CALL,
     * twice within ~200 ms: a second CALL to AA would dial a number, so a repeat within [LAUNCH_PHONE_DEBOUNCE_MS] is swallowed.
     * On other HUs the meaning of the command is unverified - log only.
     */
    fun onCarlifeLaunchPhone() {
        if (!huKia20032131) {
            log("BRIDGE LAUNCH_MODE_PHONE: не Kia 20032131, игнор", false)
            return
        }
        val now = clockMs()
        val since = now - lastLaunchPhoneMs
        lastLaunchPhoneMs = now
        if (since < LAUNCH_PHONE_DEBOUNCE_MS) {
            log("BRIDGE LAUNCH_MODE_PHONE повтор через $since мс, игнор", true)
            return
        }
        onCarlifeHardKey(HARD_KEY_PHONE_CALL)
    }

    /**
     * HU_GEAR_INFO from the HU. Kia 20032131 (h672) turns CarLife off on the reversing camera and after R holds the Baidu splash
     * for ~3 s until an IDR arrives (its own passthrough IDRs every ~2.3 s). true = left R, the caller asks for a keyframe.
     */
    @Synchronized
    fun onHuGear(gear: Int?): Boolean {
        val prev = huGear
        huGear = gear ?: -1
        if (!huKia20032131 || prev != GEAR_REVERSE || gear == GEAR_REVERSE) return false
        log("BRIDGE передача R -> $gear: ГУ вернётся с камеры, прошу ключевой кадр", true)
        return true
    }

    /** HU TOUCH_CAR_HARD_KEY_CODE (wheel buttons) -> AA: an Android KeyEvent press per [HARD_KEY_TO_ANDROID]. */
    fun onCarlifeHardKey(code: Int) {
        lastUserInputMs = clockMs()
        HARD_KEY_TO_ROTARY[code]?.let { delta ->
            val p = peer
            if (p == null) {
                log("BRIDGE шайба keycode=$code проигнорирована: AA не подключён", true)
                return
            }
            log("BRIDGE шайба keycode=$code -> rotary $delta", true)
            p.sendRotary(delta)
            return
        }
        val call = if (huVwCns2Delphi) currentCall() else PhoneCall.IDLE
        if (code == HARD_KEY_MEDIA_STOP) muteMediaOnCall("ГУ прислало keycode=$code")
        val android = if (mapHomeKey && code == 0x01) 3 else delphiKey(code, call) ?: HARD_KEY_TO_ANDROID[code]
        if (call == PhoneCall.ACTIVE && code == HARD_KEY_SEEK_SUB) {
            log("BRIDGE руль keycode=$code: идёт звонок, назад не шлю", true)
            return
        }
        if (android == null) {
            log("BRIDGE руль keycode=$code: нет аналога в AA, игнор", true)
            return
        }
        if (android == KEYCODE_SEARCH && toPhoneAssistant("руль keycode=$code")) return
        val p = peer
        if (p == null) {
            log("BRIDGE руль keycode=$code проигнорирован: AA не подключён", true)
            return
        }
        if (android == KEYCODE_SEARCH && voiceKeyBounce("руль keycode=$code")) return
        val note = if (call != PhoneCall.IDLE) " (звонок ${call.name})" else ""
        log("BRIDGE руль keycode=$code -> AA KEYCODE $android$note", true)
        p.sendKey(android)
    }

    /**
     * Newer VW wheels have no handset button: while ringing or during a call, the seek buttons handle the call.
     * As on a phone: green on the left, red on the right. Ringing: back = answer (CALL), forward = reject (ENDCALL).
     * In a call: forward = hang up.
     * There is no pause button either: the HU sends a held seek as keycode 0, outside a call that is pause/play.
     * Only VW CNS2 Delphi 20082114 ([huVwCns2Delphi], a tester); on other HUs everything is as before.
     */
    private fun delphiKey(code: Int, call: PhoneCall): Int? = when {
        !huVwCns2Delphi -> null
        call == PhoneCall.IDLE && code == HARD_KEY_SEEK_HOLD -> KEYCODE_MEDIA_PLAY_PAUSE
        call == PhoneCall.RINGING && code == HARD_KEY_SEEK_SUB -> KEYCODE_CALL
        call != PhoneCall.IDLE && code == HARD_KEY_SEEK_ADD -> KEYCODE_ENDCALL
        else -> null
    }

    /**
     * VW CNS2 Delphi (h425) sends VR_START twice within 1-2 ms: the second KEYCODE_SEARCH closes the assistant
     * that was just opened. Voice button repeats more frequent than [VOICE_KEY_DEBOUNCE_MS] are swallowed.
     */
    private fun voiceKeyBounce(what: String): Boolean {
        val now = clockMs()
        val dup = now - lastVoiceKeyMs < VOICE_KEY_DEBOUNCE_MS
        if (dup) log("BRIDGE $what: повтор кнопки голоса через ${now - lastVoiceKeyMs} мс, глотаю", true)
        else lastVoiceKeyMs = now
        return dup
    }

    /**
     * Desktop mode: the voice button goes to the phone's assistant, not AA. There AA is a shadow, with no screen and
     * no microphone (navigation arrows only), and KEYCODE_SEARCH opens nothing in it (trip 04.11, Vezel).
     * null in Android Auto mode.
     */
    @Volatile var phoneAssistant: (() -> Unit)? = null

    /** true if the voice button was taken by the phone's assistant (or it is a bounce); false - let it go to AA. */
    private fun toPhoneAssistant(what: String): Boolean {
        val launch = phoneAssistant ?: return false
        if (voiceKeyBounce(what)) return true
        log("BRIDGE $what -> помощник телефона", true)
        launch()
        return true
    }

    /**
     * Desktop: Alice panel open/closed -> MODULE_STATUS VR=1/0, like Baidu MD (prepareShowVr/prepareCloseVr).
     * Without it Vezel says a few seconds after the voice button that the voice session cannot be activated (trip 05.11).
     */
    @Synchronized
    fun desktopVoiceStatus(on: Boolean) {
        desktopVoiceOn = on
        val s = if (on) 1 else 0
        if (link.sendModuleStatus(CarlifeAudio.MODULE_VR, s)) log("BRIDGE CarLife MODULE_STATUS VR=$s (панель Алисы)", true)
    }

    /** MODULE_CONTROL VR=1 from the HU (voice button) -> AA KEYCODE_SEARCH: AA opens the assistant and asks for the microphone itself. */
    fun onCarlifeVoiceKey() {
        lastUserInputMs = clockMs()
        if (toPhoneAssistant("кнопка голоса (MODULE_CONTROL VR=1)")) return
        val p = peer
        if (p == null) {
            log("BRIDGE кнопка голоса проигнорирована: AA не подключён", true)
            return
        }
        if (voiceKeyBounce("кнопка голоса (MODULE_CONTROL VR=1)")) return
        log("BRIDGE кнопка голоса (MODULE_CONTROL VR=1) -> AA KEYCODE $KEYCODE_SEARCH", true)
        p.sendKey(KEYCODE_SEARCH)
    }

    // --- AA events ---
    @Synchronized
    fun onAaConnecting() {
        resetTranscodeForAa()
        gotIdr = false
        aaConfig = null
        aaVideoSeen = false
    }

    @Synchronized
    fun onAaEnded(established: Boolean) {
        meta.onAaEnded()
        stopAllAudio("AA завершился")
        resetTranscodeForAa()
        val wasAa = active == Source.AA
        gotIdr = false
        aaConfig = null
        aaVideoSeen = false
        if (established || wasAa) placeholderText = disconnectedText
        if (wasAa || established) {
            active = Source.PLACEHOLDER
            log("BRIDGE AA завершился: источник -> заглушка '$placeholderText'", true)
            link.showPlaceholder(placeholderText)
        }
    }

    // --- AA audio ---
    private fun carlifeChannel(aaChan: Int): Int? = when (aaChan) {
        AapMessages.CH_AUDIO_MEDIA -> CarlifeAudio.CH_MEDIA
        AapMessages.CH_AUDIO_SPEECH -> CarlifeAudio.CH_TTS      // navigation prompts / voice
        else -> null                                              // SYSTEM (5): AA system sounds are not sent to the HU
    }

    private fun chName(ch: Int) = if (ch == CarlifeAudio.CH_MEDIA) "MEDIA" else "TTS"

    @Synchronized
    override fun onAudioStart(chan: Int) {
        log("BRIDGE AA audio START ch$chan (${AapMessages.channelName(chan)}) -> CarLife ${carlifeChannel(chan)?.let { chName(it) } ?: "не пересылается"}", true)
        if (carlifeChannel(chan) == CarlifeAudio.CH_MEDIA) releaseHuPause("AA MEDIA START")
        if (carlifeChannel(chan) == CarlifeAudio.CH_TTS) ttsPendingStop = false
        if (carlifeChannel(chan) == CarlifeAudio.CH_TTS && ttsStopTimer.cancel()) {
            log("BRIDGE TTS STOP отменён: SPEECH START до истечения ${TTS_STOP_DELAY_MS} мс, INIT не повторяю", true)
        }
        if (carlifeChannel(chan) == CarlifeAudio.CH_TTS && navStopTimer.cancel()) {
            log("BRIDGE h1318: подсказка VR STOP отменён: SPEECH START до истечения ${TTS_STOP_DELAY_MS} мс, INIT не повторяю", true)
        }
    }

    @Synchronized
    override fun onAudioData(chan: Int, pcm: ByteArray, ptsUs: Long) {
        val ch = carlifeChannel(chan)
        if (ch == null || !audioViaUsb || !carlifeStarted) {
            audioDropped++
            if (audioDropped <= 2 || audioDropped % 500 == 0L) {
                val why = when {
                    ch == null -> "SYSTEM-канал"
                    !audioViaUsb -> "звук по USB выключен/BT"
                    else -> "CarLife ещё не START"
                }
                log("BRIDGE AA audio ch$chan ${pcm.size} Б не пересылаю ($why), всего отброшено $audioDropped", false)
            }
            return
        }
        if (ch == CarlifeAudio.CH_TTS && (vrReply || (huVwCns2Delphi && voice && micModeProvider() != MicMode.PHONE))) {
            if (navVr) closeNavVr("голосовая сессия ассистента", moduleOff = false)
            sendVrReply(chan, pcm)
            return
        }
        // h1318 CNS3 log 21.11: during an AA voice session (HU microphone open, VR=1) ch4 carries the "listening" tone, not a prompt -
        // it is kept out of the prompt VR path: VR_STOP + VR=0 would end the open session, and the VR channel is busy with the HU microphone.
        if (ch == CarlifeAudio.CH_TTS && !voice && (navVr || navChannelProvider() == NavChannel.VR)) {
            sendNavViaVr(chan, pcm)
            return
        }
        if (ch == CarlifeAudio.CH_TTS) {
            if (ttsStopTimer.cancel()) log("BRIDGE TTS STOP отменён: данные ch$chan до истечения ${TTS_STOP_DELAY_MS} мс, INIT не повторяю", true)
        } else if (!admitMedia()) {
            return
        }
        if (audioInited[ch] != true) {
            val setting = if (ch == CarlifeAudio.CH_MEDIA) musicRateProvider() else MusicRate.AUTO
            val rate = when {
                ch != CarlifeAudio.CH_MEDIA -> 16000
                huPioneerRm56 -> MEDIA_RATE_PIONEER_RM56    // regardless of the setting: the HU's USB cannot handle video + music
                else -> setting.hz ?: if (huHyundaiCn7) MEDIA_RATE_CN7 else MEDIA_RATE
            }
            val channels = if (ch == CarlifeAudio.CH_MEDIA) 2 else 1
            if (ch == CarlifeAudio.CH_TTS) {
                ttsNaviHeld = true
                // like MD: sends MODULE_STATUS NAVI=1 before TTS and holds it
                if (!naviSent && link.sendModuleStatus(CarlifeAudio.MODULE_NAVI, 1)) {
                    naviSent = true
                    naviRaised()
                    log("BRIDGE CarLife MODULE_STATUS NAVI=1 (перед TTS INIT)", true)
                }
            }
            if (ch == CarlifeAudio.CH_TTS && huVwCns2Delphi && naviSent) {
                val wait = TTS_INIT_AFTER_NAVI_MS - (clockMs() - naviRaisedAt)
                if (ttsInitTimer.pending || wait > 0) {
                    if (!ttsInitTimer.pending) {
                        log("BRIDGE TTS INIT через $wait мс после NAVI=1 (h425), речь коплю", true)
                        ttsInitTimer.start(wait) { flushTtsPending() }
                    }
                    ttsPendingChan = chan
                    ttsPending.add(pcm.copyOf())
                    return
                }
            }
            if (!link.sendAudio(ch, CarlifeAudio.initType(ch), CarlifeAudio.initBody(rate, channels, 16))) {
                audioDropped++
                return
            }
            audioInited[ch] = true
            if (ch == CarlifeAudio.CH_MEDIA) log(com.autobridge.app.SettingsLedger.record(com.autobridge.app.SettingsLedger.Row("audio.music_rate",
                setting.name, if (huPioneerRm56) "Pioneer RM56" else if (huHyundaiCn7) "Hyundai CN7" else "-", "$rate")), false)
            log("BRIDGE CarLife ${chName(ch)} INIT ${rate}Гц ${channels}к 16бит (0x%08x)".format(CarlifeAudio.initType(ch)), true)
            if (ch == CarlifeAudio.CH_TTS) {
                val prerollMs = ttsPrerollProvider().ms ?: if (huVw20082120) TTS_PREROLL_MS else 0
                if (prerollMs > 0) sendTtsPreroll(prerollMs)
                ttsPackets = 0
                mediaGuard = false
                mediaReleaseTimer.cancel()
            } else {
                mediaPaused = false
                mediaGateDrops = 0
                // the sample rate is fixed on MEDIA INIT; every new INIT is a stream from scratch
                mediaPcm.onInit(rate) {
                    when {
                        huPioneerRm56 -> "авто: Pioneer RM56E8B"
                        setting.hz != null -> "настройка"
                        else -> "авто: Hyundai CN7"
                    }
                }
                musicStatus(1)
            }
        }
        var out = pcm
        if (ch == CarlifeAudio.CH_MEDIA) {
            out = mediaPcm.process(pcm)
            if (out !== pcm && out.isEmpty()) return       // the resampler buffers its input
        }
        val chunkMax = when (ch) {
            CarlifeAudio.CH_MEDIA -> mediaChunkProvider().bytes ?: CarlifeAudio.MAX_CHUNK
            CarlifeAudio.CH_TTS -> voiceChunkMax()
            else -> CarlifeAudio.MAX_CHUNK
        }
        if (ch == CarlifeAudio.CH_MEDIA) mediaPcm.noteChunk(chunkMax)
        var off = 0
        while (off < out.size) {
            val n = minOf(chunkMax, out.size - off)
            val chunk = if (off == 0 && n == out.size) out else out.copyOfRange(off, off + n)
            if (!link.sendAudio(ch, CarlifeAudio.dataType(ch), chunk)) {
                audioDropped++
            } else {
                audioBytes += n
                AaState.audioBytes = audioBytes
            }
            off += n
        }
        val c = (audioLogged[ch] ?: 0L) + 1
        audioLogged[ch] = c
        if (c <= 2 || c % 200 == 0L) log("BRIDGE AA audio ch$chan ${pcm.size} Б -> CarLife ${chName(ch)} (#$c, всего ${audioBytes / 1024} КиБ)", false)
        if (ch == CarlifeAudio.CH_TTS && ++ttsPackets <= TTS_DIAG_PACKETS) {
            val (peak, rms) = CarlifeAudio.pcm16Stats(pcm)
            log("BRIDGE TTS пакет #$ttsPackets: ${pcm.size} Б, peak=$peak rms=%.1f${if (peak == 0) " (ВСЕ НУЛИ)" else ""}".format(rms), false)
        }
    }

    @Synchronized
    override fun onAudioStop(chan: Int) {
        val ch = carlifeChannel(chan) ?: return
        log("BRIDGE AA audio STOP ch$chan", true)
        if (ch == CarlifeAudio.CH_TTS && ttsInitTimer.pending) {
            ttsPendingStop = true
            log("BRIDGE TTS STOP после выдачи накопленной речи (${ttsPending.sumOf { it.size }} Б)", true)
            return
        }
        if (vrReply && ch == CarlifeAudio.CH_TTS) {
            vrReply = false
            link.sendAudio(CarlifeAudio.CH_VR, CarlifeAudio.VR_STOP, ByteArray(0))
            log("BRIDGE CarLife VR STOP (0x%08x)".format(CarlifeAudio.VR_STOP), true)
            vrModuleOff("последний VR STOP после голосовой сессии")
            return
        }
        if (navVr && ch == CarlifeAudio.CH_TTS) {
            if (!navStopTimer.pending) {
                log("BRIDGE h1318: подсказка VR STOP отложен на ${TTS_STOP_DELAY_MS} мс", true)
                navStopTimer.start(TTS_STOP_DELAY_MS) { navStopNow() }
            }
            return
        }
        if (ch == CarlifeAudio.CH_MEDIA) {
            requestMediaPause("AA STOP ch$chan")
        } else if (audioInited[ch] == true && !ttsStopTimer.pending) {
            log("BRIDGE CarLife TTS STOP отложен на ${TTS_STOP_DELAY_MS} мс", true)
            ttsStopTimer.start(TTS_STOP_DELAY_MS) { ttsStopNow() }
        }
    }

    /**
     * AA speech during a voice session -> the VR channel (VR_INIT 16 kHz mono, VR_DATA), like a Baidu assistant reply.
     * VW CNS2 Delphi (h425) does not play assistant speech that arrives on TTS right after microphone recording.
     */
    private fun sendVrReply(chan: Int, pcm: ByteArray) {
        if (!vrReply) {
            if (audioInited[CarlifeAudio.CH_TTS] == true) stopAudio(CarlifeAudio.CH_TTS)
            if (!link.sendAudio(CarlifeAudio.CH_VR, CarlifeAudio.VR_INIT, CarlifeAudio.initBody(16000, 1, 16))) {
                audioDropped++
                return
            }
            vrReply = true
            ttsPackets = 0
            log("BRIDGE CarLife VR INIT 16000Гц 1к 16бит (0x%08x): речь AA ch$chan в голосовой сессии".format(CarlifeAudio.VR_INIT), true)
        }
        val chunkMax = voiceChunkMax()
        var off = 0
        while (off < pcm.size) {
            val n = minOf(chunkMax, pcm.size - off)
            val chunk = if (off == 0 && n == pcm.size) pcm else pcm.copyOfRange(off, off + n)
            if (!link.sendAudio(CarlifeAudio.CH_VR, CarlifeAudio.VR_DATA, chunk)) audioDropped++ else audioBytes += n
            off += n
        }
        AaState.audioBytes = audioBytes
        if (++ttsPackets <= TTS_DIAG_PACKETS) log("BRIDGE VR пакет #$ttsPackets: ${pcm.size} Б", false)
    }

    /**
     * h1318: navigator prompts (SPEECH) -> the VR channel instead of TTS: VR_INIT 16 kHz mono, VR_DATA. Without MODULE_STATUS NAVI=1 and VR=1,
     * without the h425 delay: the HU sees an ordinary voice stream and may hand the volume buttons to "voice". The silence pre-roll
     * after VR_INIT is [NAV_VR_PREROLL_MS] or the "Silence before prompt" setting (ADR 0078).
     * Its own flag [navVr], not [vrReply]: the Delphi voice session takes the old branch.
     */
    private fun sendNavViaVr(chan: Int, pcm: ByteArray) {
        if (navStopTimer.cancel()) log("BRIDGE h1318: подсказка VR STOP отменён: данные ch$chan до истечения ${TTS_STOP_DELAY_MS} мс, INIT не повторяю", true)
        if (!navVr) {
            if (audioInited[CarlifeAudio.CH_TTS] == true) stopAudio(CarlifeAudio.CH_TTS)
            if (!link.sendAudio(CarlifeAudio.CH_VR, CarlifeAudio.VR_INIT, CarlifeAudio.initBody(16000, 1, 16))) {
                audioDropped++
                return
            }
            navVr = true
            navVrPackets = 0
            log("BRIDGE h1318: подсказка ch$chan -> CarLife VR INIT 16000Гц 1к 16бит", true)
            // Vezel 30.11: the HU mutes music and opens voice with a delay - without silence the first syllables were lost (ADR 0078)
            val prerollMs = ttsPrerollProvider().ms ?: NAV_VR_PREROLL_MS
            if (prerollMs > 0) sendTtsPreroll(prerollMs, CarlifeAudio.CH_VR, CarlifeAudio.VR_DATA, "h1318: подсказка VR")
        }
        val chunkMax = voiceChunkMax()
        var off = 0
        while (off < pcm.size) {
            val n = minOf(chunkMax, pcm.size - off)
            val chunk = if (off == 0 && n == pcm.size) pcm else pcm.copyOfRange(off, off + n)
            if (!link.sendAudio(CarlifeAudio.CH_VR, CarlifeAudio.VR_DATA, chunk)) audioDropped++ else audioBytes += n
            off += n
        }
        AaState.audioBytes = audioBytes
        if (++navVrPackets <= TTS_DIAG_PACKETS) {
            val (peak, rms) = CarlifeAudio.pcm16Stats(pcm)
            log("BRIDGE h1318: подсказка VR пакет #$navVrPackets: ${pcm.size} Б, peak=$peak rms=%.1f${if (peak == 0) " (ВСЕ НУЛИ)" else ""}".format(rms), false)
        }
    }

    /** h1318: the delayed prompt VR_STOP fired: close the stream and always release VR (insurance against volume sticking on voice). */
    private fun navStopNow() = closeNavVr(null, moduleOff = true)

    private fun closeNavVr(why: String?, moduleOff: Boolean) {
        navStopTimer.cancel()
        if (!navVr) return
        navVr = false
        link.sendAudio(CarlifeAudio.CH_VR, CarlifeAudio.VR_STOP, ByteArray(0))
        log("BRIDGE h1318: подсказка VR STOP" + (why?.let { " ($it)" } ?: ""), true)
        if (moduleOff && (desktopVoiceOn || voice)) {
            // the panel / voice session will close - their VR=0 will go out
            log("BRIDGE h1318: VR=0 после подсказки не шлю: ${if (voice) "голосовая сессия AA" else "панель Алисы открыта"}", true)
        } else if (moduleOff && link.sendModuleStatus(CarlifeAudio.MODULE_VR, 0)) {
            log("BRIDGE h1318: CarLife MODULE_STATUS VR=0 (после подсказки)", true)
        }
        // h1318 (VW CNS3 20082141, 23.11): on a VR stream the HU mutes its music source entirely and does not bring it
        // back by itself - music stays silent until you go to the HU's "Music" menu and back. As after a voice session: MEDIA
        // again via INIT + MUSIC=1 on the first data.
        if (moduleOff && audioInited[CarlifeAudio.CH_MEDIA] == true) {
            audioInited[CarlifeAudio.CH_MEDIA] = false
            log("BRIDGE h1318: после подсказки MEDIA поднимется через INIT на первых данных", true)
        }
    }

    /**
     * h425: after a reply on the VR channel VW CNS2 Delphi leaves the volume buttons on the voice channel until the cable is
     * replugged. MODULE_STATUS VR=0 goes out when the microphone closes, but the VR reply comes after it: repeat VR=0
     * once both the AA voice session has ended and the VR stream is closed.
     */
    private fun vrModuleOff(why: String) {
        if (!huVwCns2Delphi || voice || vrReply || navVr) return
        if (link.sendModuleStatus(CarlifeAudio.MODULE_VR, 0)) log("BRIDGE CarLife MODULE_STATUS VR=0 ($why)", true)
    }

    // --- Assistant voice session: MEDIA paused, data not forwarded; exit with burst smoothing 2/2/1/2/2 ---
    @Synchronized
    override fun onVoiceSession(status: Int) {
        when (status) {
            1 -> {
                val cancelled = voiceExitTimer.cancel()
                if (!voice) {
                    voice = true
                    log("BRIDGE голосовая сессия: старт, MEDIA на паузу, данные MEDIA не пересылаю", true)
                    requestMediaPause("голосовая сессия")
                    closeNavVr("старт голосовой сессии", moduleOff = false)   // h1318: Delphi starts VR_INIT cleanly
                } else if (cancelled) {
                    log("BRIDGE голосовая сессия: выход отменён (снова status=1)", true)
                }
            }
            2 -> if (voice && !voiceExitTimer.pending) {
                voiceExitTimer.start(VOICE_EXIT_DELAY_MS) {
                    voice = false
                    log("BRIDGE голосовая сессия: выход, MEDIA поднимется через INIT на первых данных", true)
                    vrModuleOff("выход из голосовой сессии")
                }
            }
            else -> log("BRIDGE голосовая сессия: status=$status не знаю, игнор", false)
        }
    }

    // --- MEDIA control packets (PAUSE) go in turn: not while TTS is initialized or until TTS_STOP+300 ms ---
    private fun mediaBlocked() = (audioInited[CarlifeAudio.CH_TTS] == true || mediaGuard)

    /** Desired MEDIA state = paused: immediately or, while TTS is busy, after TTS_STOP+300 ms. */
    private fun requestMediaPause(why: String) {
        if (audioInited[CarlifeAudio.CH_MEDIA] != true) {
            pendingMediaPause = false
            return
        }
        if (mediaBlocked()) {
            pendingMediaPause = true
            log("BRIDGE MEDIA пауза отложена ($why): TTS занят, применю после TTS_STOP+${MEDIA_AFTER_TTS_MS} мс", true)
            return
        }
        pendingMediaPause = false
        pauseMedia(why)
    }

    private fun pauseMedia(why: String) {
        audioInited[CarlifeAudio.CH_MEDIA] = false
        mediaPaused = true
        link.sendAudio(CarlifeAudio.CH_MEDIA, CarlifeAudio.MEDIA_PAUSE, ByteArray(0))
        log("BRIDGE CarLife MEDIA PAUSE (0x%08x), $why".format(CarlifeAudio.MEDIA_PAUSE), true)
        musicStatus(0)
    }

    /** The speech packet size, set explicitly or chosen by HU; null = as AA delivers it (Auto on other HUs). */
    private fun voiceChunkOverride(): Int? = voiceChunkProvider().bytes ?: if (huVwCns2Delphi) VOICE_CHUNK_DELPHI else null

    /** The speech packet size (VR reply and TTS) for the current send; a change of value is logged once. */
    private fun voiceChunkMax(): Int {
        val size = voiceChunkOverride() ?: CarlifeAudio.MAX_CHUNK
        if (size != voiceChunkLogged) {
            voiceChunkLogged = size
            log("BRIDGE голос: пакеты по $size Б (${if (voiceChunkProvider().bytes != null) "настройка" else "авто ГУ"})", true)
        }
        return size
    }

    /**
     * Silence right after TTS_INIT (VW CNS3 20082122, h222: hiss at the start of a prompt). Baidu buffers the phrase
     * and sends it in 4096 B packets faster than real time (NaviTTSController.splitAndSendTTSData), so the HU
     * has a reserve; AA delivers speech in real time from the first packet, no reserve. Zeros let the HU open
     * the path on silence and keep the buffer [ms] ahead until the end of the phrase. The zero chunks are cut to the voice
     * packet size if it is set (setting or auto-1024 on Delphi), otherwise TTS_PREROLL_CHUNK.
     */
    private fun sendTtsPreroll(ms: Int, ch: Int = CarlifeAudio.CH_TTS, type: Int = CarlifeAudio.TTS_DATA, what: String = "TTS") {
        val zeros = ByteArray((ms * TTS_BYTES_PER_SEC / 1000) and 1.inv())
        val chunkMax = voiceChunkOverride() ?: TTS_PREROLL_CHUNK
        var off = 0
        while (off < zeros.size) {
            val n = minOf(chunkMax, zeros.size - off)
            if (!link.sendAudio(ch, type, zeros.copyOfRange(off, off + n))) {
                log("BRIDGE $what пре-ролл: очередь полна, отправлено ${off * 1000 / TTS_BYTES_PER_SEC} из $ms мс", true)
                return
            }
            off += n
        }
        log("BRIDGE $what пре-ролл $ms мс тишины (${zeros.size} Б) после INIT", true)
    }

    /** The [ttsInitTimer] expired: the buffered speech goes the usual way (INIT, pre-roll, data), then the delayed STOP. */
    private fun flushTtsPending() {
        val chunks = ttsPending.toList()
        ttsPending.clear()
        val stop = ttsPendingStop
        ttsPendingStop = false
        log("BRIDGE TTS: выдаю накопленную речь ${chunks.sumOf { it.size }} Б (${chunks.size} пакетов)", true)
        for (c in chunks) onAudioData(ttsPendingChan, c, 0)
        if (stop) onAudioStop(ttsPendingChan)
    }

    private fun dropTtsPending() {
        ttsInitTimer.cancel()
        ttsPending.clear()
        ttsPendingStop = false
    }

    /** The actual TTS_STOP (debounce timer); after it MEDIA packets wait another MEDIA_AFTER_TTS_MS. */
    private fun ttsStopNow() {
        stopAudio(CarlifeAudio.CH_TTS)
        mediaGuard = true
        mediaReleaseTimer.start(MEDIA_AFTER_TTS_MS) {
            mediaGuard = false
            if (pendingMediaPause) {
                pendingMediaPause = false
                if (audioInited[CarlifeAudio.CH_MEDIA] == true) pauseMedia("отложенная пауза после TTS")
            }
        }
    }

    /**
     * VW CNS2 Delphi (h425): on an incoming call the HU goes to its own call and stops taking MEDIA. The AA music tail (~3 s before
     * MEDIA_STOP) clogged the shared USB stream: video and audio stalled for ~20 s, sometimes EIO. If music is paused beforehand,
     * there is no problem (a tester, log 24.10 22:13). So on a call MEDIA PAUSE right away and the tail is not forwarded until AA play.
     */
    @Synchronized
    private fun muteMediaOnCall(why: String) {
        if (!huVwCns2Delphi || huPausedAa || !carlifeStarted) return
        val call = currentCall()
        if (call == PhoneCall.IDLE) return
        muteMedia(call, why)
    }

    /** The core of [muteMediaOnCall]: the call is already recognized; the MEDIA_DATA tail is thrown out of the USB queue before it clogs the HU. */
    private fun muteMedia(call: PhoneCall, why: String) {
        huPausedAa = true
        callPausedAa = true
        resumeOnHuMusic = false
        val dropped = link.dropQueuedMedia()
        log("BRIDGE звонок ${call.name} ($why): MEDIA на паузу, хвост музыки AA не пересылаю, из очереди USB выброшено MEDIA_DATA: $dropped (h425)", true)
        requestMediaPause("звонок на телефоне")
    }

    /**
     * Call state from TelephonyManager (CALL_STATE_*: 0 IDLE, 1 RINGING, 2 OFFHOOK), called by CarLifeSession before
     * it reports the call to the HU. On Delphi RINGING/OFFHOOK mutes MEDIA right away, without waiting for the AA player and AudioManager.mode to change.
     * IDLE after our call pause: if the AA player is playing, we clear the pause ourselves - there may be no play event
     * when the call was dropped before the player stopped.
     */
    @Synchronized
    fun onPhoneCallState(state: Int) {
        val call = when (state) {
            CallStateSource.RINGING -> PhoneCall.RINGING
            CallStateSource.OFFHOOK -> PhoneCall.ACTIVE
            else -> PhoneCall.IDLE
        }
        val prev = telephonyCall
        telephonyCall = call
        if (prev == call) return
        if (call != PhoneCall.IDLE) {
            when {
                !huReportsCalls -> log("BRIDGE звонок ${call.name} (телефония): ГУ не VW CNS2 Delphi/CNS3 20082122, MEDIA не трогаю", true)
                !carlifeStarted -> log("BRIDGE звонок ${call.name} (телефония): CarLife ещё не START, гасить нечего", true)
                huPausedAa -> log("BRIDGE звонок ${call.name} (телефония): MEDIA уже на паузе", true)
                else -> muteMedia(call, "телефония")
            }
        } else if (callPausedAa) {
            if (meta.playing) releaseHuPause("звонок закончен, плеер AA играет")
            else log("BRIDGE звонок закончен: плеер AA стоит, MEDIA держу на паузе до play", true)
        } else if (prev != null) {
            log("BRIDGE звонок закончен (телефония): пауза MEDIA была не от звонка, не трогаю", false)
        }
    }

    /** Whether to let MEDIA_DATA through; no = data dropped (voice / waiting for INIT after TTS). */
    private fun admitMedia(): Boolean {
        if (huPausedAa && !callPausedAa) releaseDesktopPauseIfPlaying()
        val why = when {
            voice -> "идёт голосовая сессия"
            huPausedAa -> "ГУ на своём источнике, AA на паузе (хвост буфера)"
            audioInited[CarlifeAudio.CH_MEDIA] != true && mediaBlocked() -> "TTS занят, MEDIA ждёт INIT"
            else -> null
        }
        if (why != null) {
            mediaGateDrops++
            if (mediaGateDrops == 1L || mediaGateDrops % 500 == 0L) log("BRIDGE AA audio MEDIA данные отброшены: $why (#$mediaGateDrops)", false)
            return false
        }
        if (pendingMediaPause) {
            pendingMediaPause = false
            log("BRIDGE отложенная пауза MEDIA отменена: данные снова идут", true)
        }
        return true
    }

    /** Civic 2021 (h629) with audio over BT: music is played by the HU's BT source, CarLife music is not announced to it. */
    private val hondaBtMusic get() = huHonda20772104 && !audioViaUsb

    private fun musicStatus(status: Int) {
        link.sendModuleStatus(CarlifeAudio.MODULE_MUSIC, status)
    }

    /**
     * The initial MODULE_STATUS with all modules = 0 goes out on a timer 500 ms after the handshake and overwrites
     * MUSIC=1 / NAVI=1 raised earlier. h1054 (VW CNS3): desktop music started 166 ms before the burst,
     * the HU considered MUSIC=0 the whole trip and did not take the track to the cluster. Repeat the current state.
     */
    @Synchronized
    fun onModuleListSent() {
        if (audioInited[CarlifeAudio.CH_MEDIA] == true) {
            musicStatus(1)
            log("BRIDGE CarLife MODULE_STATUS MUSIC=1 повторно: стартовая пачка его обнулила", true)
        }
        if (naviSent) {
            link.sendModuleStatus(CarlifeAudio.MODULE_NAVI, 1)
            log("BRIDGE CarLife MODULE_STATUS NAVI=1 повторно: стартовая пачка его обнулила", true)
        }
    }

    /** The AA player changed state (ch9). MUSIC by it - only when audio is not over USB: otherwise MEDIA INIT/PAUSE owns it. */
    private fun musicByState(playing: Boolean) {
        if (playing) synchronized(this) {
            if (assistantHold.playerStarted()) {
                assistantHoldTimer.cancel()
                log("BRIDGE плеер AA заиграл, пока голос держал паузу («включи музыку» или play): паузу отпускаю", true)
            }
        }
        if (playing) releaseHuPause("AA заиграл")
        else {
            val now = clockMs()
            lastExternalStopMs = if (now - lastPauseKeyMs > USER_INPUT_WINDOW_MS && now - lastUserInputMs > USER_INPUT_WINDOW_MS) now else NEVER
            log("BRIDGE AA плеер остановился: наш KEYCODE $KEYCODE_MEDIA_PAUSE ${ago(lastPauseKeyMs)}, ввод пользователя ${ago(lastUserInputMs)}, BT HFP ${ago(lastHfpConnectMs)}", true)
            muteMediaOnCall("плеер AA остановился")
        }
        if (audioViaUsb || !carlifeStarted) return
        if (hondaBtMusic) {
            log("BRIDGE Honda 20772104: MODULE_STATUS MUSIC не шлю, звук по BT - ГУ держит свой BT-источник", false)
            return
        }
        if (link.sendModuleStatus(CarlifeAudio.MODULE_MUSIC, if (playing) 1 else 0)) {
            log("BRIDGE CarLife MODULE_STATUS MUSIC=${if (playing) 1 else 0} (плеер AA, звук не по USB)", true)
        }
    }

    /**
     * The route holds / releases NAVI. NAVI=0 goes out only when TTS does not hold it either. NAVI=1 for the whole route is needed by
     * the Honda Vezel cluster ("Turn by turn waiting for your smartphone"); Desay G6S mutes the stock radio with it (a tester's log
     * 2026-10-12), there NAVI=1 only around TTS.
     */
    private fun routeNavi(on: Boolean) {
        if (huDesayG6S) {
            routeNaviHeld = false
            if (on) log("BRIDGE маршрут: MODULE_STATUS NAVI=1 не шлю (Desay G6S: глушит радио)", false)
            return
        }
        routeNaviHeld = on
        if (on) naviEndPending = false
        if (on && !naviSent) {
            if (link.sendModuleStatus(CarlifeAudio.MODULE_NAVI, 1)) {
                naviSent = true
                naviRaised()
                log("BRIDGE CarLife MODULE_STATUS NAVI=1 (маршрут)", true)
            }
        } else if (!on && naviSent && !ttsNaviHeld) {
            naviSent = false
            link.sendModuleStatus(CarlifeAudio.MODULE_NAVI, 0)
            log("BRIDGE CarLife MODULE_STATUS NAVI=0 (маршрут закончен)", true)
        } else if (!on && naviSent) {
            naviEndPending = true
            log("BRIDGE маршрут закончен, NAVI=1 держит TTS", false)
        }
    }

    private fun stopAudio(ch: Int) {
        if (ch == CarlifeAudio.CH_TTS) {
            ttsStopTimer.cancel()
            dropTtsPending()
        }
        val wasInited = audioInited[ch] == true
        if (wasInited || (ch == CarlifeAudio.CH_MEDIA && mediaPaused)) {
            audioInited[ch] = false
            if (ch == CarlifeAudio.CH_MEDIA) {
                mediaPaused = false
                if (wasInited) musicStatus(0)
            }
            link.sendAudio(ch, CarlifeAudio.stopType(ch), ByteArray(0))
            log("BRIDGE CarLife ${chName(ch)} STOP (0x%08x)".format(CarlifeAudio.stopType(ch)), true)
        }
        if (ch == CarlifeAudio.CH_TTS) releaseTtsNavi()
    }

    /**
     * TTS ended: NAVI is no longer needed for it. If the route has already ended (the last "You have arrived" played
     * after INACTIVE), NAVI=0 goes out here, otherwise the cluster stays in navigation until the end of the session.
     */
    private fun releaseTtsNavi() {
        ttsNaviHeld = false
        if (naviEndPending && naviSent && !routeNaviHeld) {
            naviEndPending = false
            naviSent = false
            link.sendModuleStatus(CarlifeAudio.MODULE_NAVI, 0)
            log("BRIDGE CarLife MODULE_STATUS NAVI=0 (TTS закончился, маршрута нет)", true)
        }
    }

    /** Reset of the CarLife session's audio state (START / close): the link is already new or dead, nothing is sent. */
    private fun resetAudio() {
        audioInited.clear()
        ttsStopTimer.cancel()
        navStopTimer.cancel()
        navVr = false
        dropTtsPending()
        mediaReleaseTimer.cancel()
        naviSent = false
        naviEndPending = false
        ttsNaviHeld = false
        mediaPaused = false
        mediaGuard = false
        pendingMediaPause = false
        mediaGateDrops = 0
    }

    private fun stopAllAudio(why: String) {
        ttsStopTimer.cancel()
        closeNavVr(why, moduleOff = true)       // h1318: an open prompt stream is closed right away
        mediaReleaseTimer.cancel()
        voiceExitTimer.cancel()
        voice = false
        mediaGuard = false
        pendingMediaPause = false
        if (audioInited.values.any { it } || mediaPaused) log("BRIDGE останавливаю звук CarLife: $why", true)
        stopAudio(CarlifeAudio.CH_MEDIA)
        stopAudio(CarlifeAudio.CH_TTS)
        ttsNaviHeld = false
        if (naviSent && !routeNaviHeld) {
            naviSent = false
            link.sendModuleStatus(CarlifeAudio.MODULE_NAVI, 0)
            log("BRIDGE CarLife MODULE_STATUS NAVI=0", true)
        }
    }

    // --- AA metadata ---
    @Synchronized
    override fun onMediaStatus(s: AaMediaStatus) = meta.onMediaStatus(s)

    @Synchronized
    override fun onMediaMetadata(m: AaMediaMetadata) = meta.onMediaMetadata(m)

    /** The phone's player in desktop mode (DesktopMediaMeta): the track goes to the cluster, MODULE_STATUS MUSIC and the HU pause are left alone. */
    @Synchronized
    fun onDesktopMediaStatus(s: AaMediaStatus) = meta.onMediaStatus(s, notifyPlayer = false)

    @Synchronized
    override fun onNavCluster(start: Boolean) = meta.onNavCluster(start)

    @Synchronized
    override fun onNavStatus(status: Int) = meta.onNavStatus(status)

    @Synchronized
    override fun onNavTurn(t: AaNavTurn) = meta.onNavTurn(t)

    @Synchronized
    override fun onNavDistance(d: AaNavDistance) = meta.onNavDistance(d)

    // --- AA video ---
    @Synchronized
    override fun onCodecConfig(annexB: ByteArray) {
        if (desktopSurfaceEnabled) return
        aaVideoSeen = true
        aaConfig = AnnexB.normalize(annexB)
        log("BRIDGE AA CODEC_CONFIG ${annexB.size} Б nal=${AnnexB.nalTypes(aaConfig!!)}", true)
        logSps("AA", aaConfig!!)
        if (carlifeStarted) transcoder?.feedConfig(aaConfig!!)
    }

    @Synchronized
    override fun onFrame(annexB: ByteArray, ptsUs: Long) {
        if (desktopSurfaceEnabled) return
        aaVideoSeen = true
        AaState.frames.incrementAndGet()
        AaState.bytes += annexB.size
        aaFrame(annexB, ptsUs)
    }

    private fun aaFrame(annexB: ByteArray, ptsUs: Long) {
        if (desktopInputEnabled && desktopVideoError != null) {
            drop("desktop video stopped after encoder failure")
            return
        }
        if (!carlifeStarted) {
            drop("CarLife ещё не прислал START")
            return
        }
        val b = AnnexB.normalize(annexB)
        val types = AnnexB.nalTypes(b)
        val frameAt = clockMs()
        lastAaFrameAt = frameAt
        aaFrames++
        val t = transcoder
        if (t != null) {
            feedTranscoder(t, b, types, ptsUs)
            return
        }
        passthroughFrame(b, types)
    }

    private fun passthroughFrame(b: ByteArray, types: List<Int>) {
        if (!gotIdr) {
            if (5 !in types) {
                drop("P-кадр до IDR nal=$types")
                return
            }
            val payload = spsCrop(if (AnnexB.startsWithSps(b) && 8 in types) b else {
                val cfg = aaConfig
                if (cfg == null) {
                    drop("IDR без SPS/PPS и без CODEC_CONFIG")
                    return
                }
                AnnexB.glue(cfg, b)
            })
            val takeover = active != Source.AA
            if (!(if (takeover) link.sendVideoTakeover(payload) else link.sendVideo(payload))) {
                drop("первый IDR не принят CarLife (очередь/закрыто)")
                return
            }
            gotIdr = true
            waitSince = 0
            sent++
            idrSent++
            lastIdrSentMs = clockMs()
            latStats.sent(lastIdrSentMs)
            // h529 (Vezel): the HU sometimes loses the first AA IDR right after the placeholder IDR, and the screen is black until the next AA IDR (~60 s).
            // Log 211335: same without crop (R1080), so the repeat IDR is in all passthrough modes and on all HUs,
            // but once per CarLife session: after PAUSE/START it would cause an extra jolt (0.9 s of freeze frame)
            if (!sessionKickDone) {
                sessionKickDone = true
                spsCropKickAt = lastIdrSentMs + SPS_CROP_KICK_MS
            }
            if (active != Source.AA) {
                active = Source.AA
                log("BRIDGE источник -> AA (первый IDR ${payload.size} Б, nal=${AnnexB.nalTypes(payload)})", true)
                link.hidePlaceholder()
            } else {
                log("BRIDGE IDR -> CarLife ${payload.size} Б nal=${AnnexB.nalTypes(payload)} (SPS/PPS ${if (payload.size != b.size) "склеены" else "в кадре"})", true)
            }
            AaState.status = "мост: AA -> CarLife"
            return
        }
        val out = if (5 in types) spsCrop(b) else b
        if (!link.sendVideo(out)) {
            // frame lost: the HU decoder will drift, waiting for a new IDR
            gotIdr = false
            waitSince = clockMs()
            drop("кадр не принят CarLife, жду новый IDR")
            return
        }
        sent++
        latStats.sent(clockMs())
        if (5 in types) {
            idrSent++
            lastIdrSentMs = clockMs()
        }
        AaState.bridgeSent = sent
    }

    private fun drop(why: String) {
        dropped++
        AaState.bridgeDropped = dropped
        dropLogged++
        if (dropLogged <= 3 || dropLogged % 100 == 0L) log("BRIDGE отброшен AA-кадр (#$dropped): $why", false)
    }

    /** Every 0.5 s: a keyframe if there has been no IDR for long after START. */
    @Synchronized
    fun tick() {
        logStats()
        if (!carlifeStarted) return
        if (desktopSurfaceEnabled) return // Direct input has no upstream compressed stream to recover.
        val now = clockMs()
        latStats.logIfDue(now)
        if (spsCropKickAt != NEVER && now >= spsCropKickAt) {
            spsCropKickAt = NEVER
            lastKeyframeRequest = now
            keyframeRequests++
            log("BRIDGE повторный ключевой кадр через ${SPS_CROP_KICK_MS} мс после первого (ГУ могла потерять его на смене заглушка -> AA)", true)
            peer?.requestKeyFrame()
        }
        if (gotIdr || !aaVideoSeen) return
        if (waitSince == 0L) waitSince = now
        if (now - waitSince >= KEYFRAME_WAIT_MS && now - lastKeyframeRequest >= KEYFRAME_RETRY_MS) {
            lastKeyframeRequest = now
            keyframeRequests++
            log("BRIDGE жду IDR от AA ${(now - waitSince) / 1000.0} с: запрашиваю ключевой кадр (VideoFocus NATIVE -> PROJECTED) #$keyframeRequests", true)
            peer?.requestKeyFrame()
        }
    }

    private val guModel = GuQueueModel()
    private val latStats = LatencyStats()

    @Volatile private var disposed = false

    /**
     * The core is torn down for good (host closed, will not be reused): stop the timers.
     */
    @Synchronized
    fun dispose() {
        if (disposed) return
        disposed = true
        if (audioTimerLazy.isInitialized()) audioTimer.shutdownNow()
        if (micTimerLazy.isInitialized()) micTimer.shutdownNow()
    }

    /**
     * Stream to the HU every [LAT_STATS_MS] (passthrough): AA frames and the latency of a model of the HU with a constant display rate
     * ([GuQueueModel]). For finding latency buildup.
     */
    private inner class LatencyStats {
        private var aa = 0
        private var since = NEVER

        fun sent(now: Long) {
            aa++
            guModel.onFrame(now)
        }

        fun logIfDue(now: Long) {
            if (since == NEVER) since = now
            if (now - since < LAT_STATS_MS) return
            val sec = (now - since) / 1000.0
            if (aa > 0 && transcoder == null) {
                log("BRIDGE поток в ГУ за ${sec.toInt()} с: кадров AA $aa (${"%.1f".format(aa / sec)} fps)" +
                    "; модель ГУ ${guModel.fps} fps без пропусков: задержка сейчас ${guModel.delayMs(now)} мс, макс ${guModel.maxMs} мс", true)
            }
            aa = 0
            guModel.resetMax()
            since = now
        }

        fun resetSession() = guModel.reset()
    }

    // --- transcoding ---
    private fun startTranscoder() {
        if (desktopSurfaceEnabled) {
            startDesktopSurfaceEncoder()
            return
        }
        if (desktopInputEnabled && desktopVideoError != null) return
        outGotIdr = false
        outputEnabled = false
        var t = transcoder
        if (t == null) {
            t = link.createTranscoder(this)
            transcoder = t
            if (t == null) {
                if (desktopInputEnabled) {
                    stopDesktopVideo("Не удалось создать энкодер CarLife")
                    return
                }
                log("BRIDGE !!!!!! транскодер не поднялся (MediaCodec), откат на passthrough", true)
                val g = videoMode
                if (g is CustomVideoMode) {
                    // TODO: fall back to R720 by recreating the host; for now the HU expects an out frame but gets an AA backing frame with margins
                    log("BRIDGE !!!!!! своё разрешение ${g.outW}x${g.outH} без транскодера не получится: ГУ ждёт ${g.outW}x${g.outH}, " +
                        "а уйдёт кадр AA ${g.aaResolution} с полями ${g.marginW}x${g.marginH}. Выключите «Своё разрешение» или задайте другой размер", true)
                }
                return
            }
        }
        log("BRIDGE видео: режим перекодирование (AA -> декодер -> энкодер, повтор кадра 100 мс)", true)
        aaConfig?.let { t.feedConfig(it) }
        t.requestSyncFrame()        // encoder: keyframe on START, as soon as frames come
    }

    private fun stopTranscoderAsync() {
        val t = transcoder
        if (t == null && !desktopSurfaceCreating) return
        transcoder = null
        encCsd = null
        outGotIdr = false
        outputEnabled = false
        if (desktopSurfaceEnabled) {
            val generation = desktopSurfaceGeneration
            val listener = desktopSurfaceListener
            desktopSurfaceGeneration = 0L // Invalidate late codec callbacks before publishing a new encoder.
            desktopSurfaceReady = false
            desktopSurfaceFirstFrame = false
            desktopSurfaceCsdVerified = false
            desktopSurfaceCreating = false
            if (t != null && generation != 0L) {
                retiredSurfaceEncoders[generation] = RetiredSurfaceEncoder(t, listener)
                desktopSurfaceWorker().execute {
                    try {
                        listener?.onSurfaceClosing(generation)
                        synchronized(this) { closedSurfaceProducers.add(generation) }
                    } catch (e: Exception) {
                        val confirmed = synchronized(this) { generation in closedSurfaceProducers }
                        if (!confirmed) synchronized(this) {
                            stopDesktopVideo("Не подтверждено закрытие экрана DeX; Surface сохранён до завершения службы")
                        }
                        log("DEX surface close failed: ${e.javaClass.simpleName}; consumer retained until producer death is confirmed", true)
                    }
                    disposeRetiredSurfaceEncoder(generation)
                }
            }
        } else Thread({ t?.stop() }, "aa-transcoder-stop").start()
    }

    /** Called once before START after the previous transport's encoder has been retired. */
    @Synchronized fun configureDesktopVideo(owner: CarlifeLink, mode: VideoGeometry, density: Int) {
        check(link === owner && !carlifeStarted && transcoder == null && !desktopSurfaceCreating) { "Desktop video already started or session retired" }
        require(DesktopVideoGeometry.matchesNative(mode))
        DesktopGeometryPolicy.requireDensity(density)
        videoMode = mode
        densityOverride = density
    }

    /** Caller holds the core monitor; source work is deferred to the ordered lifecycle worker. */
    private fun startDesktopSurfaceEncoder() {
        if (desktopSurfaceStopped || desktopVideoError != null) return
        if (!DesktopVideoGeometry.matchesNative(videoMode)) {
            stopDesktopVideo("Прямой экран DeX требует ${DesktopVideoGeometry.outLabel} без кропа и масштаба")
            return
        }
        val listener = desktopSurfaceListener ?: return
        outGotIdr = false
        outputEnabled = desktopSurfaceReady && !carlifePaused
        transcoder?.let { it.requestSyncFrame(); return }
        if (desktopSurfaceCreating) return
        val generation = ++desktopSurfaceSequence
        val sourceLink = link
        val sourceMode = videoMode
        val sourceDensity = sourceMode.densityFor(densityOverride)
        desktopSurfaceGeneration = generation
        desktopSurfaceCreating = true
        desktopSurfaceReady = false
        desktopSurfaceFirstFrame = false
        desktopSurfaceCsdVerified = false
        outputEnabled = false
        encCsd = null
        desktopSurfaceWorker().execute {
            val valid = synchronized(this) {
                val current = !desktopSurfaceStopped && desktopSurfaceGeneration == generation && link === sourceLink &&
                    desktopVideoError == null && retiredSurfaceEncoders.isEmpty()
                if (!current && desktopSurfaceGeneration == generation) desktopSurfaceCreating = false
                current
            }
            if (!valid) return@execute
            // This runs after the previous source and encoder have both closed. Creating
            // codecs under the core monitor would also block USB while GL initializes.
            val t = try { sourceLink.createSurfaceEncoder(DesktopEncoderOutput(generation)) } catch (e: Exception) {
                log("DEX surface encoder creation failed: ${e.javaClass.simpleName}", true)
                null
            }
            val input = runCatching { t?.surfaceInput }.getOrNull()
            var disposalQueued = false
            val adopted = synchronized(this) {
                if (desktopSurfaceStopped || desktopSurfaceGeneration != generation || link !== sourceLink || desktopVideoError != null) false
                else {
                    desktopSurfaceCreating = false
                    transcoder = t
                    if (input == null) {
                        disposalQueued = t != null
                        stopDesktopVideo("Не удалось создать Surface энкодера CarLife")
                    }
                    input != null
                }
            }
            if (!adopted) {
                // A failed/null-input codec already queued by stopDesktopVideo is disposed
                // there; a codec created after cancellation has never been published.
                if (!disposalQueued) t?.stop()
                return@execute
            }
            log("DEX video: native ${videoMode.outW}x${videoMode.outH} Surface -> GL -> H.264 CarLife; one encode, generation=$generation", true)
            try {
                listener.onSurfaceAvailable(generation, object : SurfaceVideoInput {
                    override val surface get() = input!!.surface
                    override val width = sourceMode.outW
                    override val height = sourceMode.outH
                    override val density = sourceDensity
                })
            } catch (e: Exception) {
                log("DEX surface source failed: ${e.javaClass.simpleName}", true)
                desktopSurfaceFailed(generation, "Не удалось подключить экран DeX к энкодеру CarLife")
            }
        }
    }

    /** A retired codec may emit a final callback while the next USB session is starting. */
    private inner class DesktopEncoderOutput(private val generation: Long) : TranscodeOutput {
        private inline fun current(block: () -> Unit) = synchronized(this@AaBridgeCore) {
            if (generation == desktopSurfaceGeneration && !desktopSurfaceStopped && desktopVideoError == null) block()
        }
        override fun onEncoderConfig(csd: ByteArray) = current { this@AaBridgeCore.onEncoderConfig(csd) }
        override fun onEncoderFrame(data: ByteArray, key: Boolean) = current { this@AaBridgeCore.onEncoderFrame(data, key) }
        override fun onTranscodeError(msg: String) = current { this@AaBridgeCore.onTranscodeError(msg) }
        override fun onNeedAaKeyFrame() {} // There is no decoder in direct-surface mode.
    }

    private fun resetTranscodeForAa() {
        outputEnabled = false
        outGotIdr = false
        transcoder?.resetDecoder()
    }

    /** AA frame -> decoder. Until the first IDR after START/recreation frames are dropped (the decoder needs an IDR). */
    private fun feedTranscoder(t: VideoTranscoder, b: ByteArray, types: List<Int>, ptsUs: Long) {
        if (!gotIdr) {
            if (5 !in types) {
                drop("P-кадр до IDR (декодер ждёт) nal=$types")
                return
            }
            val payload = if (AnnexB.startsWithSps(b) && 8 in types) b else {
                val cfg = aaConfig
                if (cfg == null) {
                    drop("IDR без SPS/PPS и без CODEC_CONFIG")
                    return
                }
                AnnexB.glue(cfg, b)
            }
            gotIdr = true
            waitSince = 0
            outputEnabled = true
            log("BRIDGE AA IDR -> декодер (${payload.size} Б, nal=${AnnexB.nalTypes(payload)})", true)
            // leaving the placeholder: the encoder starts from its frame and fades it into AA (before feedFrame, so the GL thread arms it before the first frame)
            if (active != Source.AA) link.placeholderSnapshot()?.let { t.startIntro(it) }
            t.feedFrame(payload, ptsUs)
            t.requestSyncFrame()    // the encoder's first frame after the output is enabled is an IDR right away, without waiting up to ~1 s
            return
        }
        t.feedFrame(b, ptsUs)
    }

    @Synchronized
    override fun onEncoderConfig(csd: ByteArray) {
        if (desktopSurfaceEnabled && (desktopSurfaceStopped || desktopVideoError != null)) return
        encCsd = csd
        log("BRIDGE энкодер: SPS+PPS ${csd.size} Б nal=${AnnexB.nalTypes(csd)}", false)
        if (desktopSurfaceEnabled && !AnnexB.nalTypes(csd).containsAll(listOf(7, 8))) {
            stopDesktopVideo("Энкодер CarLife не выдал SPS/PPS")
            return
        }
        if (desktopInputEnabled) for (nal in AnnexB.nals(csd)) {
            if (nal[0].toInt() and 0x1f != 7) continue
            try {
                val info = SpsCrop.parse(nal)
                val matches = info.visibleW == videoMode.outW && info.visibleH == videoMode.outH
                log("DEX geometry stage=carlife-encoder-sps coded=${info.codedW}x${info.codedH} visible=${info.visibleW}x${info.visibleH} " +
                    "expected=${videoMode.outW}x${videoMode.outH} crop=${info.left},${info.right},${info.top},${info.bottom} matches=$matches", true)
                if (!matches) {
                    stopDesktopVideo("Энкодер CarLife выдал ${info.visibleW}×${info.visibleH} вместо ${videoMode.outW}×${videoMode.outH}")
                    return
                }
                if (desktopSurfaceEnabled) desktopSurfaceCsdVerified = true
            } catch (e: Exception) {
                log("DEX geometry stage=carlife-encoder-sps unverified=${e.javaClass.simpleName}", true)
                stopDesktopVideo("Не удалось проверить размер H.264 CarLife")
                return
            }
        }
    }

    /** Encoder frame -> CarLife. The source's first message = SPS+PPS+IDR (SPS/PPS are glued), P before the IDR are dropped. */
    @Synchronized
    override fun onEncoderFrame(data: ByteArray, key: Boolean) {
        if (desktopSurfaceEnabled && (!desktopSurfaceReady || !desktopSurfaceCsdVerified || desktopVideoError != null)) {
            encDropped++
            return
        }
        if (!outputEnabled || !carlifeStarted) {
            encDropped++
            return
        }
        if (desktopSurfaceEnabled) {
            lastAaFrameAt = clockMs()
            aaFrames++
        }
        val types = AnnexB.nalTypes(data)
        val idr = 5 in types
        if (huHonda20772122) {
            when (hondaIdrGuard.decide(data.size, idr)) {
                IdrSizeGuard.Verdict.SEND -> if (hondaIdrGuard.justRecovered) {
                    log("BRIDGE Honda 20772122: IDR ${data.size} Б влез в ${HONDA_20772122_IDR_HARD_LIMIT}, пропущено P-кадров ${hondaIdrGuard.lastDroppedP}", true)
                }
                IdrSizeGuard.Verdict.DROP -> {
                    encDropped++
                    return
                }
                IdrSizeGuard.Verdict.DROP_REQUEST_IDR -> {
                    log("BRIDGE Honda 20772122: IDR ${data.size} Б > ${HONDA_20772122_IDR_HARD_LIMIT}, в ГУ не шлём, запрос нового IDR", true)
                    outGotIdr = false
                    encDropped++
                    link.onEncodedKeyFrame(data.size)     // the frame did not go out, but the bitrate cap must be cut
                    requestIdrOnOverflow()
                    return
                }
            }
        }
        if (!outGotIdr) {
            if (!idr) {
                encDropped++
                return
            }
            val payload = if (AnnexB.startsWithSps(data) && 8 in types) data else {
                val cfg = encCsd
                if (cfg == null) {
                    encDropped++
                    return
                }
                AnnexB.glue(cfg, data)
            }
            val takeover = active != Source.AA
            if (!(if (takeover) link.sendVideoTakeover(payload) else link.sendVideo(payload))) {
                encDropped++
                requestIdrOnOverflow()
                return
            }
            outGotIdr = true
            sent++
            idrSent++
            if (active != Source.AA) {
                active = Source.AA
                log("BRIDGE источник -> ${if (desktopSurfaceEnabled) "DeX Surface" else "AA"} (первый IDR ${payload.size} Б, nal=${AnnexB.nalTypes(payload)})", true)
                link.hidePlaceholder()
            } else {
                log("BRIDGE IDR энкодера -> CarLife ${payload.size} Б nal=${AnnexB.nalTypes(payload)}", true)
            }
            AaState.status = if (desktopSurfaceEnabled) "мост: DeX -> CarLife (${videoMode.outLabel}, одно кодирование)" else "мост: AA -> CarLife (перекодирование)"
            if (desktopSurfaceEnabled && !desktopSurfaceFirstFrame) {
                desktopSurfaceFirstFrame = true
                val generation = desktopSurfaceGeneration
                val listener = desktopSurfaceListener
                desktopSurfaceWorker().execute {
                    val valid = synchronized(this) {
                        generation != 0L && generation == desktopSurfaceGeneration && !desktopSurfaceStopped
                    }
                    if (valid) listener?.onFirstFrame(generation)
                }
            }
            if (huVw20082138 || huMobisNx4c || huHonda20772122) link.onEncodedKeyFrame(payload.size)
            return
        }
        if (!link.sendVideo(data)) {
            // frame not accepted (CarLife queue full): no P frames from now on, everything is dropped above until the next IDR
            outGotIdr = false
            encDropped++
            requestIdrOnOverflow()
            return
        }
        sent++
        if (idr) idrSent++
        AaState.bridgeSent = sent
        if (idr && (huVw20082138 || huMobisNx4c || huHonda20772122)) link.onEncodedKeyFrame(data.size)
    }

    /**
     * FRAME_RATE_CHANGE from the HU. Hyundai CN7 resets its decoder after the reversing camera and sends only this, without START (h1254):
     * the decoder does not take bare IDRs, green for up to 22 s. Once, as on START: the encoder's next IDR goes with SPS/PPS
     * ([onEncoderFrame], the !outGotIdr branch), P before it are dropped. CN7 cannot handle SPS on every IDR - permanent
     * black (h1254test1), so only on the event.
     */
    @Synchronized
    fun onCarlifeFrameRateChange() {
        if (!huHyundaiCn7 || !carlifeStarted) return
        val t = transcoder ?: return
        outGotIdr = false
        t.requestSyncFrame()
        log("BRIDGE ГУ Hyundai CN7: FRAME_RATE_CHANGE, следующий IDR энкодера с SPS/PPS", true)
    }

    /**
     * An encoder IDR after a CarLife queue refusal - no more than once every 1.5 s (IdrThrottle). Otherwise large IDRs (30-160 KB)
     * clog the slow channel themselves. After a refusal we wait for the already requested or the nearest natural IDR (1 s interval).
     */
    private fun requestIdrOnOverflow() {
        val t = transcoder ?: return
        if (!idrThrottle.tryRequest(clockMs())) return
        overflowIdrRequests++
        t.requestSyncFrame()
    }

    /** Encoder bitrate on the fly (adapting to the HU drain). false = no transcoder (passthrough or not created yet). */
    @Synchronized
    fun setEncoderBitrate(bps: Int): Boolean {
        val t = transcoder ?: return false
        t.setBitrate(bps)
        return true
    }

    /** Target transcoder fps on the fly (FRAME_RATE_CHANGE from the HU). false = no transcoder (passthrough or not created yet). */
    @Synchronized
    fun setTargetFps(fps: Int): Boolean {
        val t = transcoder ?: return false
        t.setTargetFps(fps)
        return true
    }

    @Synchronized
    override fun onNeedAaKeyFrame() {
        gotIdr = false
        waitSince = clockMs()
        log("BRIDGE декодер потерял кадр: жду новый IDR от AA", true)
    }

    @Synchronized
    override fun onTranscodeError(msg: String) {
        if (desktopInputEnabled) {
            stopDesktopVideo("Ошибка энкодера CarLife: $msg")
            return
        }
        log("BRIDGE !!!!!! ошибка транскодера: $msg. Откат на passthrough", true)
        stopTranscoderAsync()
        gotIdr = false
        waitSince = clockMs()
    }

    /** Called under the core monitor; block frames before the connector observes the failure. */
    private fun stopDesktopVideo(message: String) {
        if (desktopVideoError != null) return
        desktopVideoError = message
        outputEnabled = false
        gotIdr = false
        stopTranscoderAsync()
        active = Source.PLACEHOLDER
        placeholderText = "DeX: $message"
        link.showPlaceholder(placeholderText)
        log("DEX video stopped: $message; passthrough disabled", true)
    }

    /** The HU asks for a keyframe (VIDEO_ENCODER_RESET etc.). */
    @Synchronized
    fun onCarlifeKeyFrameRequest() {
        val t = transcoder
        if (t != null) {
            t.requestSyncFrame()
        } else if (carlifeStarted) {
            gotIdr = false
            waitSince = clockMs() - KEYFRAME_WAIT_MS
        }
        log("BRIDGE ГУ просит ключевой кадр (${if (t != null) "sync frame энкодера" else "ждём IDR от AA"})", true)
    }

    /** Every 5 s: mode, output fps, transcoder stats; in passthrough - AA idle time (keepalive is not sent). */
    private fun logStats() {
        if (!carlifeStarted) return
        val now = clockMs()
        if (lastStatsAt == 0L) {
            lastStatsAt = now
            lastStatsSent = sent
            lastStatsAaFrames = aaFrames
            return
        }
        if (now - lastStatsAt < 5000) return
        val sec = (now - lastStatsAt) / 1000.0
        val fps = (sent - lastStatsSent) / sec
        val aaFps = (aaFrames - lastStatsAaFrames) / sec
        val t = transcoder
        val idle = if (lastAaFrameAt > 0 && now - lastAaFrameAt > 1000) " простой AA ${(now - lastAaFrameAt) / 1000.0} с" else ""
        val target = if (t != null) "цель ${t.targetFps} fps" else "fps не регулируется"
        val idrReq = overflowIdrRequests - lastStatsIdrRequests
        val ls = link.videoStats()
        val channel = if (ls == null) "" else
            "; канал: ${if (t != null) "энкодер ${t.currentBitrate / 1000} кбит/с, " else ""}слив %.0f КиБ/с, бэклог ${ls.backlogMs} мс, очередь ${ls.queueFrames} кадр/${ls.queueBytes / 1024} КБ, запросов IDR из-за переполнения $idrReq за окно"
                .format(ls.drainBytesPerSec / 1024)
        val summary = if (desktopSurfaceEnabled)
            "BRIDGE видео[Surface, одно кодирование]: выход в CarLife %.1f fps ($target), отброшено энкодер/гейт $encDropped/$dropped".format(fps)
        else
            "BRIDGE видео[${if (t != null) "перекодирование" else "passthrough"}]: AA вход %.1f fps, выход в CarLife %.1f fps ($target), отброшено энкодер/гейт $encDropped/$dropped$idle".format(aaFps, fps)
        log(summary + channel + (if (t != null) "; ${t.statsLine()}" else ""), true)
        lastStatsAt = now
        lastStatsSent = sent
        lastStatsAaFrames = aaFrames
        lastStatsIdrRequests = overflowIdrRequests
    }

    companion object {
        const val DUP_DOWN_MS = 30L

        /** DOWN is a duplicate if the previous DOWN of the same point has not been released yet and came no earlier than [DUP_DOWN_MS] ago. */
        fun isDuplicateDown(held: Pair<Int, Int>?, sinceDownMs: Long, x: Int, y: Int): Boolean =
            held != null && held.first == x && held.second == y && sinceDownMs in 0..DUP_DOWN_MS

        /** CarlifeThemeState.themeModes (SkinDisplayModeManager in CarLife 8.6.7). */
        const val THEME_LIGHT = 0
        const val THEME_DARK = 1
        const val THEME_AUTO = 2

        fun themeName(mode: Int) = when (mode) {
            THEME_LIGHT -> "светлая"; THEME_DARK -> "тёмная"; THEME_AUTO -> "авто"; else -> "?"
        }

        /** How long to reply MUSIC=1 to a burst of MUSIC=1 after our play while MEDIA INIT has not arrived yet. */
        const val HU_RESUME_ANSWER_MS = 3_000L

        /** Desktop: after our pause the player still plays out its tail - "playing again" no earlier than this. */
        const val DESKTOP_RESUME_GUARD_MS = 2_000L

        /** h1049 CN7: after the end of an HFP call wait for MUSIC=1 from the HU (it sent it back by itself after 0.8 s), then send MEDIA ourselves. */
        const val CN7_CALL_HOLD_MS = 5_000L

        /** Desktop: "is the player playing" is a binder call, with MEDIA closed ask no more than once a second. */
        const val DESKTOP_PLAY_CHECK_MS = 1_000L

        /**
         * Mazda CX-5: AA starts music by itself 5-9 s after BT_HFP_CONNECTION. While the HU is on its own source, such a play
         * (in the window after HFP, without input from the HU) does not clear the pause but gets KEYCODE 127 again.
         */
        const val BT_AUTOPLAY_WINDOW_MS = 20_000L
        const val USER_INPUT_WINDOW_MS = 3_000L
        const val HONDA_RESUME_AFTER_STOP_MS = 3_000L      // MUSIC=1 from Honda 20772104 later than an external AA pause - no longer about it
        const val HONDA_RESUME_MIN_INTERVAL_MS = 5_000L    // no more often: if AA stops again, do not fight it every 100 ms
        private const val REPAUSE_MIN_MS = 1_000L

        const val TTS_STOP_DELAY_MS = 1500L
        const val MEDIA_AFTER_TTS_MS = 300L
        const val VOICE_EXIT_DELAY_MS = 500L
        private const val TTS_DIAG_PACKETS = 3
        /**
         * Default TTS silence pre-roll (Auto) on VW 20082120/20082122/20082134 (h222); 16 kHz mono 16 bit, chunks as in Baidu.
         * 400 ms was chosen without measurements (hiss at the start of a prompt on CNS3), the duration is tuned by the [TtsPreroll] setting.
         */
        const val TTS_PREROLL_MS = 400
        /** "Silence before prompt" = Auto for prompts on the VR channel: on all HUs (ADR 0078). */
        const val NAV_VR_PREROLL_MS = 400
        /** h425 (log 24.10 18:34:09): NAVI=1 and TTS_INIT in the same millisecond - the first prompt of the session is silent. 300 ms without measurements. */
        const val TTS_INIT_AFTER_NAVI_MS = 300L
        private const val TTS_BYTES_PER_SEC = 16000 * 2
        private const val TTS_PREROLL_CHUNK = 4096
        /** Auto speech packet size on VW CNS2 Delphi (h425): assistant reply stutter went away at MAX_CHUNK/10; AA delivers speech in 2048 B. */
        private const val VOICE_CHUNK_DELPHI = 1024

        /** Android KEYCODE_SEARCH: launches the voice assistant in AA. */
        const val KEYCODE_SEARCH = 84
        const val VOICE_KEY_DEBOUNCE_MS = 500L
        const val KEYCODE_MEDIA_PLAY = 126
        const val KEYCODE_MEDIA_PAUSE = 127
        const val KEYCODE_MEDIA_PLAY_PAUSE = 85
        const val KEYCODE_CALL = 5
        const val KEYCODE_ENDCALL = 6
        const val HARD_KEY_SEEK_SUB = 0x0F
        const val HARD_KEY_SEEK_ADD = 0x10
        /** VW CNS2 Delphi 20082114: holding forward/back arrives as keycode 0 (a tester, 24.10). */
        const val HARD_KEY_SEEK_HOLD = 0
        /** MEDIA_STOP from the HU; Delphi sends it by itself when it goes to its own call. */
        const val HARD_KEY_MEDIA_STOP = 0x20
        const val HARD_KEY_PHONE_CALL = 0x02
        const val LAUNCH_PHONE_DEBOUNCE_MS = 1000L
        const val GEAR_REVERSE = 5
        /** h672: after leaving R a keyframe right away and once more - when the HU brings CarLife up is unknown. */
        val GEAR_IDR_DELAYS_MS = longArrayOf(0, 500, 1200)

        /**
         * CarLife hard key (HUJ/CommonParams) -> Android KeyEvent.
         * Volume, HOME, MEDIA/RADIO/NAVI and digits are not mapped: the HU handles them itself or there is no counterpart.
         */
        val HARD_KEY_TO_ANDROID: Map<Int, Int> = mapOf(
            0x10 to 87,     // SEEK_ADD -> MEDIA_NEXT
            0x0F to 88,     // SEEK_SUB -> MEDIA_PREVIOUS
            0x1F to 126,    // MEDIA_START -> MEDIA_PLAY
            0x20 to 127,    // MEDIA_STOP -> MEDIA_PAUSE
            0x02 to 5,      // PHONE_CALL -> CALL
            0x03 to 6,      // PHONE_END -> ENDCALL
            0x0E to 4,      // BACK
            0x14 to 23,     // OK -> DPAD_CENTER
            0x15 to 21,     // MOVE_LEFT -> DPAD_LEFT
            0x16 to 22,     // MOVE_RIGHT -> DPAD_RIGHT
            0x17 to 19,     // MOVE_UP -> DPAD_UP
            0x18 to 20,     // MOVE_DOWN -> DPAD_DOWN
            0x21 to KEYCODE_SEARCH, // VR_START -> voice assistant
            0x1E to 3,      // MAIN -> HOME (app panel)
            0x09 to 209,    // MEDIA -> MUSIC (media player)
            0x0B to 65538,  // NAVI -> AA NAVIGATION (code from AA's KEY_BINDING_REQUEST)
        )

        /** Knob rotation (Mazda Commander etc.) -> AA rotary: focus through lists, select - OK (DPAD_CENTER). */
        val HARD_KEY_TO_ROTARY: Map<Int, Int> = mapOf(
            0x06 to 1,      // SELECTOR_NEXT -> clockwise
            0x07 to -1,     // SELECTOR_PREVIOUS -> counterclockwise
        )

        const val TEXT_CONNECTING = "Подключаю Android Auto..."
        const val TEXT_START_SERVER = "Запустите сервер ГУ в Android Auto"
        const val TEXT_WAIT_FRAME = "Android Auto: жду кадр..."
        const val TEXT_AA_LOST = "Android Auto отключился, переподключаю..."
        const val DESAY_MANUFACTURER = "Desay SV Automotive"
        /** STATISTIC_INFO.channel on Toyota with Desay G6SA: RAV4 XA50, bZ4X (h1334), Venza 2. */
        val TOYOTA_DESAY_CHANNELS = setOf("21050015", "21050016", "21050023")
        const val DESAY_G6S_MODEL = "G6S"
        const val DESAY_G6S_CHANNEL = "20622116"          // STATISTIC_INFO.channel on Mazda CX-5; Vezel - 20832125, another Mazda - 21520001
        /** STATISTIC_INFO.channel prefixes on Honda (CarLife 1.1.0, empty HU_INFO, BT "Honda HFT"): 2077xxxx (Civic 11, UR-V), 2083xxxx (Vezel and others). */
        val HONDA_CHANNEL_PREFIXES = listOf("2077", "2083")
        /** Honda: NAVI=1 younger than this and no arrows after it - the 0->1 transition is still fresh, do not re-arm before the first SHOW. */
        const val NAVI_REARM_FRESH_MS = 5000L    // the first TURN_EVENT from AA after a route starts arrives after ~2 s

        fun isHondaChannel(channel: String?) =
            channel != null && channel.length == 8 && HONDA_CHANNEL_PREFIXES.any { channel.startsWith(it) }
        const val HONDA_20772121_CHANNEL = "20772121"     // Honda Civic 11 2023 (China, h295): no workarounds, in tests - "another Honda without the flag"
        const val HONDA_20832125_CHANNEL = "20832125"     // Honda Vezel (the owner's HU)
        const val HONDA_20772104_CHANNEL = "20772104"     // Honda Civic 2021 (China, h588/h629): asks for MUSIC=1 after reverse
        /** Mazda Connect 2 (China, CarLife 1.0, HU_INFO from stubs, h238/h359): VIDEO_DATA of 16163 B went through, at 16518 and 19104 B the HU stopped reading USB. */
        const val MAZDA_20622111_CHANNEL = "20622111"
        const val SEMIDRIVE_X9_CHANNEL = "21580005"
        const val MAZDA_20622111_MAX_VIDEO_PACKET = 15_000
        const val MAZDA_20622111_ART_BYTES = 12_000          // cover in MEDIA_INFO: the whole packet must stay < 15000 B
        const val MAZDA_20622111_CEILING_BPS = 1_500_000  // smaller IDR in case the HU does not glue chunks
        /** Bon-Auto (Mitsubishi Outlander, h1063/h1111): the bottom of the frame is a mess at any resolution, EIO; hypothesis - the HU cannot digest large frames. */
        const val HONDA_20772122_CHANNEL = "20772122"     // Honda XR-V 2022 (h383/h864/h1235): USB reset on an IDR ≥ ~600 KiB
        const val HONDA_20772122_CEILING_BPS = 6_000_000  // at 6 Mbit/s (WARM thermal step) IDR ~440 KiB, no drops
        const val HONDA_20772122_MIN_BPS = 1_500_000      // at 3 Mbit/s the map still gave IDRs of 588-621 KB (4.3.4), see IDR_HARD_LIMIT
        const val HONDA_20772122_IDR_LIMIT = 450_000      // surviving IDRs ≤ 597 KiB, drops after 605-699 KiB
        const val HONDA_20772122_IDR_HARD_LIMIT = 580_000 // larger IDRs are no longer sent to the HU (margin up to ~600 KiB = 614400 B)
        const val HONDA_20772122_I_QP_MIN = 30            // encoder KEY_VIDEO_QP_I_MIN: the IDR does not bloat on a complex picture
        /** The learned Honda cap lives until the process ends: after a reconnect we do not start from 6 Mbit/s again. */
        @Volatile var hondaLearnedCeilingBps = HONDA_20772122_CEILING_BPS
        const val BONAUTO_20362105_CHANNEL = "20362105"
        const val BONAUTO_20362105_CEILING_BPS = 1_000_000
        const val KIA_20032131_CHANNEL = "20032131"       // Kia Seltos 2026 China, QTI sm6150_au madison (h672)
        const val VW_20082120_CHANNEL = "20082120"        // VW, protocol 1.0, versionName="RADIO" (h93)
        const val VW_CNS3_20082122_CHANNEL = "20082122"   // VW CNS3 (Tharu and others): drops USB after ~5.6 s of PAUSE without heartbeat (h222)
        const val VW_CNS3_20082134_CHANNEL = "20082134"   // VW CNS3 Tiguan L Pro: drops CarLife over Wi-Fi after ~5.1-5.7 s of PAUSE (h224)
        const val VW_CNS2_20082114_CHANNEL = "20082114"   // VW CNS2 Delphi (Tharu 2020): drops USB after 6-8 s of PAUSE (h425)
        const val SKODA_CNS3_21290002_CHANNEL = "21290002" // Skoda Octavia Pro CNS3: drops USB after 5-6 s of PAUSE and static AA (h625)
        const val VW_20082138_CHANNEL = "20082138"        // VW ID: HU_INFO manufacturer=model="VW BT 1538" (h196), "VW BT 4370" (ID. UNYX)
        const val VW_BT_1420_MANUFACTURER = "VW BT 1420"  // VW (a tester): HU_INFO manufacturer=model, channel 20082138
        const val VW_20082128_CHANNEL = "20082128"        // VW ID.6 Crozz (24.10.2026): HU_INFO manufacturer=model="VW BT 9491", same IDR limit
        const val VW_20082128_MANUFACTURER = "VW BT 9491"
        /** VW ID HUs with an IDR size limit: BT name (HU_INFO manufacturer) -> firmware channel (STATISTIC_INFO); the pair is required. */
        val VW_ID_IDR_LIMIT_HUS = mapOf(VW_20082128_MANUFACTURER to VW_20082128_CHANNEL)
        const val HYUNDAI_CN7_PRODUCT = "wp_cn7cpe_cn"    // HU_INFO.product Hyundai Elantra CN7 (h218): manufacturer QTI, model "sm6150_au for arm64"
        /** Hyundai Tucson NX4 (Mobis CCNC, h242): HU_INFO board or model = "CCNC", fallback sign - STATISTIC_INFO channel 20022188; not enabled by the Mobis manufacturer alone (other Mobis HUs). */
        const val MOBIS_BOARD = "CCNC"
        const val MOBIS_NX4C_CHANNEL = "20022188"
        const val MOBIS_FPS = 20                          // Baidu MediaFormatUtils: encoder frame-rate 20 for any INIT_DONE
        const val MOBIS_BITRATE = 3_840_000               // Baidu Recorder.getBitRate: width > 1280
        const val PIONEER_MANUFACTURER = "Pioneer"        // HU_INFO Pioneer RM56E8B (Dongfeng DF6, h277): manufacturer="Pioneer" model="RM56E8B"
        const val PIONEER_RM56_MODEL = "RM56E8B"
        const val PIONEER_RM56_CEILING_BPS = 800_000      // 4-5 Mbit/s drop USB within 25-30 s, 2 Mbit/s - 195 s, 800 kbit/s - 1301 s; test1: 1 Mbit/s + 32 kHz music (~1 Mbit/s PCM) drops within 23-140 s
        const val PIONEER_RM56_MAX_FPS = 10
        const val MEDIA_RATE = 48000
        const val MEDIA_RATE_CN7 = 32000
        const val MEDIA_RATE_PIONEER_RM56 = 22050         // h277: 32 kHz music added ~1 Mbit/s on USB, 22.05 kHz half that
        const val KEYFRAME_WAIT_MS = 1500L
        const val SPS_CROP_KICK_MS = 2000L
        const val KEYFRAME_RETRY_MS = 4000L

        const val LAT_STATS_MS = 30_000L

        private const val NEVER = Long.MIN_VALUE / 4
    }
}
