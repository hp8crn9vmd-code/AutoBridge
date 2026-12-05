package com.autobridge.emulator.adb

import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * ADB over Wi-Fi: the phone's adbd on TCP (5555 after `adb tcpip 5555`). The same messages and RSA auth as USB, so
 * [AdbSession] runs on it unchanged. Not the Android 11+ wireless-debugging port: that one wants TLS after pairing.
 */
object AdbTcp {
    const val CONNECT_MS = 5_000

    fun open(host: String, port: Int): AdbIo {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(host, port), CONNECT_MS)
            s.tcpNoDelay = true
        } catch (e: Exception) {
            s.close()
            throw e
        }
        return SocketAdbIo(s)
    }

    /** «host» or «host:port» as typed; the port defaults to [defaultPort]. */
    fun split(target: String, defaultPort: Int): Pair<String, Int> {
        val t = target.trim()
        val i = t.lastIndexOf(':')
        if (i > 0 && t.indexOf(':') == i) t.substring(i + 1).toIntOrNull()?.takeIf { it in 1..65535 }?.let { return t.substring(0, i) to it }
        return t to defaultPort
    }

    private class SocketAdbIo(private val s: Socket) : AdbIo {
        private val input = s.getInputStream()
        private val output = s.getOutputStream()

        override fun read(buf: ByteArray, timeoutMs: Int): Int {
            s.soTimeout = maxOf(1, timeoutMs)
            return try {
                input.read(buf)
            } catch (_: SocketTimeoutException) {
                0
            }
        }

        override fun write(b: ByteArray) {
            output.write(b)
            output.flush()
        }

        override fun close() = s.close()
    }
}
