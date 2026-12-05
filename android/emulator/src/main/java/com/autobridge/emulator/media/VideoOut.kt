package com.autobridge.emulator.media

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import com.autobridge.emulator.proto.nalTypes
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * H.264 from the phone onto a Surface. Own thread with a short queue: when the decoder falls behind, frames are dropped
 * up to the next IDR (counted), so the picture never runs late. The decoder starts on the first frame with SPS and
 * restarts when the size changes.
 */
class VideoOut(private val onRendered: () -> Unit, private val onError: (String) -> Unit) {
    private val queue = ArrayBlockingQueue<ByteArray>(QUEUE)
    @Volatile private var surface: Surface? = null
    @Volatile private var width = 1280
    @Volatile private var height = 720
    @Volatile private var running = false
    @Volatile private var reconfigure = false
    private var thread: Thread? = null
    private var codec: MediaCodec? = null
    private var waitIdr = true
    val drops = AtomicLong()
    val rendered = AtomicLong()
    private val recovery = com.autobridge.emulator.proto.DecoderRecovery { android.os.SystemClock.elapsedRealtime() }
    /** Decoder restarts after a damaged frame (the session went on). */
    val decoderResets: Int get() = recovery.resets

    fun start(s: Surface) {
        surface = s
        if (running) {
            reconfigure = true
            return
        }
        running = true
        thread = Thread(::loop, "video-decoder").also { it.start() }
    }

    fun size(w: Int, h: Int) {
        if (w == width && h == height) return
        width = w
        height = h
        reconfigure = true
    }

    /** From the session thread; never blocks. */
    fun frame(data: ByteArray, idr: Boolean) {
        if (!running) return
        if (!queue.offer(data)) {
            queue.clear()
            drops.addAndGet(QUEUE.toLong() + 1)
            waitIdr = true
            if (idr) queue.offer(data)
        }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread?.join(500)
        thread = null
        queue.clear()
        release()
    }

    private fun loop() {
        val info = MediaCodec.BufferInfo()
        try {
            while (running) {
                try {
                    step(info)
                } catch (e: IllegalStateException) {
                    // MediaCodec.CodecException is an IllegalStateException: one bad frame, not a dead stream
                    release()
                    waitIdr = true
                    if (!recovery.onFailure()) throw e
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            onError("مفكك الفيديو: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun step(info: MediaCodec.BufferInfo) {
        val f = queue.poll(50, TimeUnit.MILLISECONDS)
        if (reconfigure) {
            reconfigure = false
            release()
            waitIdr = true
        }
        if (f != null) {
            val nals = nalTypes(f)
            if (waitIdr) {
                if (!nals.contains(7) && !nals.contains(5)) {
                    drops.incrementAndGet()
                    return
                }
                if (codec == null && !nals.contains(7)) {
                    drops.incrementAndGet()
                    return
                }
                waitIdr = false
            }
            val c = codec ?: open() ?: return
            val i = c.dequeueInputBuffer(20_000)
            if (i >= 0) {
                val buf = c.getInputBuffer(i)!!
                buf.clear()
                if (f.size > buf.remaining()) {
                    drops.incrementAndGet()
                    c.queueInputBuffer(i, 0, 0, 0, 0)
                    waitIdr = true
                } else {
                    buf.put(f)
                    c.queueInputBuffer(i, 0, f.size, System.nanoTime() / 1000, 0)
                }
            } else {
                drops.incrementAndGet()
                waitIdr = true
            }
        }
        val c = codec ?: return
        while (true) {
            val o = c.dequeueOutputBuffer(info, 0)
            if (o < 0) break
            c.releaseOutputBuffer(o, true)
            rendered.incrementAndGet()
            onRendered()
        }
    }

    private fun open(): MediaCodec? {
        val s = surface ?: return null
        if (!s.isValid) return null
        val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
        fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
        c.configure(fmt, s, null, 0)
        c.start()
        codec = c
        return c
    }

    private fun release() {
        val c = codec ?: return
        codec = null
        try {
            c.stop()
        } catch (_: Exception) {
        }
        c.release()
    }

    companion object {
        const val QUEUE = 8
    }
}
