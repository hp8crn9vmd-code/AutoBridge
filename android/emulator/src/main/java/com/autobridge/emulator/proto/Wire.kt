package com.autobridge.emulator.proto

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * CarLife 2.0 on the head-unit side: channels, message codes, inner/outer framing and protobuf by hand.
 * Ported from pc-headunit/carlife_hu.py (the reference used in CI); byte-for-byte the same messages.
 * Pure Kotlin: no Android, tested on the JVM.
 */
object Ch {
    const val CMD = 1
    const val VIDEO = 2
    const val MEDIA = 3
    const val TTS = 4
    const val VR = 5
    const val TOUCH = 6

    fun name(c: Int) = when (c) {
        CMD -> "CMD"; VIDEO -> "VIDEO"; MEDIA -> "MEDIA"; TTS -> "TTS"; VR -> "VR"; TOUCH -> "TOUCH"; else -> "CH$c"
    }

    /** CMD and TOUCH use the 8-byte inner header, the others 12 bytes. */
    fun cmdStyle(c: Int) = c == CMD || c == TOUCH
}

object Msg {
    const val HU_PROTOCOL_VERSION = 0x00018001
    const val PROTOCOL_VERSION_MATCH_STATUS = 0x00010002
    const val HU_INFO = 0x00018003
    const val MD_INFO = 0x00010004
    const val VIDEO_ENCODER_INIT = 0x00018007
    const val VIDEO_ENCODER_INIT_DONE = 0x00010008
    const val VIDEO_ENCODER_START = 0x00018009
    const val VIDEO_ENCODER_PAUSE = 0x0001800A
    const val SCREEN_ON = 0x00010018
    const val FOREGROUND = 0x0001001B
    const val BACKGROUND = 0x0001001C
    const val GO_TO_DESKTOP = 0x00010021
    const val MIC_RECORD_WAKEUP_START = 0x00010022
    const val MIC_RECORD_END = 0x00010023
    const val MIC_RECORD_RECOG_START = 0x00010024
    const val MODULE_STATUS = 0x00010026
    const val STATISTIC_INFO = 0x00018027
    const val MODULE_CONTROL = 0x00018028
    const val NAVI_NEXT_TURN_INFO = 0x00010030
    const val MEDIA_INFO = 0x00010035
    const val MEDIA_PROGRESS_BAR = 0x00010036
    const val HU_AUTHEN_REQUEST = 0x00018048
    const val MD_AUTHEN_RESPONSE = 0x00010049
    const val HU_AUTHEN_RESULT = 0x0001804A
    const val MD_AUTHEN_RESULT = 0x0001004B
    const val HU_1804C = 0x0001804C
    const val MD_FEATURE_CONFIG_REQUEST = 0x00010051
    const val HU_FEATURE_CONFIG_RESPONSE = 0x00018052
    /** The phone asks to encrypt (FT does on CONTENT_ENCRYPTION=1 or no VIDEO_ENCODER_INIT); unanswered = plaintext. */
    const val MD_RSA_PUBLIC_KEY_REQUEST = 0x0001006A
    const val HU_RSA_PUBLIC_KEY_RESPONSE = 0x0001806B
    const val MD_AES_KEY_SEND_REQUEST = 0x0001006C
    const val HU_AES_REC_RESPONSE = 0x0001806D
    const val MD_ENCRYPT_READY = 0x0001006E
    const val MD_EXIT = 0x00010059
    const val CAR_DATA_SUBSCRIBE = 0x00010031
    const val CARLIFE_DATA_SUBSCRIBE = 0x00018043
    const val CARLIFE_DATA_SUBSCRIBE_DONE = 0x00010044
    const val CARLIFE_DATA_SUBSCRIBE_START = 0x00018045
    const val CARLIFE_DATA_SUBSCRIBE_STOP = 0x00018046

    const val VIDEO_DATA = 0x00020001
    const val VIDEO_HEARTBEAT = 0x00020002

    const val MEDIA_INIT = 0x00030001
    const val MEDIA_STOP = 0x00030002
    const val MEDIA_PAUSE = 0x00030003
    const val MEDIA_DATA = 0x00030006
    const val TTS_INIT = 0x00040001
    const val TTS_STOP = 0x00040002
    const val TTS_DATA = 0x00040003
    const val VR_INIT = 0x00050002
    const val VR_DATA = 0x00050003
    const val VR_STOP = 0x00050004
    /** HU -> MD on VR: PCM16 mono 16 kHz from the car microphone (Baidu MSG_VR_DATA = 360449). */
    const val VR_MIC_DATA = 0x00058001

    const val TOUCH_ACTION = 0x00068001
    const val TOUCH_CAR_HARD_KEY_CODE = 0x00068008

    private val names = mapOf(
        HU_PROTOCOL_VERSION to "HU_PROTOCOL_VERSION", PROTOCOL_VERSION_MATCH_STATUS to "PROTOCOL_VERSION_MATCH_STATUS",
        HU_INFO to "HU_INFO", MD_INFO to "MD_INFO", VIDEO_ENCODER_INIT to "VIDEO_ENCODER_INIT",
        VIDEO_ENCODER_INIT_DONE to "VIDEO_ENCODER_INIT_DONE", VIDEO_ENCODER_START to "VIDEO_ENCODER_START",
        VIDEO_ENCODER_PAUSE to "VIDEO_ENCODER_PAUSE", SCREEN_ON to "SCREEN_ON", FOREGROUND to "FOREGROUND",
        BACKGROUND to "BACKGROUND", GO_TO_DESKTOP to "GO_TO_DESKTOP", MIC_RECORD_WAKEUP_START to "MIC_RECORD_WAKEUP_START",
        MIC_RECORD_END to "MIC_RECORD_END", MIC_RECORD_RECOG_START to "MIC_RECORD_RECOG_START", MODULE_STATUS to "MODULE_STATUS",
        STATISTIC_INFO to "STATISTIC_INFO", MODULE_CONTROL to "MODULE_CONTROL", NAVI_NEXT_TURN_INFO to "NAVI_NEXT_TURN_INFO",
        MEDIA_INFO to "MEDIA_INFO", MEDIA_PROGRESS_BAR to "MEDIA_PROGRESS_BAR", HU_AUTHEN_REQUEST to "HU_AUTHEN_REQUEST",
        MD_AUTHEN_RESPONSE to "MD_AUTHEN_RESPONSE", HU_AUTHEN_RESULT to "HU_AUTHEN_RESULT", MD_AUTHEN_RESULT to "MD_AUTHEN_RESULT",
        HU_1804C to "HU_1804C", MD_FEATURE_CONFIG_REQUEST to "MD_FEATURE_CONFIG_REQUEST",
        HU_FEATURE_CONFIG_RESPONSE to "HU_FEATURE_CONFIG_RESPONSE", MD_RSA_PUBLIC_KEY_REQUEST to "MD_RSA_PUBLIC_KEY_REQUEST",
        HU_RSA_PUBLIC_KEY_RESPONSE to "HU_RSA_PUBLIC_KEY_RESPONSE", MD_AES_KEY_SEND_REQUEST to "MD_AES_KEY_SEND_REQUEST",
        HU_AES_REC_RESPONSE to "HU_AES_REC_RESPONSE", MD_ENCRYPT_READY to "MD_ENCRYPT_READY", MD_EXIT to "MD_EXIT", VIDEO_DATA to "VIDEO_DATA",
        VIDEO_HEARTBEAT to "VIDEO_HEARTBEAT", MEDIA_INIT to "MEDIA_INIT", MEDIA_STOP to "MEDIA_STOP", MEDIA_PAUSE to "MEDIA_PAUSE",
        MEDIA_DATA to "MEDIA_DATA", TTS_INIT to "TTS_INIT", TTS_STOP to "TTS_STOP", TTS_DATA to "TTS_DATA", VR_INIT to "VR_INIT",
        VR_DATA to "VR_DATA", VR_STOP to "VR_STOP", VR_MIC_DATA to "VR_MIC_DATA", TOUCH_ACTION to "TOUCH_ACTION",
        TOUCH_CAR_HARD_KEY_CODE to "TOUCH_CAR_HARD_KEY_CODE", CAR_DATA_SUBSCRIBE to "CAR_DATA_SUBSCRIBE",
        CARLIFE_DATA_SUBSCRIBE to "CARLIFE_DATA_SUBSCRIBE", CARLIFE_DATA_SUBSCRIBE_DONE to "CARLIFE_DATA_SUBSCRIBE_DONE",
        CARLIFE_DATA_SUBSCRIBE_START to "CARLIFE_DATA_SUBSCRIBE_START", CARLIFE_DATA_SUBSCRIBE_STOP to "CARLIFE_DATA_SUBSCRIBE_STOP",
    )

    fun name(t: Int): String = names[t] ?: "0x%08X".format(t)
}

/** Steering-wheel keys (Baidu CommonParams), the ones the emulator offers. */
object HardKey {
    const val HOME = 0x01
    const val PHONE_CALL = 0x02
    const val PHONE_END = 0x03
    const val BACK = 0x0E
    const val SEEK_SUB = 0x0F
    const val SEEK_ADD = 0x10
    const val MEDIA_START = 0x1F
    const val MEDIA_STOP = 0x20
    const val VR_START = 0x21
}

class ProtocolError(message: String) : Exception(message)

/** Protobuf writer/reader for the few message shapes CarLife uses (varint and length-delimited fields). */
object Pb {
    fun varint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if (v and 0x7FL.inv() == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    fun int(field: Int, v: Int): ByteArray = ByteArrayOutputStream().also {
        varint(it, (field shl 3).toLong()); varint(it, v.toLong())   // negative int32 = 10 bytes, as protoc
    }.toByteArray()

    fun bytes(field: Int, b: ByteArray): ByteArray = ByteArrayOutputStream().also {
        varint(it, ((field shl 3) or 2).toLong()); varint(it, b.size.toLong()); it.write(b)
    }.toByteArray()

    fun str(field: Int, s: String): ByteArray = bytes(field, s.toByteArray(Charsets.UTF_8))

    fun join(vararg parts: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> parts.forEach { o.write(it) } }.toByteArray()

    /** Parsed fields: number -> list of values (Long for varint, ByteArray for length-delimited). */
    class Fields(private val m: Map<Int, List<Any>>) {
        fun int(n: Int): Int? = (m[n]?.firstOrNull { it is Long } as Long?)?.toInt()
        fun bytes(n: Int): ByteArray? = m[n]?.firstOrNull { it is ByteArray } as ByteArray?
        fun str(n: Int): String? = bytes(n)?.toString(Charsets.UTF_8)
        fun all(n: Int): List<Any> = m[n] ?: emptyList()
        val numbers: Set<Int> get() = m.keys
    }

    /** null when the bytes are not protobuf. */
    fun parse(b: ByteArray): Fields? {
        val m = LinkedHashMap<Int, MutableList<Any>>()
        var p = 0
        fun rd(): Long? {
            var r = 0L
            var shift = 0
            while (p < b.size && shift < 70) {
                val x = b[p++].toInt() and 0xFF
                r = r or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
            }
            return null
        }
        while (p < b.size) {
            val tag = rd() ?: return null
            val wire = (tag and 7).toInt()
            val field = (tag ushr 3).toInt()
            if (field <= 0) return null
            when (wire) {
                0 -> m.getOrPut(field) { ArrayList() } += rd() ?: return null
                2 -> {
                    val n = rd() ?: return null
                    if (n < 0 || p + n > b.size) return null
                    m.getOrPut(field) { ArrayList() } += b.copyOfRange(p, p + n.toInt())
                    p += n.toInt()
                }
                1 -> { if (p + 8 > b.size) return null; p += 8 }
                5 -> { if (p + 4 > b.size) return null; p += 4 }
                else -> return null
            }
        }
        return Fields(m)
    }

    /** Short text for the log: f1=4 f2='x' ... */
    fun render(body: ByteArray, limit: Int = 160): String {
        if (body.isEmpty()) return "{}"
        val s = fields(body, 0) ?: return "<${body.size} B>"
        return "{" + (if (s.length <= limit) s else s.take(limit) + "...") + "}"
    }

    /** Nested messages (MODULE_STATUS items, feature config) are shown as {..}, up to two levels. */
    private fun fields(body: ByteArray, depth: Int): String? {
        val f = parse(body) ?: return null
        return f.numbers.joinToString(" ") { n ->
            f.all(n).joinToString(" ") { v ->
                when (v) {
                    is Long -> "f$n=$v"
                    is ByteArray -> {
                        val t = v.toString(Charsets.UTF_8)
                        val printable = v.isNotEmpty() && t.all { c -> !c.isISOControl() && c != '\uFFFD' }
                        val nested = if (!printable && depth < 2 && v.isNotEmpty()) fields(v, depth + 1) else null
                        when {
                            printable && v.size < 120 -> "f$n='$t'"
                            nested != null -> "f$n={$nested}"
                            else -> "f$n=<${v.size}B>"
                        }
                    }
                    else -> "f$n=?"
                }
            }
        }
    }
}

/** Phone modules in MODULE_STATUS (Baidu ModuleStatusManage). */
object Module {
    fun name(id: Int) = when (id) {
        1 -> "PHONE"; 2 -> "NAVI"; 3 -> "MUSIC"; 4 -> "VR"; 5 -> "CONNECT"; 6 -> "MIC"; else -> "M$id"
    }

    /** CarlifeModuleStatusList {1: count, 2: {1: moduleID, 2: statusID}...} -> moduleID to statusID. */
    fun parseList(body: ByteArray): List<Pair<Int, Int>> {
        val f = Pb.parse(body) ?: return emptyList()
        return f.all(2).mapNotNull { (it as? ByteArray)?.let { b -> Pb.parse(b) }?.let { m -> (m.int(1) ?: return@let null) to (m.int(2) ?: 0) } }
    }

    /** CARLIFE_DATA_SUBSCRIBE / START / STOP body: {1: count, 2: {1: moduleID}...}; 0 navigation, 1 assistant guide, 2 music. */
    fun subscribeList(ids: List<Int>): ByteArray =
        Pb.join(Pb.int(1, ids.size), *ids.map { Pb.bytes(2, Pb.int(1, it)) }.toTypedArray())

    /** DONE: {1: count, 2: {1: moduleID, 2: supportFlag}...} -> supported ids. */
    fun subscribeSupported(body: ByteArray): List<Int> {
        val f = Pb.parse(body) ?: return emptyList()
        return f.all(2).mapNotNull { (it as? ByteArray)?.let { b -> Pb.parse(b) } }.filter { (it.int(2) ?: 0) != 0 }.mapNotNull { it.int(1) }
    }

    fun subscribeName(id: Int) = when (id) { 0 -> "navigation"; 1 -> "assistant"; 2 -> "music"; else -> "#$id" }
}

/** One CarLife message after the inner header. */
class Message(val chan: Int, val type: Int, val body: ByteArray, val time: Int = 0, val truncated: Boolean = false)

object Frames {
    const val OUTER_HEADER = 8
    const val MAX_OUTER = 16 * 1024 * 1024

    /** CMD/TOUCH: len u16, reserved u16, type u32. */
    fun cmdInner(type: Int, body: ByteArray = ByteArray(0)): ByteArray {
        if (body.size > 0xFFFF) throw ProtocolError("CMD body too long: ${body.size}")
        return ByteBuffer.allocate(8 + body.size).putShort(body.size.toShort()).putShort(0).putInt(type).put(body).array()
    }

    /** VIDEO/MEDIA/TTS/VR: len u32, time u32, type u32. */
    fun dataInner(type: Int, body: ByteArray = ByteArray(0), time: Int = 0): ByteArray =
        ByteBuffer.allocate(12 + body.size).putInt(body.size).putInt(time).putInt(type).put(body).array()

    fun inner(chan: Int, type: Int, body: ByteArray, time: Int = 0): ByteArray =
        if (Ch.cmdStyle(chan)) cmdInner(type, body) else dataInner(type, body, time)

    fun outerHeader(chan: Int, innerLen: Int): ByteArray = ByteBuffer.allocate(8).putInt(chan).putInt(innerLen).array()

    fun outer(chan: Int, inner: ByteArray): ByteArray = outerHeader(chan, inner.size) + inner

    /** Parse an inner message; null when the header is incomplete. */
    fun parseInner(chan: Int, inner: ByteArray): Message? {
        val bb = ByteBuffer.wrap(inner)
        return if (Ch.cmdStyle(chan)) {
            if (inner.size < 8) return null
            val n = bb.short.toInt() and 0xFFFF
            bb.short
            val type = bb.int
            val avail = inner.size - 8
            Message(chan, type, inner.copyOfRange(8, 8 + minOf(n, avail)), 0, n > avail)
        } else {
            if (inner.size < 12) return null
            val n = bb.int
            val time = bb.int
            val type = bb.int
            val avail = inner.size - 12
            if (n < 0) return Message(chan, type, ByteArray(0), time, true)
            Message(chan, type, inner.copyOfRange(12, 12 + minOf(n, avail)), time, n > avail)
        }
    }
}

/**
 * Incremental parser of the stream with outer headers [chan u32][len u32] (USB AOA, debug TCP).
 * Any split of the input is fine; a bad header throws [ProtocolError] (desync).
 */
class FrameReader {
    private var buf = ByteArray(64 * 1024)
    private var len = 0

    fun feed(data: ByteArray, off: Int = 0, n: Int = data.size, sink: (chan: Int, inner: ByteArray) -> Unit) {
        ensure(len + n)
        System.arraycopy(data, off, buf, len, n)
        len += n
        var p = 0
        while (len - p >= Frames.OUTER_HEADER) {
            val bb = ByteBuffer.wrap(buf, p, 8)
            val chan = bb.int
            val size = bb.int
            if (chan < 1 || chan > 0xFF || size < 0 || size > Frames.MAX_OUTER)
                throw ProtocolError("bad outer header chan=$chan len=$size")
            if (len - p < 8 + size) break
            sink(chan, buf.copyOfRange(p + 8, p + 8 + size))
            p += 8 + size
        }
        if (p > 0) {
            System.arraycopy(buf, p, buf, 0, len - p)
            len -= p
        }
    }

    val pending: Int get() = len

    private fun ensure(n: Int) {
        if (n <= buf.size) return
        var s = buf.size
        while (s < n) s *= 2
        buf = buf.copyOf(s)
    }
}

object Auth {
    /** md5hex("CARLIFE" + brand + model + sdk + random-after-';'), lower case (HuAuth.verifyCode). */
    fun expected(brand: String, model: String, sdk: String, rnd: String): String =
        MessageDigest.getInstance("MD5").digest(("CARLIFE$brand$model$sdk$rnd").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}

/** H.264 Annex-B NAL types in a buffer (5 = IDR, 7/8 = SPS/PPS). */
fun nalTypes(data: ByteArray): List<Int> {
    val out = ArrayList<Int>()
    var i = 0
    while (i + 3 < data.size) {
        if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
            out += data[i + 3].toInt() and 0x1F
            i += 3
        } else i++
    }
    return out
}
