package com.autobridge.app.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbReopenPolicyTest {
    private var t = 0L
    private val p = UsbReopenPolicy { t }

    private fun shortSession(): Long? { p.sessionStarted(); t += 2_000; return p.onClosed(false, false) }

    @Test
    fun retriesThreeTimesWithGrowingDelays() {
        assertEquals(1_500L, shortSession())
        assertEquals(4_000L, shortSession())
        assertEquals(10_000L, shortSession())
        assertNull(shortSession())
    }

    @Test
    fun aStableSessionRestoresTheBudget() {
        shortSession(); shortSession(); shortSession()
        p.sessionStarted(); t += UsbReopenPolicy.STABLE_MS
        assertEquals(1_500L, p.onClosed(false, false))
    }

    @Test
    fun stopOrUnplugNeverReopens() {
        p.sessionStarted()
        assertNull(p.onClosed(stopRequested = true, physicallyDetached = false))
        p.sessionStarted()
        assertNull(p.onClosed(stopRequested = false, physicallyDetached = true))
    }

    @Test
    fun unplugResetsTheBudget() {
        shortSession(); shortSession(); shortSession()
        p.reset()
        assertEquals(1_500L, shortSession())
    }

    @Test
    fun firesOnlyWhenNothingElseTookOver() {
        assertTrue(p.shouldFire(false, false, sessionActive = false, accessoryReady = true))
        assertFalse(p.shouldFire(false, false, sessionActive = true, accessoryReady = true))
        assertFalse(p.shouldFire(false, false, sessionActive = false, accessoryReady = false))
        assertFalse(p.shouldFire(true, false, sessionActive = false, accessoryReady = true))
        assertFalse(p.shouldFire(false, true, sessionActive = false, accessoryReady = true))
    }
}
