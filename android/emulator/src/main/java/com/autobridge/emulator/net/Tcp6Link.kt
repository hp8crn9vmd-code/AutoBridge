package com.autobridge.emulator.net

import com.autobridge.emulator.proto.Ch
import com.autobridge.emulator.proto.Frames
import com.autobridge.emulator.proto.LinkIo
import com.autobridge.emulator.proto.ProtocolError
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * CarLife over Wi-Fi as the car does it: the car is the TCP client of six phone ports, one socket per channel, plain
 * inner messages without the outer header (AutoBridge `MultiSocketTransport`, `pc-headunit --transport tcp6`).
 * [HuEngine] speaks outer frames, so this link adds the outer header to what it reads and strips it from what it writes.
 * Pure Kotlin.
 */
class Tcp6Link private constructor(private val sockets: Map<Int, Socket>, val host: String) : LinkIo {
    private val incoming = LinkedBlockingQueue<ByteArray>()
    @Volatile private var closed = false
    @Volatile private var failure: String? = null
    private var current: ByteArray? = null
    private var currentPos = 0
    private val writeLock = Any()
    private var pendingChan = 0
    private var pendingLen = -1
    private val headerBuf = ByteArray(Frames.OUTER_HEADER)
    private var headerHave = 0
    private val readers = sockets.map { (chan, s) -> Thread({ readLoop(chan, s) }, "tcp6-${Ch.name(chan)}") }

    init {
        readers.forEach { it.isDaemon = true; it.start() }
    }

    override fun read(buf: ByteArray): Int {
        while (true) {
            val c = current
            if (c != null && currentPos < c.size) {
                val n = minOf(buf.size, c.size - currentPos)
                System.arraycopy(c, currentPos, buf, 0, n)
                currentPos += n
                return n
            }
            if (closed) return -1
            failure?.let { throw IOException(it) }
            current = incoming.poll(200, TimeUnit.MILLISECONDS) ?: continue
            currentPos = 0
        }
    }

    /** HuEngine writes the 8-byte outer header, then the inner message: route the inner to its channel's socket. */
    override fun write(b: ByteArray, off: Int, len: Int) {
        synchronized(writeLock) {
            var o = off
            var left = len
            while (left > 0) {
                if (pendingLen < 0) {
                    val n = minOf(left, Frames.OUTER_HEADER - headerHave)
                    System.arraycopy(b, o, headerBuf, headerHave, n)
                    headerHave += n; o += n; left -= n
                    if (headerHave == Frames.OUTER_HEADER) {
                        val bb = ByteBuffer.wrap(headerBuf)
                        pendingChan = bb.int
                        pendingLen = bb.int
                        headerHave = 0
                        if (pendingLen == 0) pendingLen = -1
                    }
                } else {
                    val n = minOf(left, pendingLen)
                    val s = sockets[pendingChan] ?: throw IOException("لا مقبس للقناة ${Ch.name(pendingChan)}")
                    s.getOutputStream().write(b, o, n)
                    o += n; left -= n; pendingLen -= n
                    if (pendingLen == 0) pendingLen = -1
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        sockets.values.forEach { runCatching { it.close() } }
    }

    private fun readLoop(chan: Int, s: Socket) {
        val parser = InnerSplitter(chan)
        val buf = ByteArray(64 * 1024)
        try {
            val input = s.getInputStream()
            while (!closed) {
                val n = input.read(buf)
                if (n < 0) {
                    if (!closed) failure = "أغلق الهاتف قناة ${Ch.name(chan)}"
                    return
                }
                parser.feed(buf, n) { inner -> incoming.add(Frames.outer(chan, inner)) }
            }
        } catch (e: Exception) {
            if (!closed) failure = "قناة ${Ch.name(chan)}: ${e.message}"
        }
    }

    companion object {
        /** Phone ports per channel; connection order is channel order, as the car does it. */
        val PORTS = linkedMapOf(Ch.CMD to 7240, Ch.VIDEO to 8240, Ch.MEDIA to 9240, Ch.TTS to 9241, Ch.VR to 9242, Ch.TOUCH to 9340)
        const val BEACON_PORT = 7999
        const val CONNECT_TIMEOUT_MS = 5000

        fun connect(host: String, ports: Map<Int, Int> = PORTS): Tcp6Link {
            val opened = LinkedHashMap<Int, Socket>()
            try {
                for ((chan, port) in ports) {
                    val s = Socket()
                    s.tcpNoDelay = true
                    s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                    opened[chan] = s
                }
            } catch (e: IOException) {
                opened.values.forEach { runCatching { it.close() } }
                throw IOException("تعذر الاتصال بالهاتف $host: ${e.message}")
            }
            return Tcp6Link(opened, host)
        }

        /** Wait for the phone's UDP beacon (it shares a hotspot and calls out); returns the sender address or null. */
        fun discover(timeoutMs: Int, port: Int = BEACON_PORT): String? = DatagramSocket(null).use { s ->
            s.reuseAddress = true
            s.bind(InetSocketAddress(port))
            s.soTimeout = timeoutMs
            val p = DatagramPacket(ByteArray(512), 512)
            try {
                s.receive(p)
                p.address.hostAddress
            } catch (_: SocketTimeoutException) {
                null
            }
        }
    }
}

/** Splits one channel's byte stream into whole inner messages (8-byte header on CMD/TOUCH, 12 bytes on the others). */
class InnerSplitter(private val chan: Int) {
    private val header = if (Ch.cmdStyle(chan)) 8 else 12
    private var buf = ByteArray(64 * 1024)
    private var len = 0

    fun feed(data: ByteArray, n: Int, sink: (ByteArray) -> Unit) {
        if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n))
        System.arraycopy(data, 0, buf, len, n)
        len += n
        var p = 0
        while (len - p >= header) {
            val bb = ByteBuffer.wrap(buf, p, header)
            val body = if (Ch.cmdStyle(chan)) bb.short.toInt() and 0xFFFF else bb.int
            if (body < 0 || body > MAX_BODY) throw ProtocolError("${Ch.name(chan)}: bad inner length $body")
            if (len - p < header + body) break
            sink(buf.copyOfRange(p, p + header + body))
            p += header + body
        }
        if (p > 0) {
            System.arraycopy(buf, p, buf, 0, len - p)
            len -= p
        }
    }

    companion object {
        const val MAX_BODY = 64 * 1024 * 1024
    }
}
