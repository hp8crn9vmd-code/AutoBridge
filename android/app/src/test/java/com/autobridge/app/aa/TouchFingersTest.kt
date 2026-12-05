package com.autobridge.app.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** CarLife fingers -> AA touches: finger ids, lost DOWN/POINTER_UP recovery and the Honda Vezel duplicate DOWN. */
class TouchFingersTest {
    private data class Sent(val action: Int, val index: Int, val points: List<TouchPoint>)

    private class FakePeer : AaPeer {
        val sent = ArrayList<Sent>()
        override fun sendTouch(action: Int, actionIndex: Int, points: List<TouchPoint>) {
            sent += Sent(action, actionIndex, points)
        }
        override fun requestKeyFrame() {}
    }

    private val peer = FakePeer()
    private var now = 1_000L
    private var desktop = false
    private var vezel = false
    private var connected = true
    private val inputs = ArrayList<Long>()

    private val fingers = TouchFingers(
        log = { _, _ -> },
        clockMs = { now },
        peer = { if (connected) peer else null },
        geometry = { VideoMode.R720 },
        desktopInput = { desktop },
        hondaVezel = { vezel },
        onUserInput = { inputs += it },
    )

    private fun pointer(act: Int, idx: Int) = (idx shl 8) or act

    @Test
    fun singleFingerTapKeepsIdZero() {
        fingers.dispatch(AapMessages.TOUCH_DOWN, 10, 20, 0, 0)
        fingers.dispatch(AapMessages.TOUCH_MOVE, 15, 25, 0, 0)
        fingers.dispatch(AapMessages.TOUCH_UP, 16, 26, 0, 0)
        assertEquals(listOf(AapMessages.TOUCH_DOWN, AapMessages.TOUCH_MOVE, AapMessages.TOUCH_UP), peer.sent.map { it.action })
        assertEquals(listOf(TouchPoint(0, 16, 26)), peer.sent.last().points)
        assertEquals(listOf(1_000L), inputs)
    }

    @Test
    fun secondFingerGetsIdOneAndPointerUpRemovesIt() {
        fingers.dispatch(AapMessages.TOUCH_DOWN, 10, 10, 0, 0)
        fingers.dispatch(pointer(AapMessages.TOUCH_POINTER_DOWN, 1), 11, 11, 300, 300)
        val pd = peer.sent.last()
        assertEquals(1, pd.index)
        assertEquals(listOf(TouchPoint(0, 11, 11), TouchPoint(1, 300, 300)), pd.points)
        fingers.dispatch(pointer(AapMessages.TOUCH_POINTER_UP, 1), 12, 12, 310, 310)
        assertEquals(2, peer.sent.last().points.size)
        fingers.dispatch(AapMessages.TOUCH_UP, 13, 13, 0, 0)
        assertEquals(listOf(TouchPoint(0, 13, 13)), peer.sent.last().points)
        assertEquals(2, inputs.size)
    }

    @Test
    fun lostPointerUpLiftsSecondFingerBeforeUp() {
        fingers.dispatch(AapMessages.TOUCH_DOWN, 10, 10, 0, 0)
        fingers.dispatch(pointer(AapMessages.TOUCH_POINTER_DOWN, 1), 10, 10, 200, 200)
        peer.sent.clear()
        fingers.dispatch(AapMessages.TOUCH_UP, 10, 10, 0, 0)
        assertEquals(listOf(AapMessages.TOUCH_POINTER_UP, AapMessages.TOUCH_UP), peer.sent.map { it.action })
        assertEquals(1, peer.sent[0].index)
        assertEquals(1, peer.sent[1].points.size)
    }

    @Test
    fun thirdFingerIsNotSent() {
        fingers.dispatch(AapMessages.TOUCH_DOWN, 1, 1, 0, 0)
        fingers.dispatch(pointer(AapMessages.TOUCH_POINTER_DOWN, 1), 1, 1, 2, 2)
        val before = peer.sent.size
        fingers.dispatch(pointer(AapMessages.TOUCH_POINTER_DOWN, 2), 1, 1, 2, 2)
        assertEquals(before, peer.sent.size)
    }

    @Test
    fun moveWithoutDownStartsFingerZero() {
        fingers.dispatch(AapMessages.TOUCH_MOVE, 5, 6, 0, 0)
        assertEquals(listOf(TouchPoint(0, 5, 6)), peer.sent.single().points)
    }

    @Test
    fun noPeerDropsTouchAndForgetsFingers() {
        connected = false
        fingers.dispatch(AapMessages.TOUCH_DOWN, 1, 1, 0, 0)
        connected = true
        fingers.dispatch(AapMessages.TOUCH_UP, 2, 2, 0, 0)
        assertEquals(listOf(TouchPoint(0, 2, 2)), peer.sent.single().points)
    }

    @Test
    fun unknownActionIsIgnored() {
        fingers.dispatch(4, 1, 1, 0, 0)        // ACTION_OUTSIDE has no AA counterpart
        assertTrue(peer.sent.isEmpty())
    }

    @Test
    fun vezelDuplicateDownOnDesktopIsSuppressed() {
        desktop = true
        vezel = true
        fingers.dispatch(AapMessages.TOUCH_DOWN, 50, 60, 0, 0)
        now += 10
        fingers.dispatch(AapMessages.TOUCH_DOWN, 50, 60, 0, 0)
        assertEquals(1, peer.sent.size)
    }

    @Test
    fun duplicateDownIsKeptWithoutVezel() {
        desktop = true
        fingers.dispatch(AapMessages.TOUCH_DOWN, 50, 60, 0, 0)
        now += 10
        fingers.dispatch(AapMessages.TOUCH_DOWN, 50, 60, 0, 0)
        assertEquals(2, peer.sent.size)
    }

    @Test
    fun cancelOnCloseSendsCancelOnlyOnDesktopWithFingers() {
        fingers.dispatch(AapMessages.TOUCH_DOWN, 1, 1, 0, 0)
        fingers.cancelOnClose()
        assertEquals(1, peer.sent.size)          // not the desktop: nothing extra
        desktop = true
        fingers.dispatch(AapMessages.TOUCH_DOWN, 1, 1, 0, 0)
        fingers.cancelOnClose()
        assertEquals(3, peer.sent.last().action)
        fingers.cancelOnClose()                   // fingers already forgotten
        assertEquals(3, peer.sent.size)
    }

    @Test
    fun resetForgetsFingers() {
        fingers.dispatch(AapMessages.TOUCH_DOWN, 1, 1, 0, 0)
        fingers.dispatch(pointer(AapMessages.TOUCH_POINTER_DOWN, 1), 1, 1, 9, 9)
        var updated = false
        fingers.reset { updated = true }
        assertTrue(updated)
        peer.sent.clear()
        fingers.dispatch(AapMessages.TOUCH_UP, 3, 3, 0, 0)
        assertEquals(listOf(AapMessages.TOUCH_UP), peer.sent.map { it.action })
    }
}
