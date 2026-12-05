package com.autobridge.app.link.car

import android.content.Context

/**
 * The car's Wi-Fi access point (the head unit runs it): through it the phone joins the car network via WifiNetworkSpecifier without losing
 * the main network's internet. A separate prefs file `car_wifi`, excluded from backup (res/xml/backup_rules.xml, data_extraction_rules.xml).
 * The SSID and password are written nowhere except this file and the settings screen: not to WLog, AppLog or the report.
 */
class CarWifi(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("car_wifi", Context.MODE_PRIVATE)

    val ssid: String? get() = sp.getString("ssid", null)

    /** WPA2/WPA3 password; an empty string (or null) - an open network. */
    val pass: String get() = sp.getString("pass", null).orEmpty()

    val isSet: Boolean get() = !ssid.isNullOrEmpty()

    /** 6/6 has already come up in this network: the head unit connects via its own Wi-Fi, the car network is requested without waiting. Reset by an SSID change. */
    val proven: Boolean get() = sp.getBoolean("proven", false)

    fun markProven() {
        sp.edit().putBoolean("proven", true).apply()
    }

    /**
     * The security with which joining the car network already worked ("open"/"wpa2"/"wpa3"), or null. Android treats WPA2 and WPA3 with one
     * SSID as different networks and gives them different random MACs: the head unit sees a new device (a tester 2026-10-19: 4 duplicates in Known devices).
     */
    val sec: String? get() = sp.getString("sec", null)

    fun rememberSec(label: String) {
        if (label != sec) sp.edit().putString("sec", label).apply()
    }

    fun save(ssid: String, pass: String) {
        val ed = sp.edit().putString("ssid", ssid).putString("pass", pass)
        if (ssid != this.ssid) {
            ed.remove("proven")
            ed.remove("lanAddr").remove("lanPrefix").remove("lanGw")
        }
        if (ssid != this.ssid || pass != this.pass) ed.remove("sec")
        ed.apply()
    }

    /** The phone address in the head-unit network after a successful join, e.g. `10.173.189.58` and prefix 24. The gateway may be null. */
    val lanAddr: String? get() = sp.getString("lanAddr", null)

    val lanPrefix: Int get() = sp.getInt("lanPrefix", -1)

    val lanGw: String? get() = sp.getString("lanGw", null)

    fun rememberLan(addr: String, prefix: Int, gw: String?) {
        if (prefix !in 16..30 || addr.isEmpty()) return
        val ed = sp.edit().putString("lanAddr", addr).putInt("lanPrefix", prefix)
        if (!gw.isNullOrEmpty()) ed.putString("lanGw", gw)
        ed.apply()
    }

    fun clear() {
        sp.edit().clear().apply()
    }
}
