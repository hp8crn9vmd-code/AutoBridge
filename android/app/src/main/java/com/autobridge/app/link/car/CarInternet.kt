package com.autobridge.app.link.car

/**
 * Car internet through the phone (ADR 0126, phase 3b; design canvas InternetAr / HotspotOffEn). Only in
 * [WlMode.HOTSPOT]: the head unit is on the phone hotspot, so it can use the phone's internet. The app cannot see
 * whether the head unit really uses it, only that it is on the hotspot, and the wording says exactly that.
 */
enum class CarNetCard {
    /** Wireless session over the hotspot: the head unit can use the phone's internet (mobile-data note, once). */
    ONLINE_INFO,
    /** The hotspot was on for this wait/session and is off now: the phone switched it off by itself. */
    HOTSPOT_OFF,
}

/** Pure state for the Home card; time and system reads stay with the caller. */
class CarInternetState {
    /** The hotspot was seen on since the bridge became active. */
    private var hadHotspot = false
    private var offDismissed = false

    /**
     * [bridgeActive] - a wireless wait or session runs (the service is alive); [wirelessUp] - a CarLife session over Wi-Fi;
     * [infoSeen] - "Got it" was pressed once (stored by the caller).
     */
    fun update(mode: WlMode, bridgeActive: Boolean, wirelessUp: Boolean, hotspotUp: Boolean, infoSeen: Boolean): CarNetCard? {
        if (mode != WlMode.HOTSPOT || !bridgeActive) {
            hadHotspot = false
            offDismissed = false
            return null
        }
        if (hotspotUp) {
            hadHotspot = true
            offDismissed = false
            return if (wirelessUp && !infoSeen) CarNetCard.ONLINE_INFO else null
        }
        return if (hadHotspot && !offDismissed) CarNetCard.HOTSPOT_OFF else null
    }

    /** The × on [CarNetCard.HOTSPOT_OFF]: hidden until the hotspot comes back or the bridge stops. */
    fun dismissOff() {
        offDismissed = true
    }

    /** The "Car internet" stage: shown while the head unit is on the hotspot in a session. */
    fun onlineStage(mode: WlMode, wirelessUp: Boolean, hotspotUp: Boolean): Boolean =
        mode == WlMode.HOTSPOT && wirelessUp && hotspotUp
}
