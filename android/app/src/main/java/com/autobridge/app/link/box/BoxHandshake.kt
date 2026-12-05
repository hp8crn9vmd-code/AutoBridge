package com.autobridge.app.link.box

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * The wireless Android Auto handshake with the smartBox (AK3918), so that it enters AA mode and brings up
 * the TCP data server. Decoded from a live capture, see smartbox/firmware/aa-wireless-handshake.md.
 *
 * An RFCOMM client to the box (UUID [SERVICE_UUID]). Frame: [uint16 len BE][uint16 type BE][protobuf payload].
 * Fields in the box's numbering (not Google's): 4 VersionReq, 5 StartReq, 1 StartResp(ip,port), 2 InfoReq,
 * 3 InfoResp(ssid,psk,bssid,sec), 6/7 status.
 *
 * Pure logic (works on streams), tested without Bluetooth.
 */
object BoxHandshake {
    const val SERVICE_UUID = "4de17a00-52cb-11e6-bdf4-0800200c9a66"  // standard AA wireless

    const val T_START_RESPONSE = 1
    const val T_INFO_REQUEST = 2
    const val T_INFO_RESPONSE = 3
    const val T_VERSION_REQUEST = 4
    const val T_START_REQUEST = 5
    const val T_STATUS6 = 6
    const val T_STATUS7 = 7

    /** Where to connect after the handshake (from the box StartResponse). */
    data class Wifi(val ip: String, val port: Int)

    /** The box Wi-Fi credentials (from InfoResponse). */
    data class Creds(val ssid: String, val psk: String, val bssid: String, val security: Int)

    /** Handshake result: where to go and over which Wi-Fi. */
    data class Outcome(val wifi: Wifi, val creds: Creds)

    // --- frames ---

    fun frame(type: Int, payload: ByteArray): ByteArray {
        val b = ByteArray(4 + payload.size)
        b[0] = (payload.size ushr 8).toByte(); b[1] = payload.size.toByte()
        b[2] = (type ushr 8).toByte();         b[3] = type.toByte()
        payload.copyInto(b, 4)
        return b
    }

    /** Read one frame. null - EOF. */
    fun readFrame(input: DataInputStream): Pair<Int, ByteArray>? {
        val len = try { input.readUnsignedShort() } catch (e: Exception) { return null }
        val type = input.readUnsignedShort()
        val payload = ByteArray(len)
        input.readFully(payload)
        return type to payload
    }

    // --- outgoing messages (bytes checked against a Google AA capture) ---

    /** type5: f1=0, f2=0, f3=id(string), f4=0. id is a random phone token. */
    fun startRequest(id: String): ByteArray {
        val idb = id.toByteArray(Charsets.US_ASCII)
        val p = ByteArray(6 + idb.size)
        p[0] = 0x08; p[1] = 0x00; p[2] = 0x10; p[3] = 0x00
        p[4] = 0x1A; p[5] = idb.size.toByte(); idb.copyInto(p, 6)
        // tail f4=0: 20 00
        return frame(T_START_REQUEST, p + byteArrayOf(0x20, 0x00))
    }

    fun infoRequest(): ByteArray = frame(T_INFO_REQUEST, ByteArray(0))
    fun status7(): ByteArray = frame(T_STATUS7, byteArrayOf(0x18, 0x00))
    fun status6(): ByteArray = frame(T_STATUS6, byteArrayOf(0x08, 0x00))

    // --- parsing incoming ---

    /** StartResponse (type1): f1=ip(string), f2=port(varint), f3=status. */
    fun parseStartResponse(payload: ByteArray): Wifi {
        val f = readFields(payload)
        val ip = f[1]?.let { String(it, Charsets.US_ASCII) } ?: error("StartResponse без ip")
        val port = f[2]?.let { varintOf(it) } ?: error("StartResponse без port")
        return Wifi(ip, port.toInt())
    }

    /** InfoResponse (type3): f1=ssid, f2=psk, f3=bssid, f4=security. */
    fun parseInfoResponse(payload: ByteArray): Creds {
        val f = readFields(payload)
        val ssid = f[1]?.let { String(it, Charsets.US_ASCII) } ?: error("InfoResponse без ssid")
        val psk = f[2]?.let { String(it, Charsets.US_ASCII) } ?: ""
        val bssid = f[3]?.let { String(it, Charsets.US_ASCII) } ?: ""
        val sec = f[4]?.let { varintOf(it).toInt() } ?: 0
        return Creds(ssid, psk, bssid, sec)
    }

    /**
     * Run the handshake over an open RFCOMM stream. Returns the box Wi-Fi and credentials; after that
     * the box opens the TCP data server. Throws on a drop/garbage. [send] sends the statuses at the end.
     */
    fun run(input: InputStream, output: OutputStream, deviceId: String): Outcome {
        val din = DataInputStream(input)
        output.write(startRequest(deviceId)); output.flush()
        var wifi: Wifi? = null
        var creds: Creds? = null
        var infoAsked = false
        // The box leads: VersionRequest -> StartResponse -> InfoResponse. We read and answer in place.
        while (wifi == null || creds == null) {
            val (type, payload) = readFrame(din) ?: error("рукопожатие: обрыв до конца")
            when (type) {
                T_START_RESPONSE -> {
                    wifi = parseStartResponse(payload)
                    if (!infoAsked) { output.write(infoRequest()); output.flush(); infoAsked = true }
                }
                T_INFO_RESPONSE -> creds = parseInfoResponse(payload)
                T_VERSION_REQUEST -> { /* бокс знает freq сам; явный ответ не требуется */ }
                else -> { /* прочие — игнор */ }
            }
        }
        output.write(status7()); output.write(status6()); output.flush()
        return Outcome(wifi, creds)
    }

    // --- minimal protobuf parsing ---

    /** Fields of wire type 2 (strings/bytes) and 0 (varint) by number. Enough for our handshake. */
    private fun readFields(b: ByteArray): Map<Int, ByteArray> {
        val out = HashMap<Int, ByteArray>()
        var i = 0
        while (i < b.size) {
            val tag = b[i].toInt() and 0xff; i++
            val field = tag ushr 3
            when (tag and 7) {
                0 -> { val s = i; while (i < b.size && (b[i].toInt() and 0x80) != 0) i++; i++; out[field] = b.copyOfRange(s, i) }
                2 -> { val len = b[i].toInt() and 0xff; i++; out[field] = b.copyOfRange(i, i + len); i += len }
                else -> error("неожиданный wire-type ${tag and 7}")
            }
        }
        return out
    }

    private fun varintOf(b: ByteArray): Long {
        var v = 0L; var shift = 0
        for (x in b) { v = v or ((x.toLong() and 0x7f) shl shift); if ((x.toInt() and 0x80) == 0) break; shift += 7 }
        return v
    }
}
