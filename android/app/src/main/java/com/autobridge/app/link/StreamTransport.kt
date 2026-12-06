package com.autobridge.app.link

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.autobridge.app.AppLog
import com.autobridge.app.Ch
import com.autobridge.app.FrameParser
import com.autobridge.app.Hex
import com.autobridge.app.InnerAssembler
import com.autobridge.app.ProtocolDesync
import com.autobridge.app.Wire
import com.autobridge.app.aa.DrainMeter
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * One byte stream with the outer header [chan u32][len u32]: USB AOA and debug TCP.
 * A single writer, the header in a separate write and the body in chunks <= 16384 (Wire.writeSequence), a flush per message.
 * A priority queue ([SendQueue], ADR 0089): control, then audio, then video; FIFO within a channel.
 */
class StreamTransport(
    private val input: InputStream,
    private val output: OutputStream,
    override val caps: TransportCaps,
    override val label: String,
    /** Close the source descriptor (pfd.close); called first in close(), as previously in the session. */
    private val closeFd: () -> Unit = {},
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) : CarTransport {

    private class Out(val chan: Int, val inner: ByteArray)

    private val queue = SendQueue<Out> { it.chan }
    private val watch = WriteWatch()
    private val videoBytes = AtomicLong()
    private val videoFrames = AtomicInteger()
    private val drain = DrainMeter()
    private val parser = FrameParser()
    private val assembler = InnerAssembler()
    private val closed = AtomicBoolean(false)
    /** onClosed once: when the cable is pulled, EIO comes to both reading and writing (ADR 0089). */
    private val notified = AtomicBoolean(false)
    private var reader: Thread? = null
    private var writer: Thread? = null
    @Volatile private var desync = false
    @Volatile private var wholeWrites = false

    override fun setWholeWrites(on: Boolean) {
        wholeWrites = on
    }

    @Volatile private var rx = 0L

    override val rxBytes: Long get() = rx
    override val queuedVideoBytes: Long get() = videoBytes.get()
    override val queuedVideoFrames: Int get() = videoFrames.get()
    override val drainBytesPerSec: Double get() = drain.bytesPerSec
    /** The stream's total queue length (the bridge audio is limited by it, as before). */
    override fun queueSize(chan: Int): Int = queue.size
    override val writeStallMs: Long get() = watch.stallMs(clock())
    override fun takeMaxWriteMs(): Long = watch.takeMaxMs(clock())

    override fun dropQueued(chan: Int, pred: (ByteArray) -> Boolean): Int {
        return queue.removeIf { o -> o.chan == chan && o.chan != Ch.VIDEO && pred(o.inner) }.size
    }

    override fun start(
        sink: (chan: Int, inner: ByteArray) -> Unit,
        onWritten: (chan: Int, inner: ByteArray) -> Unit,
        onClosed: (reason: String) -> Unit,
    ) {
        val once: (String) -> Unit = { reason -> if (!closed.get() && notified.compareAndSet(false, true)) onClosed(reason) }
        writer = Thread({ writeLoop(onWritten, once) }, "cl-writer").also { it.start() }
        reader = Thread({ readLoop(sink, once) }, "cl-reader").also { it.start() }
    }

    override fun send(chan: Int, inner: ByteArray) {
        if (closed.get()) return
        if (chan == Ch.VIDEO) {
            videoBytes.addAndGet(inner.size.toLong())
            videoFrames.incrementAndGet()
        }
        queue.put(Out(chan, inner))
    }

    override fun sendAfterPending(chan: Int, inner: ByteArray) {
        check(!closed.get())
        require(chan == Ch.CMD)
        queue.putAfterPending(Out(chan, inner))
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            closeFd()
        } catch (_: Exception) {
        }
        writer?.interrupt()
        reader?.interrupt()
        try {
            input.close()
        } catch (_: Exception) {
        }
        try {
            output.close()
        } catch (_: Exception) {
        }
    }

    private fun readLoop(sink: (Int, ByteArray) -> Unit, onClosed: (String) -> Unit) {
        val buf = ByteArray(Wire.CHUNK)
        try {
            while (!closed.get()) {
                val n = input.read(buf)
                if (n < 0) {
                    if (!closed.get()) onClosed("EOF чтения (ГУ отключилось)")
                    return
                }
                rx += n
                AppLog.detail("RAW rx read=$n bytes: ${Hex.compact(buf.copyOf(minOf(n, 32)), 32)}")
                if (desync) continue
                try {
                    parser.feed(buf, 0, n) { chan, inner -> assembler.feed(chan, inner, sink) }
                } catch (e: ProtocolDesync) {
                    desync = true
                    AppLog.e("РАССИНХРОН потока: ${e.message}; дальше только сырой дамп")
                    AppLog.detail(Hex.dump(buf.copyOf(n), 256))
                }
            }
        } catch (e: Exception) {
            if (!closed.get()) {
                AppLog.e("ошибка чтения", e)
                onClosed("ошибка чтения: ${e.message}")
            }
        }
    }

    private fun writeLoop(onWritten: (Int, ByteArray) -> Unit, onClosed: (String) -> Unit) {
        try {
            while (!closed.get()) {
                val o = queue.take()
                val video = o.chan == Ch.VIDEO
                if (video) {
                    videoBytes.addAndGet(-o.inner.size.toLong())
                    videoFrames.decrementAndGet()
                }
                // the header in a separate write, the body after it in chunks <= 16384 (spec §1.4); Mobis CCNC - the body in one write, as Baidu
                val t0 = System.nanoTime()
                watch.begin(clock())
                val parts = if (wholeWrites) Wire.writeWhole(o.chan, o.inner) else Wire.writeSequence(o.chan, o.inner)
                for (part in parts) output.write(part)
                output.flush()
                watch.end(clock())
                drain.onWrite(clock(), video, o.inner.size, System.nanoTime() - t0)
                onWritten(o.chan, o.inner)
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (!closed.get()) {
                AppLog.e("ошибка записи", e)
                onClosed("ошибка записи: ${e.message}")
            }
        }
    }

    companion object {
        /** A USB accessory (AOA) or debug TCP opened as a ParcelFileDescriptor. */
        fun fromPfd(pfd: ParcelFileDescriptor, caps: TransportCaps, label: String) = StreamTransport(
            FileInputStream(pfd.fileDescriptor), FileOutputStream(pfd.fileDescriptor), caps, label,
            closeFd = { pfd.close() },
        )
    }
}
