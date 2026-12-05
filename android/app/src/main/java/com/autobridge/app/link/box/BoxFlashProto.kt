package com.autobridge.app.link.box

import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/** The box firmware file on GitHub: size and md5 are hard-coded (trust boundary), never taken from the network. */
class BoxFw(val name: String, val size: Long, val md5: String) {
    val url: String get() = BoxFlashProto.FW_BASE + name
}

/**
 * The smartBox panel protocol (Anyka AK3918AN, Suding): getversion -> downfile (10 KiB chunks) -> submition -> reboot.
 * Pure logic without android.*; the reference is smartbox/relay/flash.sh. Network and threads are in [BoxFlasher].
 */
object BoxFlashProto {
    const val HOST = "http://192.168.1.101"
    const val FW_BASE = "https://github.com/YegorkaPomidorka/headswap/releases/download/smartbox-fw-1/"
    const val CHUNK = 10240
    const val BOUNDARY = "----HeadswapBoxFlash"

    val HEADSWAP = BoxFw("hs-aaonly6.swu", 1515520L, "85882ad12d98642b7b503018f321be22")
    val STOCK = BoxFw("ak_202610081659.swu", 1507328L, "f386cccb861dd4b8b1662be35acba904")

    const val PLATFORM = "ak3918an"
    const val CUSTOM = "suding"

    /** Number of file chunks; fewer than two are not uploaded: flash.sh names a single chunk `.0` without md5 (not checked on a box). */
    fun chunks(size: Long): Int = ((size + CHUNK - 1) / CHUNK).toInt().also { require(it >= 2) { "файл меньше двух кусков" } }

    /** Chunk name in `filename=`: the first `.0`, middle ones `.1`, the last `<name>:<md5>.2` (a colon indeed). */
    fun chunkName(i: Int, n: Int, name: String, md5: String): String = when (i) {
        0 -> "$name.0"
        n - 1 -> "$name:$md5.2"
        else -> "$name.1"
    }

    /** The multipart body of one chunk: a single `chunk` field. The request header is [contentType]. */
    fun multipart(filename: String, data: ByteArray, off: Int = 0, len: Int = data.size): ByteArray {
        val out = ByteArrayOutputStream(len + 256)
        out.write(
            ("--$BOUNDARY\r\nContent-Disposition: form-data; name=\"chunk\"; filename=\"$filename\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
        )
        out.write(data, off, len)
        out.write("\r\n--$BOUNDARY--\r\n".toByteArray(Charsets.ISO_8859_1))
        return out.toByteArray()
    }

    const val CONTENT_TYPE = "multipart/form-data; boundary=$BOUNDARY"

    /** `key:value` per line; the key lower-cased, values trimmed. Lines without a colon are skipped. */
    fun parseVersion(text: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            m[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        return m
    }

    /** A box fits only if both the chip and the firmware vendor match (case-insensitive). */
    fun isCompatible(v: Map<String, String>): Boolean =
        v["platform"]?.trim().equals(PLATFORM, true) && v["custom"]?.trim().equals(CUSTOM, true)

    fun chunkOk(resp: String): Boolean = resp.contains("success", true)

    fun lastChunkOk(resp: String): Boolean = resp.contains("file check success", true)

    fun submitOk(resp: String): Boolean = resp.contains("success download", true)

    fun submitUrl(name: String) = "$HOST/cgi-bin/submition.cgi?filename=$name&"

    fun md5Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance("MD5").digest(bytes))

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
}
