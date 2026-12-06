package com.autobridge.app.link

import android.os.Process
import android.os.SystemClock
import com.autobridge.app.AppLog
import com.autobridge.app.Ch
import com.autobridge.app.InnerAssembler
import com.autobridge.app.Msg
import com.autobridge.app.Wire
import com.autobridge.app.aa.DrainMeter
import com.autobridge.app.link.diag.WLog
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Wireless CarLife ports (Baidu MD 8.6.7, CommonParams): the head unit connects to the phone as a TCP client. */
object Tcp6Ports {
    val DEFAULT: Map<Int, Int> = linkedMapOf(
        Ch.CMD to 7240, Ch.VIDEO to 8240, Ch.MEDIA to 9240, Ch.TTS to 9241, Ch.VR to 9242, Ch.TOUCH to 9340,
    )

    /** The Data channel: accepted and ignored, not part of the 6/6 readiness. */
    const val DATA = 9440
}

class BadInnerHeader(msg: String) : IOException(msg)

/**
 * Inner messages from one channel's socket, without an outer header: an 8-byte header (CMD, TOUCH: length u16)
 * or 12 bytes (VIDEO, MEDIA, TTS, VR: length u32), then the body by the declared len (like Baidu's ConnectSocket.readData).
 * No slack by type: a wrong header = a disconnect with a reason (U5 in the plan, decided by H4).
 */
object InnerCodec {
    fun hdrLen(chan: Int) = if (Ch.isCmdStyle(chan)) 8 else 12

    /** The next whole inner; null = a clean EOF at a message boundary. EOFException = a drop mid-message. */
    fun read(chan: Int, din: DataInputStream): ByteArray? {
        val hl = hdrLen(chan)
        val hdr = ByteArray(hl)
        val first = din.read()
        if (first < 0) return null
        hdr[0] = first.toByte()
        din.readFully(hdr, 1, hl - 1)
        val cmd = Ch.isCmdStyle(chan)
        val declared = if (cmd) Wire.u16(hdr, 0) else Wire.u32(hdr, 0)
        val type = Wire.u32(hdr, if (cmd) 4 else 8)
        val limit = if (cmd) InnerAssembler.MAX_CMD_DECLARED else Wire.MAX_RX_LEN
        if (declared !in 0..limit) throw BadInnerHeader("длина $declared вне 0..$limit (тип ${Msg.hex(type)}, заголовок ${hexBytes(hdr)})")
        // VW CNS3 (Tiguan L Pro, h129) sends VIDEO_HEARTBEAT into the CMD socket in a CMD frame: 8 bytes, length 0
        val cmdHb = chan == Ch.CMD && type == Msg.VIDEO_HEARTBEAT && declared == 0
        if (!cmdHb && type ushr 16 != chan) {
            throw BadInnerHeader("тип ${Msg.hex(type)} не канала ${Ch.name(chan)}, длина $declared, заголовок ${hexBytes(hdr)}")
        }
        val inner = ByteArray(hl + declared)
        System.arraycopy(hdr, 0, inner, 0, hl)
        din.readFully(inner, hl, declared)
        if (cmdHb) skipHeartbeatTail(din)
        return inner
    }

    /**
     * A heartbeat in the CMD socket could also come with a 12-byte video header [length u32][type u32][stamp u32]: then after
     * the 8 bytes read, 4 stamp bytes remain. Look ahead only if 12 bytes are already in the buffer (no blocking):
     * the next header with a CMD type 4 bytes later rather than at once means there is a tail; skip it.
     */
    private fun skipHeartbeatTail(din: DataInputStream) {
        if (!din.markSupported() || din.available() < 12) return
        val p = ByteArray(12)
        din.mark(12)
        din.readFully(p)
        din.reset()
        fun cmdType(t: Int) = t ushr 16 == Ch.CMD || t == Msg.VIDEO_HEARTBEAT
        if (!cmdType(Wire.u32(p, 4)) && cmdType(Wire.u32(p, 8))) {
            din.skipBytes(4)
            WLog.ev(WLog.TCP, "hb-cmd-tail", "skipped" to 4)
        }
    }

    private fun hexBytes(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }
}

class LinkSetupException(msg: String) : Exception(msg)

/**
 * The server side of wireless CarLife: listens on the 6 channel ports (+ Data 9440) on one address and waits for the head unit.
 * Accept rules: the first connection per port wins, a repeated one on the same port is closed (Baidu does the opposite,
 * the last one wins); all sockets must come from the address of the first accepted. Listeners live until the transport closes,
 * to refuse extra connections.
 */
class Tcp6Listener(
    private val bind: InetAddress,
    private val ports: Map<Int, Int> = Tcp6Ports.DEFAULT,
    private val dataPort: Int? = Tcp6Ports.DATA,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    /** Whom to let in when bound to 0.0.0.0: branch B lets in only addresses from the subnets the beacon goes to. */
    private val peerOk: (InetAddress) -> Boolean = { true },
) {
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") // java.lang.Object for wait/notifyAll
    private val lock = Object()
    private val servers = LinkedHashMap<Int, ServerSocket>()   // channel -> server; DATA_CHAN = the Data port
    private val accepted = LinkedHashMap<Int, Socket>()
    private var dataSocket: Socket? = null
    private var peer: InetAddress? = null
    private var closed = false

    /** Open all ports. If any of the six failed to open: an exception with the reason, everything already closed. */
    fun open(): Tcp6Listener {
        val all = LinkedHashMap(ports)
        if (dataPort != null) all[DATA_CHAN] = dataPort
        try {
            for ((chan, port) in all) {
                val s = ServerSocket()
                s.reuseAddress = true
                try {
                    s.bind(InetSocketAddress(bind, port), 4)
                } catch (e: IOException) {
                    s.close()
                    WLog.ev(WLog.TCP, "bind-fail", "chan" to chanName(chan), "port" to port, "err" to e.message)
                    if (chan == DATA_CHAN) continue   // we can live without Data
                    throw LinkSetupException("tcp6: порт ${chanName(chan)} $port не открылся: ${e.message}")
                }
                synchronized(lock) { servers[chan] = s }
                WLog.ev(WLog.TCP, "bind", "chan" to chanName(chan), "port" to s.localPort, "addr" to bind.hostAddress)
            }
        } catch (e: Exception) {
            close()
            throw e
        }
        for ((chan, s) in synchronized(lock) { servers.toMap() }) {
            Thread({ acceptLoop(chan, s) }, "tcp6-accept-${chanName(chan)}").apply { isDaemon = true }.start()
        }
        return this
    }

    /** The address of the first accepted peer (after 6/6, the head unit); null before the first connection. */
    val peerAddress: InetAddress? get() = synchronized(lock) { peer }

    /** The channel's actual port (ports are 0 in tests). */
    fun boundPort(chan: Int): Int = synchronized(lock) { servers[chan]?.localPort ?: -1 }

    /** Wait for all 6 sockets. If not: everything closed, an exception with the reason k/6 and the list of missing ones. */
    fun await(timeoutMs: Long, label: String): MultiSocketTransport {
        val start = clock()
        synchronized(lock) {
            while (!closed && accepted.size < ports.size) {
                val left = timeoutMs - (clock() - start)
                if (left <= 0) break
                lock.wait(minOf(left, 250L))
            }
            if (closed) {
                dropAccepted()
                throw LinkSetupException("tcp6: слушатель закрыт до 6/6 (${accepted.size}/${ports.size})")
            }
            if (accepted.size < ports.size) {
                val missing = ports.filterKeys { it !in accepted }.map { (c, p) -> "${Ch.name(c)}($p)" }
                val k = accepted.size
                WLog.ev(WLog.TCP, "timeout", "ready" to "$k/${ports.size}", "waitedMs" to clock() - start, "missing" to missing.joinToString(","))
                dropAccepted()
                closeLocked()
                throw LinkSetupException("tcp6: за ${timeoutMs / 1000} с подключилось $k/${ports.size}, нет ${missing.joinToString(", ")}")
            }
            WLog.ev(WLog.TCP, "ready", "ready" to "${ports.size}/${ports.size}", "peer" to peer?.hostAddress, "ms" to clock() - start)
            return MultiSocketTransport(LinkedHashMap(accepted), ports, "$label, ГУ ${peer?.hostAddress}", { close() }, clock)
        }
    }

    fun close() {
        synchronized(lock) { closeLocked() }
    }

    private fun closeLocked() {
        if (closed) return
        closed = true
        for (s in servers.values) quiet { s.close() }
        // sockets accepted but not handed to the transport are closed here; the transport closes those handed over itself
        dataSocket?.let { quiet { it.close() } }
        lock.notifyAll()
    }

    /** Also close the channel sockets (the bring-up failed). */
    private fun dropAccepted() {
        for (s in accepted.values) quiet { s.close() }
    }

    private fun acceptLoop(chan: Int, server: ServerSocket) {
        while (true) {
            val s = try {
                server.accept()
            } catch (_: IOException) {
                return   // server closed
            }
            onAccept(chan, s)
        }
    }

    private fun onAccept(chan: Int, s: Socket) {
        val addr = s.inetAddress
        val port = s.localPort
        synchronized(lock) {
            val reject = when {
                closed -> "closed"
                chan == DATA_CHAN && dataSocket != null -> "dup"
                chan != DATA_CHAN && accepted.containsKey(chan) -> "dup"
                peer != null && addr != peer -> "peer"
                peer == null && !peerOk(addr) -> "subnet"
                else -> null
            }
            if (reject != null) {
                WLog.ev(WLog.TCP, "reject", "chan" to chanName(chan), "port" to port, "peer" to addr.hostAddress, "why" to reject)
                quiet { s.close() }
                return
            }
            if (peer == null) peer = addr
            setOptions(s)
            if (chan == Ch.VIDEO) {
                // a small send buffer: otherwise the queue hides in the kernel (up to MiB), writes do not block and the drain is not measured,
                // and the over-the-air bitrate policy goes blind (VW log 15.10: drain 6-19 MiB/s, the bitrate never moved)
                s.sendBufferSize = VIDEO_SNDBUF
                WLog.ev(WLog.TCP, "sndbuf", "chan" to "VIDEO", "asked" to VIDEO_SNDBUF, "got" to s.sendBufferSize)
            }
            if (chan == DATA_CHAN) {
                dataSocket = s
                WLog.ev(WLog.TCP, "accept", "chan" to "DATA", "port" to port, "peer" to addr.hostAddress)
                Thread({ drainData(s) }, "tcp6-data").apply { isDaemon = true }.start()
                return
            }
            accepted[chan] = s
            WLog.ev(WLog.TCP, "accept", "chan" to chanName(chan), "port" to port, "peer" to addr.hostAddress, "ready" to "${accepted.size}/${ports.size}")
            if (accepted.size == ports.size) lock.notifyAll()
        }
    }

    /** Baidu's Data channel (9440) is not needed: we drain it so the head unit's receive buffer does not clog. */
    private fun drainData(s: Socket) {
        val buf = ByteArray(4096)
        var total = 0L
        try {
            val inp = s.getInputStream()
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                total += n
            }
        } catch (_: IOException) {
        }
        WLog.ev(WLog.TCP, "data-closed", "rx" to total)
    }

    /** Cancel the bring-up before 6/6 (service stopped): close everything, including accepted sockets. */
    fun abort() {
        synchronized(lock) {
            dropAccepted()
            closeLocked()
        }
    }

    private fun chanName(chan: Int) = if (chan == DATA_CHAN) "DATA" else Ch.name(chan)

    companion object {
        private const val DATA_CHAN = 0

        /** SO_SNDBUF of the video socket (the kernel doubles it): ~250 ms at 4 Mbit/s. */
        const val VIDEO_SNDBUF = 64 * 1024

        fun setOptions(s: Socket) {
            s.tcpNoDelay = true
            s.keepAlive = true
            s.setSoLinger(true, 0)
        }

        internal inline fun quiet(f: () -> Unit) {
            try {
                f()
            } catch (_: Exception) {
            }
        }
    }
}

/**
 * Six TCP sockets in Baidu format: each channel has its own socket, no outer header. A reader and a writer per channel.
 * The head unit may send VIDEO_HEARTBEAT (0x20002, 12 bytes) on the video socket; VW CNS3 sends it into the CMD socket (8 bytes):
 * we read and count it, not passing it to the protocol.
 * A drop of any socket closes all of them (exactly one onClosed with the channel name in the reason).
 */
class MultiSocketTransport internal constructor(
    private val sockets: Map<Int, Socket>,
    private val ports: Map<Int, Int>,
    override val label: String,
    private val closeListener: () -> Unit,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) : CarTransport {

    override val caps = TransportCaps.TCP6

    private val queues = sockets.keys.associateWith { LinkedBlockingQueue<ByteArray>() }
    private val watches = sockets.keys.associateWith { WriteWatch() }
    private val videoBytes = AtomicLong()
    private val videoFrames = AtomicInteger()
    private val drain = DrainMeter()
    private val closed = AtomicBoolean(false)
    private val threads = ArrayList<Thread>()
    private val dispatchLock = Any()
    private val txLock = Any()
    private val rx = AtomicLong()
    private val t0 = clock()
    @Volatile private var onClosedCb: ((String) -> Unit)? = null

    // head-unit heartbeat on the video socket (VW CNS3 sends it into the CMD socket; then hbCmd is counted too)
    @Volatile private var hbCount = 0L
    @Volatile private var hbCmd = 0L
    private var hbFirstMs = 0L
    private var hbLastMs = 0L
    @Volatile private var hbMaxGapMs = 0L

    override val rxBytes: Long get() = rx.get()
    override val queuedVideoBytes: Long get() = videoBytes.get()
    override val queuedVideoFrames: Int get() = videoFrames.get()
    override val drainBytesPerSec: Double get() = drain.bytesPerSec
    override fun queueSize(chan: Int): Int = queues[chan]?.size ?: 0
    override val writeStallMs: Long get() = clock().let { now -> watches.values.maxOfOrNull { it.stallMs(now) } ?: 0 }
    override fun takeMaxWriteMs(): Long = clock().let { now -> watches.values.maxOfOrNull { it.takeMaxMs(now) } ?: 0 }

    override fun dropQueued(chan: Int, pred: (ByteArray) -> Boolean): Int {
        if (chan == Ch.VIDEO) return 0
        var n = 0
        queues[chan]?.removeIf { inner -> pred(inner).also { if (it) n++ } }
        return n
    }

    val heartbeats: Long get() = hbCount

    override fun start(
        sink: (chan: Int, inner: ByteArray) -> Unit,
        onWritten: (chan: Int, inner: ByteArray) -> Unit,
        onClosed: (reason: String) -> Unit,
    ) {
        onClosedCb = onClosed
        for ((chan, s) in sockets) {
            val n = Ch.name(chan)
            threads += Thread({ writeLoop(chan, s, onWritten) }, "cl-w-$n")
            threads += Thread({ readLoop(chan, s, sink) }, "cl-r-$n")
        }
        for (t in threads) t.start()
        WLog.ev(WLog.TCP, "start", "sockets" to sockets.size)
    }

    override fun send(chan: Int, inner: ByteArray) {
        if (closed.get()) return
        val q = queues[chan] ?: return
        if (chan == Ch.VIDEO) {
            videoBytes.addAndGet(inner.size.toLong())
            videoFrames.incrementAndGet()
        }
        q.put(inner)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        WLog.ev(WLog.TCP, "close", "by" to "session", *endStats())
        closeAll()
    }

    private fun fail(chan: Int, why: String) {
        if (!closed.compareAndSet(false, true)) return
        val reason = "tcp6 ${Ch.name(chan)}(${ports[chan]}): $why"
        WLog.ev(WLog.TCP, "close", "by" to "link", "chan" to Ch.name(chan), "why" to why, *endStats())
        closeAll()
        onClosedCb?.invoke(reason)
    }

    private fun endStats(): Array<Pair<String, Any?>> = arrayOf(
        "aliveMs" to clock() - t0, "rx" to rx.get(), "hb" to hbCount, "hbCmd" to hbCmd, "hbMaxGapMs" to hbMaxGapMs,
    )

    private fun closeAll() {
        Tcp6Listener.quiet { closeListener() }
        for (s in sockets.values) Tcp6Listener.quiet { s.close() }
        // do not interrupt our own thread: after fail() the whole CarLifeSession.close() runs on it (video stop, onClosed)
        val me = Thread.currentThread()
        for (t in threads) if (t !== me) t.interrupt()
    }

    private fun readLoop(chan: Int, s: Socket, sink: (Int, ByteArray) -> Unit) {
        try {
            val din = DataInputStream(BufferedInputStream(s.getInputStream(), READ_BUF))
            while (!closed.get()) {
                val inner = InnerCodec.read(chan, din)
                if (inner == null) {
                    fail(chan, "EOF (ГУ закрыла сокет)")
                    return
                }
                rx.addAndGet(inner.size.toLong())
                if ((chan == Ch.VIDEO || chan == Ch.CMD) && Wire.u32(inner, InnerCodec.hdrLen(chan) - 4) == Msg.VIDEO_HEARTBEAT) {
                    onHeartbeat(chan)
                    continue
                }
                synchronized(dispatchLock) { sink(chan, inner) }
            }
        } catch (e: BadInnerHeader) {
            AppLog.e("tcp6 ${Ch.name(chan)}: плохой заголовок inner: ${e.message}")
            fail(chan, "плохой заголовок: ${e.message}")
        } catch (e: EOFException) {
            fail(chan, "обрыв посреди сообщения")
        } catch (e: Exception) {
            if (!closed.get()) fail(chan, "ошибка чтения: ${e.message}")
        }
    }

    private fun onHeartbeat(chan: Int) {
        val now = clock()
        if (chan == Ch.CMD) hbCmd++
        if (hbCount == 0L) {
            hbFirstMs = now
            WLog.ev(WLog.TCP, "hb-first", "afterMs" to now - t0, "chan" to Ch.name(chan))
        } else {
            val gap = now - hbLastMs
            if (gap > hbMaxGapMs) hbMaxGapMs = gap
        }
        hbLastMs = now
        hbCount++
    }

    private fun writeLoop(chan: Int, s: Socket, onWritten: (Int, ByteArray) -> Unit) {
        runCatching {
            Process.setThreadPriority(
                if (chan == Ch.VIDEO) Process.THREAD_PRIORITY_DISPLAY else Process.THREAD_PRIORITY_DEFAULT
            )
        }
        val q = queues.getValue(chan)
        val watch = watches.getValue(chan)
        val video = chan == Ch.VIDEO
        try {
            val out = s.getOutputStream()
            while (!closed.get()) {
                val inner = q.take()
                if (video) {
                    videoBytes.addAndGet(-inner.size.toLong())
                    videoFrames.decrementAndGet()
                }
                val t = System.nanoTime()
                watch.begin(clock())
                out.write(inner)
                out.flush()
                watch.end(clock())
                if (video) drain.onWrite(clock(), true, inner.size, System.nanoTime() - t)
                synchronized(txLock) { onWritten(chan, inner) }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (!closed.get()) fail(chan, "ошибка записи: ${e.message}")
        }
    }

    companion object {
        private const val READ_BUF = 64 * 1024
    }
}

/** For tests and diagnostics: inners from a stream one by one (a wrapper over InnerCodec). */
fun readInners(chan: Int, input: InputStream): List<ByteArray> {
    val din = DataInputStream(input)
    val out = ArrayList<ByteArray>()
    while (true) out += InnerCodec.read(chan, din) ?: return out
}
