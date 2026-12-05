package com.autobridge.app.aa

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import com.autobridge.app.AppLog

/** A real probe: createByCodecName -> configure (Surface input) -> createInputSurface -> start -> stop -> release. */
class MediaCodecEncoderProbe : EncoderProbe {
    override fun encoders(w: Int, h: Int): List<String> {
        val all = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MIME, true) } &&
                    runCatching { MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in info.getCapabilitiesForType(MIME).colorFormats }
                        .getOrDefault(false)
            }
        }.getOrDefault(emptyList())
        // hardware ones first, among them those declaring the size; software ones (c2.android/OMX.google) last
        fun declares(info: MediaCodecInfo) = runCatching {
            info.getCapabilitiesForType(MIME).videoCapabilities?.isSizeSupported(w, h) == true
        }.getOrDefault(false)
        return all.sortedWith(compareBy({ it.isSoftwareOnly }, { !declares(it) })).map { it.name }.distinct()
    }

    override fun works(t: EncoderTry, bitrate: Int): Boolean {
        var codec: MediaCodec? = null
        var surface: android.view.Surface? = null
        return try {
            codec = MediaCodec.createByCodecName(t.encoder)
            val f = MediaFormat.createVideoFormat(MIME, t.w, t.h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, t.fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
            codec.stop()
            true
        } catch (e: Exception) {
            AppLog.i("ENCODER probe ${t.w}x${t.h}@${t.fps} ${t.encoder}: ${e.javaClass.simpleName}", false)
            false
        } finally {
            runCatching { surface?.release() }
            runCatching { codec?.release() }
        }
    }

    private companion object { const val MIME = "video/avc" }
}

/** Ladder memory in SharedPreferences: per key - the attempt that worked and up to 32 failed ones. */
class PrefsEncoderMemory(context: Context) : EncoderMemory {
    private val sp = context.getSharedPreferences("encoder_ladder", Context.MODE_PRIVATE)

    override fun remembered(key: String): EncoderTry? = EncoderTry.decode(sp.getString("ok|$key", null))
    override fun failed(key: String): Set<EncoderTry> =
        (sp.getString("bad|$key", null) ?: "").split(";").mapNotNull { EncoderTry.decode(it) }.toSet()

    override fun remember(key: String, t: EncoderTry) { sp.edit().putString("ok|$key", t.encode()).apply() }

    override fun markFailed(key: String, t: EncoderTry) {
        val list = (failed(key) + t).toList().takeLast(32)
        val e = sp.edit().putString("bad|$key", list.joinToString(";") { it.encode() })
        if (remembered(key) == t) e.remove("ok|$key")
        e.apply()
    }
}
