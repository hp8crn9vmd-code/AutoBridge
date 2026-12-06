package com.autobridge.app.dex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Desktop media metadata for the head unit: position extrapolation, duration and the track key. */
class DesktopMediaMetaLogicTest {
    @Test
    fun pausedPositionIsAsReported() {
        assertEquals(42, DesktopMediaMetaLogic.positionSeconds(42_900, 1_000, 1f, playing = false, nowMs = 60_000))
    }

    @Test
    fun playingPositionIsExtrapolatedBySpeed() {
        assertEquals(15, DesktopMediaMetaLogic.positionSeconds(10_000, 1_000, 1f, playing = true, nowMs = 6_000))
        assertEquals(20, DesktopMediaMetaLogic.positionSeconds(10_000, 1_000, 2f, playing = true, nowMs = 6_000))
    }

    @Test
    fun noExtrapolationWithoutUpdateTimeOrFromTheFuture() {
        assertEquals(10, DesktopMediaMetaLogic.positionSeconds(10_000, 0, 1f, playing = true, nowMs = 6_000))
        assertEquals(10, DesktopMediaMetaLogic.positionSeconds(10_000, 9_000, 1f, playing = true, nowMs = 6_000))
    }

    @Test
    fun unknownPositionAndDuration() {
        assertNull(DesktopMediaMetaLogic.positionSeconds(-1, 1_000, 1f, true, 2_000))
        assertNull(DesktopMediaMetaLogic.durationSeconds(0))
        assertNull(DesktopMediaMetaLogic.durationSeconds(-5))
        assertEquals(215, DesktopMediaMetaLogic.durationSeconds(215_999))
    }

    @Test
    fun trackKeyIgnoresNothingButArtwork() {
        val a = DesktopMediaMetaLogic.trackKey("p", "Song", "Artist", "Album", 200)
        assertEquals(a, DesktopMediaMetaLogic.trackKey("p", "Song", "Artist", "Album", 200))
        assertNotEquals(a, DesktopMediaMetaLogic.trackKey("q", "Song", "Artist", "Album", 200))
        assertNotEquals(a, DesktopMediaMetaLogic.trackKey("p", "Song", "Artist", "Album", null))
        // fields are separated, so shifting text between them is a different track
        assertNotEquals(DesktopMediaMetaLogic.trackKey("p", "ab", "c", null, null), DesktopMediaMetaLogic.trackKey("p", "a", "bc", null, null))
    }
}
