package com.autobridge.app.link.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarInternetTest {
    private val h = WlMode.HOTSPOT

    @Test fun onlyInHotspotMode() {
        val s = CarInternetState()
        for (m in WlMode.entries.filter { it != h }) assertNull(s.update(m, true, true, true, false))
    }

    @Test fun onlineInfoOnceDuringAWirelessSession() {
        val s = CarInternetState()
        assertNull(s.update(h, true, wirelessUp = false, hotspotUp = true, infoSeen = false))   // waiting, no session yet
        assertEquals(CarNetCard.ONLINE_INFO, s.update(h, true, true, true, false))
        assertNull(s.update(h, true, true, true, infoSeen = true))                               // "Got it"
    }

    @Test fun hotspotSwitchedOffBySystem() {
        val s = CarInternetState()
        s.update(h, true, true, true, true)
        assertEquals(CarNetCard.HOTSPOT_OFF, s.update(h, true, false, false, true))
        s.dismissOff()
        assertNull(s.update(h, true, false, false, true))
        s.update(h, true, false, true, true)                                                     // back on: the dismiss is forgotten
        assertEquals(CarNetCard.HOTSPOT_OFF, s.update(h, true, false, false, true))
    }

    @Test fun hotspotNeverOnIsNotAnAlarm() {
        val s = CarInternetState()
        assertNull(s.update(h, true, false, false, false))   // the wait screen already asks to turn it on
    }

    @Test fun stoppingTheBridgeForgetsEverything() {
        val s = CarInternetState()
        s.update(h, true, true, true, true)
        assertNull(s.update(h, false, false, false, true))
        assertNull(s.update(h, true, false, false, true))
    }

    @Test fun stage() {
        val s = CarInternetState()
        assertTrue(s.onlineStage(h, true, true))
        assertFalse(s.onlineStage(h, false, true))
        assertFalse(s.onlineStage(WlMode.P2P, true, true))
    }
}
