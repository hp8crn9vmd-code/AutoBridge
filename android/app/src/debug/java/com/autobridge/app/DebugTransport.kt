package com.autobridge.app

import android.content.Intent
import android.os.ParcelFileDescriptor
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Debug transport: the CarLife stream over TCP to the HU emulator on a PC instead of a USB accessory.
 * On the PC: `adb reverse tcp:7240 tcp:7240`, `python pc-headunit/carlife_hu.py`; on the phone:
 * `adb shell am start-foreground-service -n com.autobridge.app/.BridgeService --ei debug_tcp 7240`.
 */
object DebugTransport {
    const val EXTRA_PORT = "debug_tcp"

    const val EXTRA_TCP6 = "debug_tcp6"

    /**
     * Wireless format (6 sockets, no outer header): the phone listens on 7240..9340 at 127.0.0.1, the HU on the PC
     * connects via `adb forward tcp:P tcp:P`; `--ez debug_tcp6 true`, on the PC `carlife_hu.py --transport tcp6`.
     */
    fun tcp6(intent: Intent?): Boolean = intent?.getBooleanExtra(EXTRA_TCP6, false) == true

    /** Wireless branch B: phone hotspot, beacon 7999, 6 ports on 0.0.0.0 (`--ez debug_wifi_b true`). */
    fun wifiB(intent: Intent?): Boolean = intent?.getBooleanExtra("debug_wifi_b", false) == true

    /** Bind address for tcp6: 127.0.0.1 by default; `--es debug_tcp6_bind 0.0.0.0` to test incoming TCP from the LAN. */
    fun tcp6Bind(intent: Intent?): String = intent?.getStringExtra("debug_tcp6_bind") ?: "127.0.0.1"

    fun port(intent: Intent?): Int? =
        intent?.getIntExtra(EXTRA_PORT, 0)?.takeIf { it in 1..65535 }

    /** Blocking connect, not from the main thread. The socket is dup-ed into a PFD, the socket itself is no longer needed. */
    fun connect(port: Int): ParcelFileDescriptor? = try {
        Socket().use { s ->
            s.tcpNoDelay = true
            s.connect(InetSocketAddress("127.0.0.1", port), 5000)
            ParcelFileDescriptor.fromSocket(s)
        }
    } catch (e: Exception) {
        AppLog.e("debug TCP 127.0.0.1:$port", e)
        null
    }
}
