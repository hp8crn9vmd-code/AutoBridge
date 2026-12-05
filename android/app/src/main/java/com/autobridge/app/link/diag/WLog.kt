package com.autobridge.app.link.diag

import android.os.SystemClock
import com.autobridge.app.AppLog

/**
 * A structured log of link phases (the E6 frame): the line `WL <phase> <event> key=value … t=<ms from the attempt start>`
 * in the common log (file and logcat only, not the screen). A beta tester's log is read from these lines without asking them questions.
 *
 * What WL does not and must never contain: SSIDs and passwords (hotspot, P2P group), p2pNetInfo and scanRecord (only presence
 * and length), keys, certificates, signatures and random handshake values, hex dumps. BT MACs only through [maskMac].
 */
object WLog {
    /** Link phases. */
    const val LINK = "link"
    const val TCP = "tcp"
    const val HS = "hs"
    const val VIDEO = "video"
    const val BT = "bt"
    /** The phone joining the head unit's Wi-Fi Direct group (branch A). */
    const val P2P = "p2p"
    /** Auto-start by the car's Bluetooth (choice, ACL, the service's auto mode). */
    const val TRIGGER = "trigger"

    @Volatile var clock: () -> Long = { SystemClock.elapsedRealtime() }
    @Volatile var sink: (String) -> Unit = { AppLog.i(it, ui = false) }
    @Volatile private var t0 = 0L

    /** Start of a connection attempt: t counts from it. */
    fun begin(kind: String, vararg kv: Pair<String, Any?>) {
        t0 = clock()
        ev(LINK, "begin", "transport" to kind, *kv)
    }

    fun ev(phase: String, event: String, vararg kv: Pair<String, Any?>) {
        sink(format(phase, event, clock() - t0, kv.asList()))
    }

    fun format(phase: String, event: String, tMs: Long, kv: List<Pair<String, Any?>>): String {
        val sb = StringBuilder("WL ").append(phase).append(' ').append(event)
        for ((k, v) in kv) sb.append(' ').append(k).append('=').append(value(v))
        return sb.append(" t=").append(tMs).toString()
    }

    /** A one-word value: spaces and quotes are escaped, a long one is cut. */
    private fun value(v: Any?): String {
        val s = (v ?: "-").toString().replace('\n', ' ')
        val cut = if (s.length > MAX_VALUE) s.take(MAX_VALUE) + "…" else s
        return if (cut.isEmpty() || cut.any { it == ' ' || it == '"' || it == '=' }) "\"" + cut.replace("\"", "'") + "\"" else cut
    }

    /** BT MAC: the first three octets (manufacturer), the rest hidden. */
    fun maskMac(mac: String?): String {
        if (mac == null) return "-"
        val p = mac.split(':')
        return if (p.size == 6) p.take(3).joinToString(":") + ":xx:xx:xx" else "?"
    }

    private const val MAX_VALUE = 120
}
