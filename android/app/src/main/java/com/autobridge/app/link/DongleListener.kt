package com.autobridge.app.link

import com.autobridge.app.link.diag.WLog
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * The server side of the "dongle": an Android stick in the head unit's USB accepts AOA and pushes the raw accessory stream
 * ([chan u32 BE][len u32 BE] + inner) over one TCP socket. The stick is the client; it connects to the phone's Wi-Fi gateway (the hotspot).
 * One socket lives at a time: while the previous one is not closed, new ones are refused (closed with a log entry).
 * The ServerSocket lives until [close] so that the stick can connect again after a drop.
 */
class DongleListener(
    private val port: Int = PORT,
    private val bind: InetAddress = InetAddress.getByName("0.0.0.0"),
    /** The accepted socket is already configured. Called from the accept thread; the receiver must close the socket if it refuses. */
    private val onSocket: (Socket) -> Unit,
) {
    private val lock = Object()
    private var server: ServerSocket? = null
    private var current: Socket? = null
    private var closed = false

    /** Open the port and start the accept thread. Port busy: IOException, everything closed. */
    fun open(): DongleListener {
        val s = ServerSocket()
        try {
            s.reuseAddress = true
            s.receiveBufferSize = BUF      // before bind: accepted sockets inherit the receive window
            s.bind(InetSocketAddress(bind, port), 4)
        } catch (e: IOException) {
            s.close()
            WLog.ev(WLog.TCP, "dongle-bind-fail", "port" to port, "err" to e.message)
            throw e
        }
        synchronized(lock) { server = s }
        WLog.ev(WLog.TCP, "dongle-bind", "port" to s.localPort, "addr" to bind.hostAddress)
        Thread({ acceptLoop(s) }, "dongle-accept").apply { isDaemon = true }.start()
        return this
    }

    /** The actual port (0 in tests); -1 before open() and after close(). */
    val boundPort: Int get() = synchronized(lock) { server?.takeIf { !it.isClosed }?.localPort ?: -1 }

    /** Stop accepting. An already accepted socket is left alone: the session owns it. */
    fun close() {
        val s = synchronized(lock) {
            closed = true
            server.also { server = null }
        }
        try {
            s?.close()
        } catch (_: IOException) {
        }
    }

    private fun acceptLoop(s: ServerSocket) {
        while (true) {
            val sock = try {
                s.accept()
            } catch (e: IOException) {
                if (!synchronized(lock) { closed }) WLog.ev(WLog.TCP, "dongle-accept-fail", "err" to e.message)
                return
            }
            val peer = sock.inetAddress?.hostAddress
            if (synchronized(lock) { closed }) {
                try {
                    sock.close()
                } catch (_: IOException) {
                }
                continue
            }
            // There is one dongle. A new connection while the old one lives = the stick rebooted (the head unit cycled USB power),
            // and the old socket is half-open with no FIN coming. The new one wins: close the old one, the session on it ends.
            val old = synchronized(lock) { current?.takeIf { !it.isClosed } }
            if (old != null) {
                WLog.ev(WLog.TCP, "dongle-replace", "old" to old.inetAddress?.hostAddress, "new" to peer)
                try {
                    old.close()
                } catch (_: IOException) {
                }
            }
            try {
                // small kernel buffer: back-pressure shows in the AutoBridge queue instead of hiding in the kernel
                sock.tcpNoDelay = true
                sock.keepAlive = true
                sock.sendBufferSize = BUF
                sock.receiveBufferSize = BUF
            } catch (e: IOException) {
                WLog.ev(WLog.TCP, "dongle-opt-fail", "peer" to peer, "err" to e.message)
            }
            synchronized(lock) { current = sock }
            WLog.ev(WLog.TCP, "dongle-accept", "peer" to peer, "snd" to sock.sendBufferSize, "rcv" to sock.receiveBufferSize)
            try {
                onSocket(sock)
            } catch (e: Exception) {
                WLog.ev(WLog.TCP, "dongle-callback-fail", "err" to e.message)
                try {
                    sock.close()
                } catch (_: IOException) {
                }
            }
        }
    }

    companion object {
        const val PORT = 7250
        private const val BUF = 128 * 1024
    }
}
