package com.autobridge.app.link.box

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import com.autobridge.app.link.car.CarMac
import com.autobridge.app.link.diag.WLog
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The handshake passed and the box address is known, but there is no link to it: neither direct nor by joining its Wi-Fi. Screen: the NO_LINK stage. */
class BoxNoLinkException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Box mode: the phone plays wireless Android Auto in front of the smartBox (AK3918).
 *
 * 1) An RFCOMM client to the box ([BoxHandshake.SERVICE_UUID]), running [BoxHandshake] → the box enters AA mode,
 *    gives out Wi-Fi (ssid/psk) and the data server address (ip:6733).
 * 2) Joining the box's Wi-Fi ([WifiNetworkSpecifier], Android 10+), binding to that network.
 * 3) TCP to ip:port over the box network → the socket goes into an ordinary session (the box is transparent with our
 *    libSdAuto patch; the stream is CarLife as is, the same StreamTransport(USB_TCP) as for the dongle).
 *
 * Run on a background thread. The box's Bluetooth device must be paired.
 */
class BoxConnector(
    private val ctx: Context,
    /** The box MAC from [com.autobridge.app.link.car.CarProfile] (BOX mode); null - search by [btNameMatch]. */
    private val mac: String? = null,
    /** Name filter for the box's paired BT device. */
    private val btNameMatch: (String?) -> Boolean = { it != null && it.contains("Dongle", true) },
) {
    @Volatile private var cancelled = false
    @Volatile private var boundProcess = false
    private var cm: ConnectivityManager? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private val wifiLocks = mutableListOf<WifiManager.WifiLock>()

    fun cancel() { cancelled = true }

    /** The phone is a Wi-Fi client of the box; in power save the AP buffers packets for it until the beacon (~100 ms),
     *  while the Vezel accepts the reply to HU_PROTOCOL_VERSION only within a ~100 ms window. Keep the radio awake. */
    @Suppress("DEPRECATION")
    private fun holdWifiAwake() {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        val modes = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
            add(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
        }
        for (m in modes) try {
            wifiLocks += wm.createWifiLock(m, "headswap:box$m").apply { setReferenceCounted(false); acquire() }
        } catch (e: Exception) { WLog.ev(WLog.P2P, "box-wifilock-fail", "mode" to m, "err" to e.message) }
        WLog.ev(WLog.P2P, "box-wifilock", "n" to wifiLocks.size)
    }

    /**
     * Do everything and return a socket connected to the box's data server. Throws on any failure;
     * [BoxNoLinkException] - the handshake passed with an address, but neither direct TCP nor joining the box Wi-Fi worked.
     */
    @SuppressLint("MissingPermission")
    fun connect(): Socket {
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
            ?: error("Bluetooth недоступен")
        val dev = adapter.bondedDevices?.firstOrNull { if (mac != null) CarMac.same(it.address, mac) else btNameMatch(it.name) }
            ?: error("бокс не найден среди сопряжённых BT (включи и спарь)")
        holdWifiAwake()
        WLog.ev(WLog.BT, "box-bt", "dev" to WLog.maskMac(dev.address), "name" to dev.name)

        val rfcomm: BluetoothSocket = dev.createRfcommSocketToServiceRecord(UUID.fromString(BoxHandshake.SERVICE_UUID))
        val outcome: BoxHandshake.Outcome
        try {
            // cancelDiscovery() is deliberately not called: it needs BLUETOOTH_SCAN, while we connect to a
            // paired device and do not scan ourselves; BLUETOOTH_CONNECT is enough for connect().
            rfcomm.connect()
            outcome = BoxHandshake.run(rfcomm.inputStream, rfcomm.outputStream, randomId())
            WLog.ev(WLog.BT, "box-handshake", "ip" to outcome.wifi.ip, "port" to outcome.wifi.port, "ssid" to outcome.creds.ssid)
        } finally {
            try { rfcomm.close() } catch (_: Exception) {}   // handshake done, RFCOMM is no longer needed
        }
        if (cancelled) error("отменено")
        // the handshake "passed" with empty fields (log: ip="" port=0): without an address there is nowhere to go
        if (outcome.wifi.ip.isBlank() || outcome.wifi.port <= 0) error("бокс не выдал адрес")

        // 1) One direct attempt: it works only when the box Wi-Fi is the phone's main network (mobile data
        //    off). With cellular on, the socket goes there even if the phone sits in the box Wi-Fi (log 28.11) - do not wait.
        val direct = Socket()
        try {
            direct.tcpNoDelay = true
            direct.connect(InetSocketAddress(outcome.wifi.ip, outcome.wifi.port), DIRECT_MS)
            WLog.ev(WLog.TCP, "box-connected", "ip" to outcome.wifi.ip, "port" to outcome.wifi.port, "via" to "direct")
            return direct
        } catch (e: Exception) {
            try { direct.close() } catch (_: Exception) {}
            WLog.ev(WLog.TCP, "box-direct-fail", "err" to e.message)
        }
        if (cancelled) error("отменено")

        // 2) The main path: join the box Wi-Fi ourselves with a network request.
        val net = joinWifi(outcome.creds.ssid, outcome.creds.psk)
        val sock = Socket()
        try {
            if (!boundProcess) { sock.bind(null); net.bindSocket(sock) }
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(outcome.wifi.ip, outcome.wifi.port), CONNECT_MS)
            WLog.ev(WLog.TCP, "box-connected", "ip" to outcome.wifi.ip, "port" to outcome.wifi.port, "via" to "specifier", "proc" to boundProcess)
            return sock
        } catch (e: Exception) {
            try { sock.close() } catch (_: Exception) {}
            throw BoxNoLinkException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    /** Join the box Wi-Fi via WifiNetworkSpecifier; return the bound Network. */
    private fun joinWifi(ssid: String, psk: String): Network {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "режим бокса: нужен Android 10+" }
        val spec = WifiNetworkSpecifier.Builder().setSsid(ssid).setWpa2Passphrase(psk).build()
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)  // the box AP has no internet
            .setNetworkSpecifier(spec).build()
        val c = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm = c
        val latch = CountDownLatch(1)
        var result: Network? = null  // published through a latch (await/countDown is the barrier)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // try binding the process right in the callback: from another thread Android 16 answers false
                boundProcess = try { c.bindProcessToNetwork(network) } catch (e: Exception) { false }
                WLog.ev(WLog.P2P, "box-bind", "proc" to boundProcess)
                result = network; latch.countDown()
            }
            override fun onUnavailable() { latch.countDown() }
        }
        netCb = cb
        c.requestNetwork(req, cb)
        val net = if (latch.await(WIFI_JOIN_S, TimeUnit.SECONDS)) result else null
        if (net == null) {
            release()
            throw BoxNoLinkException("Wi-Fi бокса '$ssid' не подключился за ${WIFI_JOIN_S}с")
        }
        WLog.ev(WLog.P2P, "box-wifi", "ssid" to ssid)
        return net
    }

    /** Release the box network (after the session closes): restore the process route and drop the network request. */
    fun release() {
        if (boundProcess) try { cm?.bindProcessToNetwork(null) } catch (_: Exception) {}
        boundProcess = false
        netCb?.let { try { cm?.unregisterNetworkCallback(it) } catch (_: Exception) {} }
        netCb = null
        wifiLocks.forEach { try { if (it.isHeld) it.release() } catch (_: Exception) {} }
        wifiLocks.clear()
    }

    private fun randomId(): String =
        (1..8).map { "0123456789abcdef"[(Math.random() * 16).toInt()] }.joinToString("")

    companion object {
        private const val CONNECT_MS = 4000
        private const val DIRECT_MS = 1500   // the "box Wi-Fi is already the main network" check: within its own subnet the reply is instant
        private const val WIFI_JOIN_S = 25L
    }
}
