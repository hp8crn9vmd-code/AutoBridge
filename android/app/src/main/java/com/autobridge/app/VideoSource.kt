package com.autobridge.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.SystemClock
import android.view.Surface

/**
 * The H.264 encoder (Surface input) and the bridge placeholder renderer (text until AA connects).
 * Frames are output in Annex-B with 4-byte start codes; the codec config comes separately (onConfig).
 */
class VideoSource(
    val width: Int,
    val height: Int,
    private val fps: Int,
    private val bitrate: Int,
    private val listener: Listener,
    /** The visible part of the frame (SPS crop, h529): the label is drawn only in it, outside is background. null = the whole frame. */
    private val area: Rect? = null,
    /** An encoder in Baidu format (Mobis CCNC, h242): VBR, level 256, frame repeat 100 ms. */
    private val baidu: Boolean = false,
    /**
     * Desktop: without the h1207 Baseline ladder. The desktop is encoded in the minimal format (High), and the placeholder must
     * give the same SPS: a Hyundai CN7 cannot digest a profile change without START, green for 7–17 s at start (h1254).
     */
    private val matchDesktopSps: Boolean = false,
) {
    interface Listener {
        fun onConfig(csd: ByteArray)
        fun onFrame(data: ByteArray, key: Boolean)
        fun onError(msg: String, t: Throwable?)
    }

    @Volatile var framesRendered = 0L
        private set

    /** Placeholder text: a large label and a live indicator instead of AA video. */
    @Volatile var banner: String? = null

    @Volatile private var running = false
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var drainThread: Thread? = null
    private var renderThread: Thread? = null
    var encoderName: String = "?"
        private set

    private val fill = Paint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }

    @Synchronized
    fun start() {
        if (running) return
        val c = MediaCodec.createEncoderByType(MIME)
        encoderName = c.name
        var s: Surface? = null
        try {
            if (baidu) {
                // Baidu format (h242): with level 256, on refusal without it, then the usual ladder
                var done = false
                for (withLevel in listOf(true, false)) {
                    try {
                        c.configure(formatBaidu(withLevel), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        AppLog.i("заглушка: энкодер в формате Baidu ($width x $height ${fps}fps ${bitrate / 1000}kbps VBR${if (withLevel) ", level 256" else ", без level"})")
                        done = true
                        break
                    } catch (e: Exception) {
                        AppLog.e("configure в формате Baidu (${if (withLevel) "с level 256" else "без level"}) не прошёл", e)
                        c.reset()
                    }
                }
                if (!done) configureFallback(c)
            } else {
                configureFallback(c)
            }
            s = c.createInputSurface()
            c.start()
        } catch (e: Exception) {
            // codec is still null: stop() would return at once, so the hardware encoder is released here
            try {
                s?.release()
            } catch (_: Exception) {
            }
            try {
                c.release()
            } catch (_: Exception) {
            }
            throw e
        }
        surface = s
        codec = c
        running = true
        drainThread = Thread({ drainLoop(c) }, "video-enc-drain").also { it.start() }
        renderThread = Thread({ renderLoop() }, "video-render").also { it.start() }
    }

    private fun configureFallback(c: MediaCodec) {
        try {
            c.configure(format(withExtras = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            return
        } catch (e: Exception) {
            AppLog.e("configure с profile/CBR не прошёл, пробую Baseline без CBR", e)
            c.reset()
        }
        if (matchDesktopSps) {
            AppLog.i("заглушка: Desktop, минимальный формат, как у энкодера рабочего стола (SPS без смены профиля)")
            c.configure(format(withExtras = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            return
        }
        // h1207: without a profile OMX.qcom (OPPO) gives High + CABAC, level 1.0; the Desay 20082133 head unit latches onto this
        // first SPS/PPS and then parses AA's Baseline with it - mush over the whole screen. Hold Baseline to the last.
        for (level in listOf(MediaCodecInfo.CodecProfileLevel.AVCLevel31, 0)) {
            try {
                c.configure(formatBaseline(level), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                AppLog.i("заглушка: энкодер Baseline без CBR${if (level != 0) ", level 3.1" else ", без level"}")
                return
            } catch (e: Exception) {
                AppLog.e("configure Baseline без CBR (${if (level != 0) "level 3.1" else "без level"}) не прошёл", e)
                c.reset()
            }
        }
        AppLog.i("заглушка: Baseline не принят, минимальный формат (профиль на усмотрение энкодера)")
        c.configure(format(withExtras = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    }

    private fun formatBaseline(level: Int): MediaFormat {
        val f = format(withExtras = false)
        f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
        if (level != 0) f.setInteger(MediaFormat.KEY_LEVEL, level)
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        return f
    }

    /** As Baidu MediaFormatUtils :41-60: Baseline, VBR, level 256 (AVCLevel3), I-frame 1 s, frame repeat 100 ms. */
    private fun formatBaidu(withLevel: Boolean): MediaFormat {
        val f = MediaFormat.createVideoFormat(MIME, width, height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
        f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        if (withLevel) f.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel3)
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        return f
    }

    private fun format(withExtras: Boolean): MediaFormat {
        val f = MediaFormat.createVideoFormat(MIME, width, height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        if (withExtras) {
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        return f
    }

    fun requestKeyFrame() {
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (e: Exception) {
            AppLog.e("requestKeyFrame", e)
        }
    }

    /** Bitrate on the fly (air: the bitrate policy drives the placeholder too). false = no codec or the parameter was not accepted. */
    fun setBitrate(bps: Int): Boolean {
        val c = codec ?: return false
        return try {
            c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps) })
            true
        } catch (e: Exception) {
            AppLog.e("битрейт заглушки", e)
            false
        }
    }

    @Synchronized
    fun stop() {
        if (!running && codec == null) return
        running = false
        renderThread?.join(1000)
        drainThread?.join(1000)
        try {
            codec?.stop()
        } catch (_: Exception) {
        }
        try {
            codec?.release()
        } catch (_: Exception) {
        }
        try {
            surface?.release()
        } catch (_: Exception) {
        }
        codec = null
        surface = null
    }

    private fun drainLoop(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (running) {
                val idx = c.dequeueOutputBuffer(info, 50_000)
                when {
                    idx >= 0 -> {
                        val buf = c.getOutputBuffer(idx)
                        if (buf != null && info.size > 0) {
                            val arr = ByteArray(info.size)
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            buf.get(arr)
                            val data = AnnexB.normalize(arr)
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                                listener.onConfig(data)
                            } else {
                                listener.onFrame(data, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                            }
                        }
                        c.releaseOutputBuffer(idx, false)
                    }
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                        AppLog.i("энкодер: формат вывода $encoderName: ${c.outputFormat}", ui = false)
                }
            }
        } catch (e: Exception) {
            if (running) listener.onError("drain энкодера", e)
        }
    }

    private fun renderLoop() {
        val s = surface ?: return
        val frameMs = 1000L / fps
        var next = SystemClock.elapsedRealtime()
        try {
            while (running) {
                // a software Canvas: lockHardwareCanvas on the encoder Surface crashes media.codec on Xiaomi with vndk v30
                // (Redmi 9T/9S, POCO X3 Pro: SIGSEGV in FenceTime::Snapshot::getFlattenedSize, followed by an abort of our process)
                val canvas = s.lockCanvas(null)
                try {
                    draw(canvas)
                } finally {
                    s.unlockCanvasAndPost(canvas)
                }
                framesRendered++
                next += frameMs
                val d = next - SystemClock.elapsedRealtime()
                if (d > 0) Thread.sleep(d) else next = SystemClock.elapsedRealtime()
            }
        } catch (e: Exception) {
            if (running) listener.onError("рендер на Surface энкодера", e)
        }
    }

    /** The current placeholder frame as a Bitmap: the transcoder starts the zoom-dissolve into the AA picture from it. Any thread. */
    fun snapshot(): Bitmap? {
        val msg = banner ?: return null
        val w = area?.width() ?: width
        val h = area?.height() ?: height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawBanner(Canvas(bmp), w, h, msg, framesRendered, Paint(text), Paint(fill))
        return bmp
    }

    private fun drawBanner(c: Canvas, msg: String) {
        val a = area ?: return drawBanner(c, width, height, msg, framesRendered, text, fill)
        c.drawColor(BG)
        c.save()
        c.translate(a.left.toFloat(), a.top.toFloat())
        c.clipRect(0, 0, a.width(), a.height())
        drawBanner(c, a.width(), a.height(), msg, framesRendered, text, fill)
        c.restore()
    }

    private fun drawBanner(c: Canvas, width: Int, height: Int, msg: String, n: Long, text: Paint, fill: Paint) {
        val w = width.toFloat()
        val h = height.toFloat()
        // flat colours: at CBR 4 Mbit/s a weak encoder's gradients come out banded
        c.drawColor(BG)
        // Connection screen = the AutoBridge icon only (no name, no routine «connecting…» captions). A line is drawn only
        // when the driver has to act (unlock the phone, activate, check USB): see [ConnectScreen].
        val note = msg.takeUnless { ConnectScreen.isRoutine(it) }
        val logoY = if (note == null) h * 0.5f else h * 0.4f
        drawLogo(c, w / 2, logoY, minOf(h * 0.44f, w * 0.34f), n / fps.toFloat(), fill)
        if (note == null) return

        text.typeface = Typeface.DEFAULT_BOLD
        text.textAlign = Paint.Align.CENTER
        text.color = STATUS
        text.textSize = h * 0.06f
        val lh = text.textSize * 1.25f
        var y = h * 0.74f
        for (l in wrapBalanced(note, w * 0.88f, text)) {
            c.drawText(l, w / 2, y, text)
            y += lh
        }
    }

    /**
     * Word wrap into the fewest lines, but with lines of roughly equal width:
     * otherwise on 4:3 a long message leaves its last short word alone on the second line.
     */
    private fun wrapBalanced(msg: String, maxW: Float, p: Paint): List<String> {
        val words = msg.split(' ')
        fun greedy(limit: Float): List<String> {
            val lines = ArrayList<String>()
            var cur = ""
            for (word in words) {
                val t = if (cur.isEmpty()) word else "$cur $word"
                if (p.measureText(t) > limit && cur.isNotEmpty()) {
                    lines.add(cur)
                    cur = word
                } else {
                    cur = t
                }
            }
            if (cur.isNotEmpty()) lines.add(cur)
            return lines
        }
        val base = greedy(maxW)
        if (base.size < 2) return base
        // narrow the limit while the line count does not grow: the last line picks up words from the previous ones
        var best = base
        var limit = p.measureText(msg) / base.size
        while (limit < maxW) {
            val l = greedy(limit)
            if (l.size == base.size) {
                best = l
                break
            }
            limit += maxW * 0.02f
        }
        return best
    }

    /**
     * The icon glyph (ic_launcher_foreground.xml, 48×48): a bridge. A light dot runs along the arch,
     * every [PULSE_S] a light-blue ring spreads from the logo.
     * The state depends only on t: snapshot() from any thread draws the same frame.
     */
    private fun drawLogo(c: Canvas, cx: Float, cy: Float, size: Float, t: Float, p: Paint) {
        val s = size / 48f
        c.save()
        c.translate(cx - 24f * s, cy - 24f * s)
        c.scale(s, s)

        // the wave: a ring from the bridge centre outwards, fading by the end of the cycle
        val r = (t % PULSE_S) / PULSE_S
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f
        p.color = ACCENT
        p.alpha = ((1 - r) * 110).toInt()
        c.drawCircle(24f, 24f, 15f + r * 9f, p)
        p.alpha = 255

        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.color = ACCENT
        p.strokeWidth = 3.4f
        c.drawPath(ARCH, p)
        p.color = Color.WHITE
        p.strokeWidth = 3.2f
        c.drawLine(5f, 31f, 43f, 31f, p)
        c.drawLine(11f, 31f, 11f, 39f, p)
        c.drawLine(37f, 31f, 37f, 39f, p)
        p.strokeWidth = 2f
        c.drawLine(16f, 21f, 16f, 31f, p)
        c.drawLine(24f, 17.5f, 24f, 31f, p)
        c.drawLine(32f, 21f, 32f, 31f, p)
        p.color = ACCENT
        c.drawLine(17f, 36f, 21f, 36f, p)
        c.drawLine(27f, 36f, 31f, 36f, p)

        // a dot running along the arch (quadratic Bézier 8,31 -> 24,4 -> 40,31)
        val k = (t % PULSE_S) / PULSE_S
        val u = 1 - k
        val px = u * u * 8f + 2 * u * k * 24f + k * k * 40f
        val py = u * u * 31f + 2 * u * k * 4f + k * k * 31f
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        c.drawCircle(px, py, 2.2f, p)

        c.restore()
        p.strokeCap = Paint.Cap.BUTT
        p.style = Paint.Style.FILL
    }

    private fun draw(c: Canvas) {
        drawBanner(c, banner ?: "")
    }

    companion object {
        const val MIME = "video/avc"

        private val BG = Color.rgb(0x0F, 0x2A, 0x4A) // the icon background
        private val ACCENT = Color.rgb(0x38, 0xBD, 0xF8)
        private val STATUS = Color.rgb(0xB8, 0xC4, 0xCC)

        /** The cycle of the pulse and the dot's run along the arch, seconds. */
        private const val PULSE_S = 2.2f

        private val ARCH = Path().apply { moveTo(8f, 31f); quadTo(24f, 4f, 40f, 31f) }
    }
}
