package com.autobridge.app.link.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkDedupTest {
    @Test fun secondReportOfSameTripIsDropped() {
        val d = LinkDedup(10_000)
        assertTrue(d.accept(true, 1_000))      // ACL
        assertFalse(d.accept(true, 1_300))     // CDM presence, same trip
    }

    @Test fun stateChangeIsAlwaysAccepted() {
        val d = LinkDedup(10_000)
        assertTrue(d.accept(true, 1_000))
        assertTrue(d.accept(false, 1_500))     // car off right away
        assertFalse(d.accept(false, 1_700))
        assertTrue(d.accept(true, 2_000))      // and on again
    }

    @Test fun sameStateAfterWindowIsANewTrip() {
        val d = LinkDedup(10_000)
        assertTrue(d.accept(true, 1_000))
        assertTrue(d.accept(true, 11_000))
    }

    @Test fun clockGoingBackIsNotADuplicate() {
        val d = LinkDedup(10_000)
        assertTrue(d.accept(true, 50_000))
        assertTrue(d.accept(true, 1_000))      // elapsedRealtime restarts after a reboot; the object would be new anyway
    }
}
