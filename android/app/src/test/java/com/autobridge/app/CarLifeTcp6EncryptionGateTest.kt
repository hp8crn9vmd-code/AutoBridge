package com.autobridge.app

import org.junit.Assert.*
import org.junit.Test

class CarLifeTcp6EncryptionGateTest {
    @Test fun clearModeRemainsPermissiveButLateEncryptionIsRefused() {
        val g = CarLifeTcp6EncryptionGate()
        assertTrue(g.allowsOutgoing(Ch.VIDEO, 10))
        g.observeClearPayload(Ch.MEDIA, 10)
        assertFalse(g.begin())
        assertEquals(CarLifeTcp6EncryptionGate.State.CLEAR, g.state)
    }

    @Test fun emptyHeartbeatsAndCommandsDoNotPreventNegotiation() {
        val g = CarLifeTcp6EncryptionGate()
        g.observeClearPayload(Ch.VIDEO, 0)
        g.observeClearPayload(Ch.CMD, 20)
        assertTrue(g.begin())
        assertFalse(g.begin())
        for (channel in 2..6) {
            assertFalse(g.allowsOutgoing(channel, 10))
            assertTrue(g.allowsOutgoing(channel, 0))
        }
        assertTrue(g.allowsOutgoing(Ch.CMD, 20))
        assertFalse(g.videoInit())
        assertTrue(g.acknowledged())
        assertFalse(g.acknowledged())
        assertFalse(g.allowsOutgoing(Ch.MEDIA, 10))
        for (channel in 2..6) {
            assertFalse(g.allowsIncoming(channel, 10))
            assertTrue(g.allowsIncoming(channel, 0))
        }
        assertTrue(g.allowsIncoming(Ch.CMD, 10))
        assertTrue(g.videoInit())
        assertTrue(g.allowsOutgoing(Ch.MEDIA, 10))
        assertTrue(g.allowsIncoming(Ch.TOUCH, 10))
        g.close()
        assertFalse(g.allowsOutgoing(Ch.CMD, 0))
        assertFalse(g.allowsIncoming(Ch.TOUCH, 10))
        assertFalse(g.begin())
        assertFalse(g.videoInit())
    }

    @Test fun eachNonCommandChannelPreventsUnsafeLateTransition() {
        for (channel in 2..6) {
            val g = CarLifeTcp6EncryptionGate()
            g.observeClearPayload(channel, 1)
            assertFalse(g.begin())
        }
    }
}
