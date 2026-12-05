package com.autobridge.app.link.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Whether the phone hotspot is on. The interface name alone is no answer: Samsung has swlan0, most have ap0,
 * and on Xiaomi/Qualcomm the hotspot sits on wlan1 (h420), while the same wlan1 can be a second STA (the car network, WifiNetworkSpecifier).
 * Order: the hidden WifiManager API; if that fails, interface names, where wlan[1-9] is taken only when it is surely not a STA.
 */
object HotspotDetect {
    private const val WIFI_AP_STATE_ENABLED = 13

    /** Hotspot names without reservations. */
    fun apName(name: String): Boolean = name.startsWith("swlan") || name.startsWith("ap")

    /**
     * The interface looks like a hotspot. [sta] - names of interfaces on which the phone itself is a Wi-Fi client (known from
     * ConnectivityManager); null - could not find out, then wlan[1-9] is left alone: it may be a second STA.
     */
    fun apIface(name: String, sta: Set<String>?): Boolean {
        if (apName(name)) return true
        return sta != null && name !in sta && SECOND_WLAN.matches(name)
    }

    private val SECOND_WLAN = Regex("wlan[1-9]\\d*")

    fun isUp(ctx: Context): Boolean = apEnabledByApi(ctx) ?: ifacesSayUp(staIfaces(ctx))

    /** Hidden isWifiApEnabled()/getWifiApState(): null if the system did not expose them (hidden API, SecurityException). */
    private fun apEnabledByApi(ctx: Context): Boolean? {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        try {
            return wm.javaClass.getMethod("isWifiApEnabled").invoke(wm) as? Boolean
        } catch (_: Throwable) {
        }
        try {
            val st = wm.javaClass.getMethod("getWifiApState").invoke(wm) as? Int ?: return null
            return st == WIFI_AP_STATE_ENABLED
        } catch (_: Throwable) {
            return null
        }
    }

    /** Interfaces of Wi-Fi networks known to ConnectivityManager (the phone hotspot is never among them). null - failed. */
    @Suppress("DEPRECATION")
    private fun staIfaces(ctx: Context): Set<String>? = try {
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks
            .filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
            .mapNotNull { cm.getLinkProperties(it)?.interfaceName }
            .toSet()
    } catch (_: Throwable) {
        null
    }

    private fun ifacesSayUp(sta: Set<String>?): Boolean = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { ni ->
            apIface(ni.name, sta) && ni.isUp && ni.inetAddresses.toList().any { it is Inet4Address }
        }
    } catch (_: Throwable) {
        false
    }
}
