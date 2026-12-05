package com.autobridge.app.aa

import android.content.Context
import android.content.SharedPreferences
import com.autobridge.app.AppLog
import java.util.concurrent.atomic.AtomicLong

/** AA mode settings (a separate prefs file). */
class AaPrefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("aa", Context.MODE_PRIVATE)

    /** AA audio -> CarLife over USB; on by default. */
    var usbAudio: Boolean
        get() = sp.getBoolean("usbAudio", true)
        set(v) = sp.edit().putBoolean("usbAudio", v).apply()

    /** Music sample rate in CarLife (name MusicRate, default Auto). The bridge reads it on every MEDIA INIT. */
    var musicRate: MusicRate
        get() = MusicRate.parse(sp.getString("musicRate", MusicRate.DEFAULT.name))
        set(v) = sp.edit().putString("musicRate", v.name).apply()

    /** Music packet size in CarLife (name MediaChunk, default Auto; experiment, not part of car presets). The bridge reads it on every buffer. */
    var mediaChunk: MediaChunk
        get() = MediaChunk.parse(sp.getString("mediaChunk", MediaChunk.DEFAULT.name))
        set(v) = sp.edit().putString("mediaChunk", v.name).apply()

    /** Speech packet size in CarLife (name VoiceChunk, default Auto; experiment, not part of car presets). The bridge reads it on every packet. */
    var voiceChunk: VoiceChunk
        get() = VoiceChunk.parse(sp.getString("voiceChunk", VoiceChunk.DEFAULT.name))
        set(v) = sp.edit().putString("voiceChunk", v.name).apply()

    /** Silence pre-roll before a TTS prompt (name TtsPreroll, default Auto; experiment, not part of car presets). The bridge reads it on every TTS INIT. */
    var ttsPreroll: TtsPreroll
        get() = TtsPreroll.parse(sp.getString("ttsPreroll", TtsPreroll.DEFAULT.name))
        set(v) = sp.edit().putString("ttsPreroll", v.name).apply()

    /** "Navigator prompts" (name NavChannel VR/TTS/MIX, default TTS, ADR 0071; not part of car presets). */
    var navChannel: NavChannel
        get() = NavChannel.parse(sp.getString("navChannel", NavChannel.DEFAULT.name))
        set(v) = sp.edit().putString("navChannel", v.name).apply()

    /** Touch MOVE decimation (name TouchDecimation, default Off; experiment, not part of car presets). The bridge reads it on every event. */
    var touchDecimation: TouchDecimation
        get() = TouchDecimation.parse(sp.getString("touchDecimation", TouchDecimation.DEFAULT.name))
        set(v) = sp.edit().putString("touchDecimation", v.name).apply()

    /** Repeated DOWN without UP filter (name DupDownFilter, default Auto = Honda only). The session reads it on every touch. */
    var dupDownFilter: DupDownFilter
        get() = DupDownFilter.parse(sp.getString("dupDownFilter", DupDownFilter.DEFAULT.name))
        set(v) = sp.edit().putString("dupDownFilter", v.name).apply()

    /**
     * Bridge mode (key BridgeMode, default Android Auto): the raw saved value, on Android below 13 it
     * may be DESKTOP - the applied mode is given by [BridgeMode.effective]. Read once per connection.
     */
    var bridgeMode: BridgeMode
        get() = if (!BridgeMode.AA_ENABLED) BridgeMode.DESKTOP
            else BridgeMode.parse(sp.getString("bridgeMode", BridgeMode.DEFAULT.key))
        set(v) = sp.edit().putString("bridgeMode", v.key).apply()


    /** Bridge video: passthrough of AA H.264 as is (default since 3.0) or transcoding. */
    var transcode: Boolean
        get() = sp.getBoolean("transcode", false)
        set(v) = sp.edit().putBoolean("transcode", v).apply()

    /**
     * One-time migration to 3.0: direct passthrough and "Auto" frame rate for everyone who updated.
     * Called from MainActivity and BridgeService (the app may have been started by USB), idempotent.
     * The "My car" preset is left alone: it stays a label, the user changes settings themselves.
     */
    fun migrateTo30() {
        if (sp.getBoolean("video30Migrated", false)) return
        sp.edit()
            .putBoolean("transcode", false)
            .putString("fpsSetting", FpsSetting.AUTO.name)
            .putBoolean("video30Migrated", true)
            .apply()
        AppLog.i("миграция 3.0: прямой проброс, частота кадров Авто")
    }

    /** Video resolution (name VideoMode, default 1280×720). Read once per connection. */
    var videoMode: VideoMode
        get() = VideoMode.parse(sp.getString("videoMode", VideoMode.DEFAULT.name))
        set(v) = sp.edit().putString("videoMode", v.name).apply()

    /** Custom resolution (developer section): instead of [videoMode], only with transcoding. Read once per connection. */
    var customRes: Boolean
        get() = sp.getBoolean("customRes", false)
        set(v) = sp.edit().putBoolean("customRes", v).apply()

    var customW: Int
        get() = sp.getInt("customW", DEFAULT_CUSTOM_W)
        set(v) = sp.edit().putInt("customW", v).apply()

    var customH: Int
        get() = sp.getInt("customH", DEFAULT_CUSTOM_H)
        set(v) = sp.edit().putInt("customH", v).apply()

    /** The size the HU asked for in VIDEO_ENCODER_INIT in the last session; 0 = none yet. */
    var lastHuW: Int
        get() = sp.getInt("lastHuW", 0)
        set(v) = sp.edit().putInt("lastHuW", v).apply()

    var lastHuH: Int
        get() = sp.getInt("lastHuH", 0)
        set(v) = sp.edit().putInt("lastHuH", v).apply()

    /** Save the size requested by the HU (zeros and garbage are not written). */
    fun saveHuSize(w: Int, h: Int) {
        if (w > 0 && h > 0) sp.edit().putInt("lastHuW", w).putInt("lastHuH", h).apply()
    }

    /** Resulting video geometry: the custom resolution (if enabled and valid) or [videoMode]. Transcoding is accounted for via effective(). */
    val videoGeometry: VideoGeometry
        get() = CustomVideoMode.resolve(customRes, customW, customH, videoMode)

    /** Frame rate (name FpsSetting, default Auto). Read once per connection. */
    var fpsSetting: FpsSetting
        get() = FpsSetting.parse(sp.getString("fpsSetting", FpsSetting.DEFAULT.name))
        set(v) = sp.edit().putString("fpsSetting", v.name).apply()

    /** The car from the "My car" section (name CarPreset); null = not chosen. The choice itself is only a label, [applyCar] writes the settings. */
    var carPreset: CarPreset?
        get() = CarPreset.parse(sp.getString("carPreset", null))
        set(v) = sp.edit().apply { if (v == null) remove("carPreset") else putString("carPreset", v.name) }.apply()

    /** Current values of the settings that the car choice sets. */
    val carSettings: CarSettings
        get() = CarSettings(transcode, videoMode, fpsSetting, musicRate)

    /** Choose a car and write its recommended settings. */
    fun applyCar(p: CarPreset) {
        val s = p.settings
        sp.edit()
            .putString("carPreset", p.name)
            .putBoolean("transcode", s.transcode)
            .putString("videoMode", s.videoMode.name)
            .remove("aaDensity")      // ADR 0110: AA scale had no effect, the key is cleaned up
            .putString("fpsSetting", s.fps.name)
            .putString("musicRate", s.musicRate.name)
            .apply()
    }

    /** Audio source for the AA microphone: car / phone / auto (HU, phone after 2 s of silence). */
    var micMode: MicMode
        get() = MicMode.parse(sp.getString("micMode", MicMode.AUTO.key))
        set(v) = sp.edit().putString("micMode", v.key).apply()

    /** Send MODULE_STATUS VR=1/0 together with the HU recording request (like Baidu). */
    var micVrStatus: Boolean
        get() = sp.getBoolean("micVrStatus", true)
        set(v) = sp.edit().putBoolean("micVrStatus", v).apply()

    /** Desktop: two-finger volume at the right edge. Always on for Honda Vezel 20832125. */
    var volumeSwipe: Boolean
        get() = sp.getBoolean("volumeSwipe", false)
        set(v) = sp.edit().putBoolean("volumeSwipe", v).apply()

    /** Tell the HU about calls (TelephonyManager -> MODULE_STATUS PHONE + TELE_STATE); off by default. Read on connection. */
    var callsToHu: Boolean
        get() = sp.getBoolean("callsToHu", false)
        set(v) = sp.edit().putBoolean("callsToHu", v).apply()

    /** Track, cover and progress from AA -> MEDIA_INFO / MEDIA_PROGRESS_BAR. Read on connection. */
    var metaMusic: Boolean
        get() = sp.getBoolean("metaMusic", true)
        set(v) = sp.edit().putBoolean("metaMusic", v).apply()

    /** Track cover in MEDIA_INFO at most 16 KB instead of 30 KB (Honda CR-V 2026 cluster, SEMIDRIVE X9, h219/h606). Off by default. Read on connection. */
    var metaArt16k: Boolean
        get() = sp.getBoolean("metaArt16k", false)
        set(v) = sp.edit().putBoolean("metaArt16k", v).apply()

    /** Turn hints from AA -> NAVI_NEXT_TURN_INFO (if the HU subscribed). Read on connection. */
    var metaNavi: Boolean
        get() = sp.getBoolean("metaNavi", true)
        set(v) = sp.edit().putBoolean("metaNavi", v).apply()

    /** Field 6 of NAVI_NEXT_TURN_INFO: bytes icon (as in 8.6.7). */
    var naviIcon: Boolean
        get() = sp.getBoolean("naviIcon", true)
        set(v) = sp.edit().putBoolean("naviIcon", v).apply()

    /** Field 6 of NAVI_NEXT_TURN_INFO: int32 time (as in apollo-DuerOS). */
    var naviTime: Boolean
        get() = sp.getBoolean("naviTime", true)
        set(v) = sp.edit().putBoolean("naviTime", v).apply()

    val naviField6: NaviField6 get() = NaviField6.of(naviIcon, naviTime)

    /** MEDIA_PROGRESS_BAR in seconds instead of ms (if the HU shows progress 1000 times too large). */
    var progressSeconds: Boolean
        get() = sp.getBoolean("progressSeconds", false)
        set(v) = sp.edit().putBoolean("progressSeconds", v).apply()

    /** CarLife video packet time in ms instead of seconds (developer section, off by default). Read on connection. */
    var videoTimeMs: Boolean
        get() = sp.getBoolean("videoTimeMs", false)
        set(v) = sp.edit().putBoolean("videoTimeMs", v).apply()


    /** Equalizer preset (EqPreset.key); bands and preamp are stored separately, the preset is only a label. */
    var eqPreset: EqPreset
        get() = EqPreset.parse(sp.getString("eqPreset", EqPreset.FLAT.key))
        set(v) = sp.edit().putString("eqPreset", v.key).apply()

    /** Bands (CSV, dB) and preamp; writing applies to the bridge immediately via EqLive. */
    var eq: EqSettings
        get() = EqSettings(EqSettings.parseBands(sp.getString("eqBands", null)), sp.getInt("eqPreamp", 0)).normalized()
        set(v) {
            val n = v.normalized()
            sp.edit().putString("eqBands", n.bandsCsv()).putInt("eqPreamp", n.preamp).apply()
            EqLive.settings = n
        }

    /** The last "Custom" values: returning to it after trying presets. */
    var eqCustom: EqSettings
        get() = EqSettings(EqSettings.parseBands(sp.getString("eqCustomBands", null)), sp.getInt("eqCustomPreamp", 0)).normalized()
        set(v) {
            val n = v.normalized()
            sp.edit().putString("eqCustomBands", n.bandsCsv()).putInt("eqCustomPreamp", n.preamp).apply()
        }

    companion object {
        const val DEFAULT_CUSTOM_W = 1920
        const val DEFAULT_CUSTOM_H = 720
    }
}


/** AA mode state for the screen; written by the service, read by the activity (one process). */
object AaState {
    @Volatile var status: String = "не запущено"
    @Volatile var running: Boolean = false
    @Volatile var cert: String = "-"
    val frames = AtomicLong(0)
    @Volatile var bytes: Long = 0
    @Volatile var codecConfigs: Long = 0
    @Volatile var selftest: String = "-"
    @Volatile var bridgeSent: Long = 0
    @Volatile var bridgeDropped: Long = 0
    @Volatile var audioBytes: Long = 0

    /** A settings error that keeps the bridge from starting (e.g. no head unit certificate); null = all fine. */
    @Volatile var setupError: String? = null

    fun reset() {
        frames.set(0)
        bytes = 0
        codecConfigs = 0
        bridgeSent = 0
        bridgeDropped = 0
        audioBytes = 0
    }

    fun summary(): String =
        "AA: $status\nAA cert: $cert  selftest: $selftest\nAA кадров: ${frames.get()} (config $codecConfigs, ${bytes / 1024} КиБ)\nМОСТ: в CarLife отправлено $bridgeSent, отброшено $bridgeDropped, звук ${audioBytes / 1024} КиБ"
}
