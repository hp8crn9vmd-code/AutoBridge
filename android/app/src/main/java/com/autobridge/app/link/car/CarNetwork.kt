package com.autobridge.app.link.car

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.autobridge.app.link.diag.WLog
import java.net.Inet4Address

/** The state of the car network request (in the report as [label]). */
enum class CarNetState(val label: String) {
    IDLE("idle"),
    REQUESTING("requesting"),
    AVAILABLE("available"),
    UNAVAILABLE("unavailable"),
}

/**
 * The phone joining the car Wi-Fi via WifiNetworkSpecifier: a local network without internet; internet stays on the main
 * network (bindProcessToNetwork is not used). Callbacks arrive on the main thread. The request is held until [release] is called
 * (or the network vanished: then [state] resets to IDLE and the caller decides whether to ask again).
 * The first attempt is WPA2; on a refusal with a password, one retry with WPA3; without a password the network is open.
 * If the phone is already in the subnet of the previous session with the head unit, the network is held via requestNetwork without a specifier: a specifier brings up
 * a second connection with a new MAC, and the head unit registers one more CarLife device (ADR 0053). The network name on Android 13+ is not visible
 * in the snapshot, so addresses are compared. The SSID and password do not go to WL; from exceptions only the class name goes to the log.
 *
 * [onState] - a mirror of the state for the report: only the service instance writes it; the check from settings does not pass it.
 */
class CarNetwork(ctx: Context, private val onState: (CarNetState) -> Unit = {}) {
    private val app = ctx.applicationContext
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    var state: CarNetState = CarNetState.IDLE
        private set(v) {
            field = v
            onState(v)
        }

    /** The car network while [state] == AVAILABLE. */
    @Volatile var current: Network? = null
        private set

    /** The car network interface (wlan0/wlan1): addresses for the beacon are picked by it. Known together with [current]. */
    @Volatile var ifaceName: String? = null
        private set

    private var watch: Watch? = null

    private enum class Sec(val label: String) { OPEN("open"), WPA2("wpa2"), WPA3("wpa3") }

    private class Params(
        val ssid: String,
        val pass: String,
        val timeoutMs: Long,
        val onAvailable: (Network) -> Unit,
        val onUnavailable: (String) -> Unit,
        val onLost: () -> Unit,
    )

    /**
     * Request the network. Already asking or got it - do nothing. [onAvailable] is called when both the network and the interface
     * name are known; [onUnavailable] - the network was not found, refused in the dialog or the request failed (reason - a short code).
     */
    fun request(
        ssid: String,
        pass: String,
        timeoutMs: Long,
        onAvailable: (Network) -> Unit,
        onUnavailable: (String) -> Unit,
        onLost: () -> Unit,
    ) {
        if (state == CarNetState.REQUESTING || state == CarNetState.AVAILABLE) return
        logStaConcurrency()
        val p = Params(ssid, pass, timeoutMs, onAvailable, onUnavailable, onLost)
        val lan = rememberedLan(ssid)
        if (lan != null && classify(lan) != Seen.OTHER) {
            hold(p, lan)
            return
        }
        specifier(p)
    }

    /** The working security from [CarWifi], if we request the saved car network specifically. */
    private fun rememberedSec(ssid: String): String? = CarWifi(app).let { if (it.ssid == ssid) it.sec else null }

    /** Drop the request (and the network, if only it held it). Can be called any number of times. */
    fun release(why: String) {
        val c = watch
        watch = null
        if (c != null) {
            c.unregister()
            WLog.ev(NET, "car-release", "why" to why)
        }
        current = null
        ifaceName = null
        if (state != CarNetState.IDLE) state = CarNetState.IDLE
    }

    /** The subnet and gateway of the previous session in this car network. The network name is not read: it is hidden on Android 13+. */
    private fun rememberedLan(ssid: String): Lan? {
        val w = CarWifi(app)
        if (w.ssid != ssid) return null
        val addr = CarNetPolicy.ipv4(w.lanAddr) ?: return null
        if (w.lanPrefix !in 16..30) return null
        return Lan(addr, w.lanPrefix, CarNetPolicy.ipv4(w.lanGw))
    }

    /**
     * Whether the car Wi-Fi is already there. MATCH - an unvalidated Wi-Fi in the remembered subnet or with the same gateway.
     * PENDING - an unvalidated Wi-Fi still without IPv4: wait for DHCP up to [HOLD_MS], no specifier sent yet.
     */
    @Suppress("DEPRECATION") // a snapshot at request time; the callback has nothing to hold on to here yet
    private fun classify(lan: Lan): Seen = try {
        var pending = false
        for (n in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val lp = cm.getLinkProperties(n) ?: continue
            if (onLan(caps, lp, lan)) return Seen.MATCH
            if (lp.linkAddresses.none { it.address is Inet4Address } &&
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) pending = true
        }
        if (pending) Seen.PENDING else Seen.OTHER
    } catch (e: Exception) {
        WLog.ev(NET, "car-lan-fail", "err" to e.javaClass.simpleName)
        Seen.OTHER
    }

    /**
     * The car network is recognised only among Wi-Fi networks without validated internet: the home router is often in the same
     * 192.168.1.0/24 as the head unit. A head-unit network saved by the system carries INTERNET even without internet, so we look at VALIDATED.
     */
    private fun onLan(caps: NetworkCapabilities, lp: LinkProperties, lan: Lan): Boolean {
        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return false
        if (lp.linkAddresses.any { a ->
                val ip = (a.address as? Inet4Address)?.hostAddress?.let(CarNetPolicy::ipv4) ?: return@any false
                CarNetPolicy.sameCarLan(ip, a.prefixLength, lan.addr, lan.prefix)
            }
        ) return true
        val gw = CarNetPolicy.ipv4(gateway(lp))
        return lan.gw != null && gw == lan.gw
    }

    /** Hold the already associated network: no specifier and no internet requirement. */
    private fun hold(p: Params, lan: Lan) {
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val h = Hold(p, lan)
        watch = h
        state = CarNetState.REQUESTING
        WLog.ev(NET, "car-hold", "prefix" to lan.prefix, "timeoutMs" to HOLD_MS)
        try {
            cm.requestNetwork(req, h, handler, HOLD_MS)
            h.registered = true
        } catch (e: Exception) {
            watch = null
            WLog.ev(NET, "car-hold-fail", "err" to e.javaClass.simpleName)
            specifier(p)
            return
        }
        // The requestNetwork timeout will not fire if the network already matched the request but DHCP never gave IPv4.
        handler.postDelayed({ if (!h.ready) missHold(h) }, HOLD_MS.toLong())
    }

    /** The network from the request is the wrong one or DHCP was late: an ordinary specifier. */
    private fun missHold(h: Hold) {
        if (watch !== h || h.handed) return
        h.handed = true
        h.unregister()
        if (watch === h) watch = null
        current = null
        ifaceName = null
        WLog.ev(NET, "car-hold-miss")
        specifier(h.p)
    }

    private fun specifier(p: Params) {
        val first = CarSecPolicy.first(rememberedSec(p.ssid), p.pass.isNotEmpty())
        start(p, Sec.entries.first { it.label == first })
    }

    private fun start(p: Params, sec: Sec) {
        val req = try {
            val spec = WifiNetworkSpecifier.Builder().setSsid(p.ssid).apply {
                when (sec) {
                    Sec.OPEN -> {}
                    Sec.WPA2 -> setWpa2Passphrase(p.pass)
                    Sec.WPA3 -> setWpa3Passphrase(p.pass)
                }
            }.build()
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(spec)
                .build()
        } catch (e: Exception) {      // SSID length, short password: the message may contain the SSID, only the class goes to the log
            watch = null
            fail(p, sec, e.javaClass.simpleName)
            return
        }
        val c = Cb(p, sec)
        watch = c
        state = CarNetState.REQUESTING
        WLog.ev(NET, "car-request", "sec" to sec.label, "timeoutMs" to p.timeoutMs)
        try {
            cm.requestNetwork(req, c, handler, p.timeoutMs.toInt())
            c.registered = true
        } catch (e: Exception) {
            watch = null
            fail(p, sec, e.javaClass.simpleName)
        }
    }

    private fun fail(p: Params, sec: Sec, err: String) {
        WLog.ev(NET, "car-unavailable", "sec" to sec.label, "err" to err)
        state = CarNetState.UNAVAILABLE
        p.onUnavailable("error:$err")
    }

    private interface Watch {
        fun unregister()
    }

    private inner class Cb(val p: Params, val sec: Sec) : ConnectivityManager.NetworkCallback(), Watch {
        var registered = false
        var net: Network? = null
        var ready = false

        /** A callback of a previous attempt or an already dropped request. */
        private fun stale() = watch !== this

        override fun unregister() {
            if (!registered) return
            registered = false
            try {
                cm.unregisterNetworkCallback(this)
            } catch (_: IllegalArgumentException) {      // timeout: the system has already removed the registration
            }
        }

        override fun onAvailable(network: Network) {
            if (stale()) return
            net = network
        }

        /** The interface name is taken from here: LinkProperties are not there yet in onAvailable. */
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (stale() || ready || network != net) return
            val name = linkProperties.interfaceName ?: return
            ready = true
            current = network
            ifaceName = name
            state = CarNetState.AVAILABLE
            CarWifi(app).let { if (it.ssid == p.ssid) it.rememberSec(sec.label) }
            rememberLan(linkProperties)
            WLog.ev(NET, "car-available", "iface" to name, "sec" to sec.label, "addr" to v4(linkProperties))
            p.onAvailable(network)
        }

        override fun onUnavailable() {
            if (stale()) return
            unregister()
            WLog.ev(NET, "car-unavailable", "sec" to sec.label)
            if (CarSecPolicy.retryWpa3(rememberedSec(p.ssid), sec.label, p.pass.isNotEmpty())) {
                start(p, Sec.WPA3)      // the network may have been WPA3: one retry
                return
            }
            watch = null
            state = CarNetState.UNAVAILABLE
            p.onUnavailable("no-network")
        }

        override fun onLost(network: Network) {
            if (stale() || network != net) return
            unregister()
            watch = null
            current = null
            ifaceName = null
            state = CarNetState.IDLE
            WLog.ev(NET, "car-lost")
            p.onLost()
        }
    }

    /**
     * Holding the network without a specifier. The system callback may come right from requestNetwork, so [Params.onAvailable]
     * goes through [handler]: otherwise BridgeService.restartForCarNet would re-enter request.
     */
    private inner class Hold(val p: Params, val lan: Lan) : ConnectivityManager.NetworkCallback(), Watch {
        var registered = false
        var handed = false
        private var net: Network? = null
        var ready = false
            private set

        private fun stale() = watch !== this || handed

        override fun unregister() {
            if (!registered) return
            registered = false
            try {
                cm.unregisterNetworkCallback(this)
            } catch (_: IllegalArgumentException) {
            }
        }

        override fun onAvailable(network: Network) {
            if (stale()) return
            net = network
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (stale()) return
            net = network
            val lp = cm.getLinkProperties(network) ?: return
            accept(network, caps, lp)
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (stale()) return
            net = network
            val caps = cm.getNetworkCapabilities(network) ?: return
            accept(network, caps, linkProperties)
        }

        private fun accept(network: Network, caps: NetworkCapabilities, lp: LinkProperties) {
            if (ready || network != net) return
            val name = lp.interfaceName ?: return
            if (lp.linkAddresses.none { it.address is Inet4Address }) return
            if (!onLan(caps, lp, lan)) {
                missHold(this)
                return
            }
            ready = true
            current = network
            ifaceName = name
            state = CarNetState.AVAILABLE
            rememberLan(lp)
            val addr = v4(lp)
            WLog.ev(NET, "car-available", "iface" to name, "sec" to "saved", "addr" to addr, "held" to "lan")
            val held = network
            handler.post { if (watch === this && current == held) p.onAvailable(held) }
        }

        override fun onUnavailable() {
            if (stale()) return
            missHold(this)
        }

        override fun onLost(network: Network) {
            if (stale() || network != net) return
            if (!ready) {
                missHold(this)
                return
            }
            unregister()
            watch = null
            current = null
            ifaceName = null
            state = CarNetState.IDLE
            WLog.ev(NET, "car-lost")
            p.onLost()
        }
    }

    private fun rememberLan(lp: LinkProperties) {
        val addr = v4(lp) ?: return
        val prefix = lp.linkAddresses.firstOrNull { it.address is Inet4Address }?.prefixLength ?: return
        CarWifi(app).rememberLan(addr, prefix, gateway(lp))
    }

    private fun v4(lp: LinkProperties): String? =
        lp.linkAddresses.firstOrNull { it.address is Inet4Address }?.address?.hostAddress

    private fun gateway(lp: LinkProperties): String? {
        if (Build.VERSION.SDK_INT >= 30) {
            val dhcp = lp.dhcpServerAddress
            if (dhcp is Inet4Address) return dhcp.hostAddress
        }
        return lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
    }

    private fun logStaConcurrency() {
        if (staLogged) return
        staLogged = true
        val v = if (Build.VERSION.SDK_INT >= 31) {
            try {
                app.getSystemService(WifiManager::class.java).isStaConcurrencyForLocalOnlyConnectionsSupported.toString()
            } catch (e: Exception) {
                e.javaClass.simpleName
            }
        } else "n/a"
        WLog.ev(NET, "sta-concurrency", "local" to v)
    }

    private class Lan(val addr: Int, val prefix: Int, val gw: Int?)

    private enum class Seen { MATCH, PENDING, OTHER }

    private companion object {
        const val NET = "net"
        const val HOLD_MS = 4_000
        @Volatile var staLogged = false
    }
}
