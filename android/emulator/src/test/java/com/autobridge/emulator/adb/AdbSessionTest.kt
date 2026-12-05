package com.autobridge.emulator.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import javax.crypto.Cipher

class AdbSessionTest {
    private val key = AdbKey.generate()

    /** adbd on a phone: [knows] - the tablet key is already allowed; [allows] - the user taps «Allow». */
    private class FakeAdbd(val key: AdbKey, var knows: Boolean, val allows: Boolean) : AdbIo {
        val out = LinkedBlockingQueue<ByteArray>()
        private var buf = ByteArray(0)
        private val token = ByteArray(20) { it.toByte() }
        var opened: String? = null
        var gotPublicKey: String? = null
        var closed = false
        var closedByUs = false

        init { require(key.pair.public is RSAPublicKey) }

        private fun reply(m: AdbMessage) {
            out.add(m.header())
            if (m.data.isNotEmpty()) out.add(m.data)
        }

        override fun read(buf: ByteArray, timeoutMs: Int): Int {
            val b = out.poll(timeoutMs.toLong().coerceAtMost(50), java.util.concurrent.TimeUnit.MILLISECONDS) ?: return if (closed) -1 else 0
            System.arraycopy(b, 0, buf, 0, b.size)
            return b.size
        }

        override fun write(b: ByteArray) {
            buf += b
            while (buf.size >= 24) {
                val h = AdbMessage.parseHeader(buf)
                if (buf.size < 24 + h[3]) return
                val data = buf.copyOfRange(24, 24 + h[3])
                assertEquals(h[4], AdbMessage.checksum(data))
                buf = buf.copyOfRange(24 + h[3], buf.size)
                handle(AdbMessage(h[0], h[1], h[2], data))
            }
        }

        private fun handle(m: AdbMessage) {
            when (m.command) {
                Adb.CNXN -> reply(AdbMessage(Adb.AUTH, Adb.AUTH_TOKEN, 0, token))
                Adb.AUTH -> when (m.arg0) {
                    Adb.AUTH_SIGNATURE -> {
                        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                        c.init(Cipher.DECRYPT_MODE, key.pair.public)
                        assertArrayEquals(AdbKey.SHA1_PREFIX + token, c.doFinal(m.data))
                        if (knows) connected() else reply(AdbMessage(Adb.AUTH, Adb.AUTH_TOKEN, 0, token))
                    }
                    Adb.AUTH_RSAPUBLICKEY -> {
                        gotPublicKey = String(m.data).trimEnd('\u0000')
                        if (allows) { knows = true; connected() }
                    }
                }
                Adb.OPEN -> {
                    opened = String(m.data).trimEnd('\u0000')
                    reply(AdbMessage(Adb.OKAY, 7, m.arg0))
                    if (opened!!.startsWith("shell:")) {
                        reply(AdbMessage(Adb.WRTE, 7, m.arg0, "Pixel 8\n".toByteArray()))
                        reply(AdbMessage(Adb.WRTE, 7, m.arg0, "14\n".toByteArray()))
                        reply(AdbMessage(Adb.CLSE, 7, m.arg0))
                    } else reply(AdbMessage(Adb.WRTE, 7, m.arg0, "restarting in TCP mode port: 5555\n".toByteArray()))
                }
                Adb.OKAY -> if (opened!!.startsWith("tcpip:")) closed = true      // adbd restarts: the USB link is gone
                Adb.CLSE -> closedByUs = true
            }
        }

        private fun connected() = reply(AdbMessage(Adb.CNXN, Adb.VERSION, 4096, "device::ro.product.model=Phone;\u0000".toByteArray()))
        override fun close() { closed = true }
    }

    @Test
    fun knownKeyEnablesTcpip() {
        val phone = FakeAdbd(key, knows = true, allows = false)
        var asked = false
        val r = AdbSession(phone, key, "emu@tablet") {}.tcpip(5555, askUser = { asked = true })
        assertEquals(AdbSession.Result.Done("restarting in TCP mode port: 5555"), r)
        assertEquals("tcpip:5555", phone.opened)
        assertTrue(!asked)
    }

    @Test
    fun unknownKeyAsksTheUserThenConnects() {
        val phone = FakeAdbd(key, knows = false, allows = true)
        var asked = false
        val r = AdbSession(phone, key, "emu@tablet") {}.tcpip(5555, askUser = { asked = true })
        assertTrue(r is AdbSession.Result.Done)
        assertTrue(asked)
        assertTrue(phone.gotPublicKey!!.endsWith(" emu@tablet"))
    }

    @Test
    fun userDeclines() {
        val phone = FakeAdbd(key, knows = false, allows = false)
        val r = AdbSession(phone, key, "emu@tablet") {}.tcpip(5555, ioWaitMs = 300, authWaitMs = 300)
        assertEquals(AdbSession.Result.Failed("لم يُسمح بالتصحيح لهذا التابلت على الهاتف"), r)
    }

    @Test
    fun shellReturnsTheOutput() {
        val phone = FakeAdbd(key, knows = true, allows = false)
        val r = AdbSession(phone, key, "emu@tablet") {}.shell("getprop ro.product.model; getprop ro.build.version.release")
        assertEquals(AdbSession.Result.Done("Pixel 8\n14"), r)
        assertEquals("shell:getprop ro.product.model; getprop ro.build.version.release", phone.opened)
        assertTrue(phone.closedByUs)
    }

    @Test
    fun commandsAsTypedOnAComputer() {
        assertEquals(Adb.Command.Tcpip(5555), Adb.parse("adb tcpip 5555"))
        assertEquals(Adb.Command.Tcpip(5555), Adb.parse(" tcpip 5555 "))
        assertEquals(Adb.Command.Shell("rm -f /x; CLASSPATH=/a.apk nohup app_process / M token=1 >/x 2>&1 &"),
            Adb.parse("adb shell \"rm -f /x; CLASSPATH=/a.apk nohup app_process / M token=1 >/x 2>&1 &\""))
        assertEquals(Adb.Command.Shell("am start -n a/.B"), Adb.parse("shell am start -n a/.B"))
        assertEquals(Adb.Command.Shell("getprop"), Adb.parse("getprop"))
        assertEquals(Adb.Command.Shell("echo \"a\" \"b\""), Adb.parse("adb shell echo \"a\" \"b\""))
        assertEquals(null, Adb.parse("adb shell"))
        assertEquals(null, Adb.parse("tcpip 99999"))
        assertEquals("10.0.0.2" to 5555, AdbTcp.split("10.0.0.2", 5555))
        assertEquals("10.0.0.2" to 37000, AdbTcp.split("10.0.0.2:37000", 5555))
    }

    @Test
    fun phoneAddressesPreferWifiAndSkipMobileData() {
        val out = """
            1: lo    inet 127.0.0.1/8 scope host lo\       valid_lft forever preferred_lft forever
            12: rmnet_data0    inet 10.71.3.9/30 scope global rmnet_data0\       valid_lft forever
            30: ap0    inet 192.168.43.1/24 brd 192.168.43.255 scope global ap0\       valid_lft forever
            31: wlan0    inet 192.168.1.23/24 brd 192.168.1.255 scope global wlan0\       valid_lft forever
        """.trimIndent()
        assertEquals(listOf("192.168.1.23", "192.168.43.1"), Adb.phoneAddresses(out))
        assertEquals(emptyList<String>(), Adb.phoneAddresses("1: lo    inet 127.0.0.1/8 scope host lo"))
    }

    @Test
    fun androidPublicKeyLayout() {
        val pub = key.pair.public as RSAPublicKey
        val raw = AdbKey.androidPublicKey(pub)
        assertEquals(524, raw.size)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, bb.int)
        val n0inv = bb.int.toLong() and 0xFFFFFFFFL
        var n = BigInteger.ZERO
        val words = LongArray(64) { bb.int.toLong() and 0xFFFFFFFFL }
        for (i in 63 downTo 0) n = n.shiftLeft(32).or(BigInteger.valueOf(words[i]))
        assertEquals(pub.modulus, n)
        // n0inv * n[0] == -1 mod 2^32
        assertEquals(0xFFFFFFFFL, (n0inv * words[0]) and 0xFFFFFFFFL)
        bb.position(4 + 4 + 256 + 256)
        assertEquals(65537, bb.int)
        val text = String(key.publicKeyPayload("x"))
        assertArrayEquals(raw, Base64.getDecoder().decode(text.substringBefore(' ')))
    }
}
