package com.autobridge.emulator.adb

import java.io.EOFException
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher

/** One ADB packet: 24-byte little-endian header (command, arg0, arg1, length, checksum, magic) and payload. */
class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray = ByteArray(0)) {
    fun header(): ByteArray = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(command).putInt(arg0).putInt(arg1).putInt(data.size).putInt(checksum(data)).putInt(command.inv())
        .array()

    override fun toString() = "${Adb.name(command)}(${arg0}, ${arg1}, ${data.size} B)"

    companion object {
        const val HEADER = 24

        fun checksum(d: ByteArray): Int = d.sumOf { it.toInt() and 0xFF }

        /** Header fields; throws on a broken magic. */
        fun parseHeader(h: ByteArray): IntArray {
            val bb = ByteBuffer.wrap(h, 0, HEADER).order(ByteOrder.LITTLE_ENDIAN)
            val f = IntArray(6) { bb.int }
            if (f[5] != f[0].inv()) throw IOException("ADB: bad magic for 0x%08x".format(f[0]))
            if (f[3] < 0 || f[3] > Adb.MAX_DATA_IN) throw IOException("ADB: bad length ${f[3]}")
            return f
        }
    }
}

object Adb {
    /** What the user typed, as on a computer: «adb shell "x"», «shell x», «adb tcpip 5555» or a bare command. */
    sealed class Command {
        data class Tcpip(val port: Int) : Command()
        data class Shell(val line: String) : Command()
    }

    /** The command whose output [phoneAddresses] reads. */
    const val ADDRESSES = "ip -4 -o addr show"

    /**
     * The phone's IPv4 addresses that a tablet on Wi-Fi can reach, best first: Wi-Fi (wlan), then its own hotspot
     * (ap/swlan/softap), then others; never loopback or mobile data (rmnet/ccmni/dummy).
     */
    fun phoneAddresses(ipOutput: String): List<String> {
        val found = ArrayList<Pair<Int, String>>()
        for (line in ipOutput.lineSequence()) {
            val m = Regex("""^\d+:\s+(\S+)\s+inet\s+(\d+\.\d+\.\d+\.\d+)/""").find(line.trim()) ?: continue
            val (iface, ip) = m.destructured
            val rank = when {
                iface == "lo" || ip.startsWith("127.") -> continue
                iface.startsWith("rmnet") || iface.startsWith("ccmni") || iface.startsWith("dummy") -> continue
                iface.startsWith("wlan") -> 0
                iface.startsWith("ap") || iface.startsWith("swlan") || iface.startsWith("softap") -> 1
                else -> 2
            }
            found += rank to ip
        }
        return found.sortedBy { it.first }.map { it.second }.distinct()
    }

    fun parse(input: String): Command? {
        var t = input.trim()
        if (t.startsWith("adb ")) t = t.removePrefix("adb ").trim()
        Regex("""^tcpip\s+(\d{1,5})$""").find(t)?.let { m -> return m.groupValues[1].toInt().takeIf { it in 1..65535 }?.let { Command.Tcpip(it) } }
        if (t == "shell" || t.startsWith("shell ")) t = t.removePrefix("shell").trim()
        if (t.length >= 2 && (t[0] == '"' || t[0] == '\'') && t.last() == t[0] && t.indexOf(t[0], 1) == t.length - 1) t = t.substring(1, t.length - 1)
        return if (t.isEmpty()) null else Command.Shell(t)
    }

    const val CNXN = 0x4e584e43
    const val AUTH = 0x48545541
    const val OPEN = 0x4e45504f
    const val OKAY = 0x59414b4f
    const val CLSE = 0x45534c43
    const val WRTE = 0x45545257

    /** Oldest protocol: every device accepts it and checksums are always sent. */
    const val VERSION = 0x01000000
    const val MAX_DATA = 4096
    const val MAX_DATA_IN = 1024 * 1024

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    fun name(c: Int) = when (c) {
        CNXN -> "CNXN"; AUTH -> "AUTH"; OPEN -> "OPEN"; OKAY -> "OKAY"; CLSE -> "CLSE"; WRTE -> "WRTE"; else -> "0x%08x".format(c)
    }
}

/** The tablet's ADB key: signs the phone's token, and the public key the phone shows in «Allow USB debugging?». */
class AdbKey(val pair: KeyPair) {
    /** RSA PKCS#1 v1.5 over the SHA-1 DigestInfo prefix + token, as adb signs (the token stands in for the hash). */
    fun sign(token: ByteArray): ByteArray {
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        c.init(Cipher.ENCRYPT_MODE, pair.private)
        return c.doFinal(SHA1_PREFIX + token)
    }

    /** Android `RSAPublicKey` struct, base64, then " name" and NUL: the payload of AUTH RSAPUBLICKEY. */
    fun publicKeyPayload(name: String): ByteArray =
        (Base64.getEncoder().encodeToString(androidPublicKey(pair.public as RSAPublicKey)) + " $name\u0000").toByteArray(Charsets.UTF_8)

    companion object {
        val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)
        const val WORDS = 64     // 2048-bit modulus in 32-bit words

        fun generate(): AdbKey = AdbKey(KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair())

        /** len, n0inv, n[64], rr[64], exponent - little-endian u32, 524 bytes. */
        fun androidPublicKey(k: RSAPublicKey): ByteArray {
            val n = k.modulus
            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).toLong().toInt()
            val rr = BigInteger.ONE.shiftLeft(WORDS * 32 * 2).mod(n)
            val bb = ByteBuffer.allocate(4 + 4 + WORDS * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(WORDS).putInt(n0inv)
            putWords(bb, n)
            putWords(bb, rr)
            bb.putInt(k.publicExponent.toInt())
            return bb.array()
        }

        private fun putWords(bb: ByteBuffer, v: BigInteger) {
            val mask = BigInteger.valueOf(0xFFFFFFFFL)
            var x = v
            repeat(WORDS) {
                bb.putInt(x.and(mask).toLong().toInt())
                x = x.shiftRight(32)
            }
        }
    }
}

/** Raw transfers to adbd: USB bulk endpoints on the tablet, a pipe in tests. */
interface AdbIo {
    /** One transfer; -1 = gone, 0 = timeout. */
    fun read(buf: ByteArray, timeoutMs: Int): Int
    fun write(b: ByteArray)
    fun close()
}

/**
 * The computer's side of adb over one link (USB bulk or TCP 5555): CNXN, RSA auth (signature first; unknown key - public
 * key, the phone asks «Allow debugging?»), then one service: `tcpip:<port>` or `shell:<command>`. For tcpip adbd answers
 * «restarting in TCP mode port: N» and restarts, so the link drops right after: that is success. Pure Kotlin.
 */
class AdbSession(private val io: AdbIo, private val key: AdbKey, private val name: String, private val log: (String) -> Unit) {
    private val pending = ByteArray(Adb.MAX_DATA_IN + AdbMessage.HEADER)
    private var have = 0
    private val chunk = ByteArray(16 * 1024)
    private var connected = false
    private var nextLocal = 1

    sealed class Result {
        data class Done(val reply: String) : Result()
        data class Failed(val why: String) : Result()
    }

    /** [askUser] runs when the phone needs the user to allow this tablet; [authWaitMs] is how long we wait for that. */
    fun tcpip(port: Int, askUser: () -> Unit = {}, ioWaitMs: Int = 5_000, authWaitMs: Int = 60_000): Result {
        connect(askUser, ioWaitMs, authWaitMs)?.let { return it }
        val text = service("tcpip:$port", ioWaitMs, restarts = true).trim()
        return if (text.contains("restarting", ignoreCase = true) || text.contains("$port")) Result.Done(text)
            else Result.Failed(if (text.isEmpty()) "لا رد من خدمة tcpip" else text)
    }

    /** `adb shell <command>`: the output until adbd closes the stream or stays quiet for [idleMs]. */
    fun shell(command: String, askUser: () -> Unit = {}, ioWaitMs: Int = 5_000, authWaitMs: Int = 60_000, idleMs: Int = 10_000): Result {
        connect(askUser, ioWaitMs, authWaitMs)?.let { return it }
        return Result.Done(service("shell:$command", idleMs, restarts = false).trimEnd())
    }

    /** null = connected; else why not. */
    private fun connect(askUser: () -> Unit, ioWaitMs: Int, authWaitMs: Int): Result? {
        if (connected) return null
        send(AdbMessage(Adb.CNXN, Adb.VERSION, Adb.MAX_DATA, "host::\u0000".toByteArray()))
        var sentSignature = false
        var sentKey = false
        while (true) {
            val m = receive(if (sentKey) authWaitMs else ioWaitMs)
                ?: return Result.Failed(if (sentKey) "لم يُسمح بالتصحيح لهذا التابلت على الهاتف" else "الهاتف لا يرد على ADB")
            when (m.command) {
                Adb.CNXN -> {
                    log("ADB: متصل (${String(m.data).trimEnd('\u0000').take(80)})")
                    connected = true
                    return null
                }
                Adb.AUTH -> if (m.arg0 != Adb.AUTH_TOKEN) return Result.Failed("ADB: AUTH غير متوقع ${m.arg0}")
                    else if (!sentSignature) {
                        sentSignature = true
                        send(AdbMessage(Adb.AUTH, Adb.AUTH_SIGNATURE, 0, key.sign(m.data)))
                    } else if (!sentKey) {
                        sentKey = true
                        log("ADB: الهاتف لا يعرف مفتاح التابلت، اسمح بالتصحيح على الهاتف")
                        send(AdbMessage(Adb.AUTH, Adb.AUTH_RSAPUBLICKEY, 0, key.publicKeyPayload(name)))
                        askUser()
                    } else return Result.Failed("رفض الهاتف مفتاح التابلت")
                else -> log("ADB: تجاهل $m قبل الاتصال")
            }
        }
    }

    /** Opens [service], acks every WRTE, returns what it wrote. [restarts]: a dropped link ends it (adbd restarting). */
    private fun service(service: String, waitMs: Int, restarts: Boolean): String {
        val local = nextLocal++
        send(AdbMessage(Adb.OPEN, local, 0, "$service\u0000".toByteArray()))
        val reply = java.io.ByteArrayOutputStream()
        while (true) {
            val m = try {
                receive(waitMs)
            } catch (e: IOException) {
                if (restarts) null else throw e
            } ?: break
            if (m.arg1 != local && m.command != Adb.CNXN) continue
            when (m.command) {
                Adb.OKAY -> Unit
                Adb.WRTE -> {
                    reply.write(m.data)
                    send(AdbMessage(Adb.OKAY, local, m.arg0))
                }
                Adb.CLSE -> {
                    if (m.arg0 != 0) send(AdbMessage(Adb.CLSE, local, m.arg0))
                    break
                }
                else -> log("ADB: تجاهل $m")
            }
        }
        return String(reply.toByteArray(), Charsets.UTF_8)
    }

    private fun send(m: AdbMessage) {
        io.write(m.header())
        if (m.data.isNotEmpty()) io.write(m.data)
    }

    /** Next whole message, or null on timeout. */
    private fun receive(timeoutMs: Int): AdbMessage? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var header: IntArray? = null
        while (true) {
            if (header == null && have >= AdbMessage.HEADER) header = AdbMessage.parseHeader(pending)
            if (header != null && have >= AdbMessage.HEADER + header[3]) {
                val data = pending.copyOfRange(AdbMessage.HEADER, AdbMessage.HEADER + header[3])
                val used = AdbMessage.HEADER + header[3]
                System.arraycopy(pending, used, pending, 0, have - used)
                have -= used
                return AdbMessage(header[0], header[1], header[2], data)
            }
            val left = (deadline - System.currentTimeMillis()).toInt()
            if (left <= 0) return null
            val n = io.read(chunk, minOf(left, 1000))
            if (n < 0) throw EOFException("انقطع اتصال ADB")
            if (n == 0) continue
            if (have + n > pending.size) throw IOException("ADB: رسالة أكبر من المسموح")
            System.arraycopy(chunk, 0, pending, have, n)
            have += n
        }
    }
}
