package com.autobridge.app.aa

import com.autobridge.app.PbWriter

/** Where audio from AA goes: plain PCM16 LE without AAP headers and timestamp. chan = AAP channel (4 SPEECH, 5 SYSTEM, 6 MEDIA). */
interface AaAudioSink {
    /** The phone opened an audio channel (MEDIA_START). */
    fun onAudioStart(chan: Int)

    fun onAudioData(chan: Int, pcm: ByteArray, ptsUs: Long)

    /** The phone closed an audio channel (MEDIA_STOP). */
    fun onAudioStop(chan: Int)

    /** The phone's VOICE_SESSION_NOTIFICATION (Assistant voice session): status 1 = started, 2 = ended. */
    fun onVoiceSession(status: Int) {}
}

/**
 * CarLife audio (MD -> HU), after the code of Baidu CarLife MD 8.6.7 (re/carlife-8.6.7/sources/com/baidu/carlife/core):
 *  - channels: 3 MEDIA, 4 TTS; 12-byte header [len u32][time u32][type u32] (audio/PCMPackageHead.java:33-65);
 *  - MEDIA: INIT 0x30001 (CommonParams.java:428), STOP 0x30002 (:432), PAUSE 0x30003 (:429), RESUME 0x30004 (:430), DATA 0x30006 (:426);
 *  - TTS: INIT 0x40001 (:538), END/STOP 0x40002 (:537), DATA 0x40003 (:536);
 *  - INIT body: CarlifeMusicInit / CarlifeTTSInit {sampleRate=1, channelConfig=2 (channel count), sampleFormat=3 (bit depth)}
 *    (PCMPackageHead.java:62-92; audio/PCMMediaManager.java:188-211, audio/NaviAudioManager.java:36-57);
 *  - in DATA time = System.currentTimeMillis() & 0xFFFFFFFF (PCMPackageHead.java:49-56), INIT/STOP carry no time.
 */
object CarlifeAudio {
    const val CH_MEDIA = 3
    const val CH_TTS = 4

    const val MEDIA_INIT = 0x00030001
    const val MEDIA_STOP = 0x00030002
    const val MEDIA_PAUSE = 0x00030003
    const val MEDIA_RESUME = 0x00030004
    const val MEDIA_DATA = 0x00030006
    const val TTS_INIT = 0x00040001
    const val TTS_STOP = 0x00040002
    const val TTS_DATA = 0x00040003

    /** VR channel MD->HU: voice assistant reply audio (docs/carlife-protocol.md §7.2), INIT as for MEDIA. */
    const val CH_VR = 5
    const val VR_INIT = 0x00050002
    const val VR_DATA = 0x00050003
    const val VR_STOP = 0x00050004

    /** moduleID in MODULE_STATUS (ModuleStatusManage): 2 NAVI (before TTS), 3 MUSIC (MEDIA playing). */
    const val MODULE_NAVI = 2
    const val MODULE_MUSIC = 3
    const val MODULE_VR = 4

    /** MAX_MUSIC_DATA_SIZE / MAX_TTS_DATA_SIZE (audio/AudioUtil.java:14-15); a multiple of 4, does not split a PCM frame. */
    const val MAX_CHUNK = 10240

    /** AUDIO_TRANSMISSION_MODE = 1 -> audio over Bluetooth (AudioUtil.java:109-112,152-154; FeatureConfigManager.java:254-258). */
    const val AUDIO_MODE_BT = 1

    fun initType(carlifeChan: Int) = if (carlifeChan == CH_MEDIA) MEDIA_INIT else TTS_INIT
    fun stopType(carlifeChan: Int) = if (carlifeChan == CH_MEDIA) MEDIA_STOP else TTS_STOP
    fun dataType(carlifeChan: Int) = if (carlifeChan == CH_MEDIA) MEDIA_DATA else TTS_DATA

    /** peak (max |sample|) and RMS of PCM16 LE: for diagnostics, whether the data is zeros. */
    fun pcm16Stats(pcm: ByteArray): Pair<Int, Double> {
        val n = pcm.size / 2
        if (n == 0) return 0 to 0.0
        var peak = 0
        var sumSq = 0.0
        for (i in 0 until n) {
            val s = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort().toInt()
            val a = if (s < 0) -s else s
            if (a > peak) peak = a
            sumSq += s.toDouble() * s
        }
        return peak to Math.sqrt(sumSq / n)
    }

    fun initBody(sampleRate: Int, channels: Int, bits: Int): ByteArray =
        PbWriter().int32(1, sampleRate).int32(2, channels).int32(3, bits).toByteArray()
}
