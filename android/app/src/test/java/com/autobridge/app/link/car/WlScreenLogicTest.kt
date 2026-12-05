package com.autobridge.app.link.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Over the air" screen: which variant, title, steps and buttons each mode and stage give. */
class WlScreenLogicTest {
    private fun screen(
        mode: WlMode,
        stage: WlStage = WlStage.OFF,
        deviceSet: Boolean = true,
        netSet: Boolean = true,
        btNear: Boolean = false,
        hotspotUp: Boolean = false,
        flashed: Boolean = false,
        choosing: Boolean = false,
    ) = WlScreenLogic.screen(mode, choosing, stage, deviceSet, netSet, btNear, hotspotUp, flashed)

    @Test
    fun noModeOrChangingShowsChoice() {
        assertEquals(WlKind.CHOOSE, screen(WlMode.NONE).kind)
        for (m in WlMode.values()) assertEquals(WlKind.CHOOSE, screen(m, WlStage.UP, choosing = true).kind)
    }

    @Test
    fun p2pWithoutCarAsksToPickOne() {
        val s = screen(WlMode.P2P, deviceSet = false)
        assertEquals(WlKind.SETUP, s.kind)
        assertEquals(WlMain.PICK_CAR, s.main)
    }

    @Test
    fun p2pIdleIsReady() {
        val s = screen(WlMode.P2P)
        assertEquals(WlKind.READY, s.kind)
        assertTrue(s.deviceRow)
        assertFalse(s.stop)
    }

    @Test
    fun p2pStepsFollowStage() {
        val wait = screen(WlMode.P2P, WlStage.WAIT, btNear = true)
        assertEquals(WlKind.STATE, wait.kind)
        assertEquals(WlTitle.WAITING_CAR, wait.title)
        assertEquals(listOf(
            WlStep.BT_CAR to WlStepState.DONE, WlStep.WIFI_DIRECT to WlStepState.ACTIVE, WlStep.CAR_LIVE to WlStepState.WAIT,
        ), wait.steps)
        assertTrue(wait.stop)

        val up = screen(WlMode.P2P, WlStage.UP)
        assertEquals(WlTitle.CONNECTED, up.title)
        assertEquals(WlDot.OK, up.dot)
        assertEquals(WlStepState.WAIT, up.steps.first().second)      // Bluetooth not near
        assertEquals(WlStepState.DONE, up.steps.last().second)
    }

    @Test
    fun carWifiNeedsNetworkFirst() {
        assertEquals(WlMain.SAVE_NET, screen(WlMode.CAR_WIFI, netSet = false).main)
        val link = screen(WlMode.CAR_WIFI, WlStage.LINK)
        assertEquals(listOf(WlStep.JOIN_CAR_WIFI to WlStepState.DONE, WlStep.CAR_LIVE to WlStepState.WAIT), link.steps)
    }

    @Test
    fun hotspotOffIsAWarningWithTurnOnButton() {
        val s = screen(WlMode.HOTSPOT, WlStage.WAIT)
        assertEquals(WlTitle.HOTSPOT_OFF, s.title)
        assertEquals(WlDot.WARN, s.dot)
        assertEquals(WlMain.HOTSPOT_ON, s.main)
        assertEquals(WlStepState.ERROR, s.steps.first().second)
        assertFalse(s.deviceRow)                         // the hotspot has no remembered device
    }

    @Test
    fun hotspotUpWaitsForCar() {
        val s = screen(WlMode.HOTSPOT, WlStage.WAIT, hotspotUp = true)
        assertEquals(WlTitle.WAITING_CAR, s.title)
        assertEquals(WlStep.CAR_IN_NET to WlStepState.ACTIVE, s.steps[1])
        // connected implies the hotspot works even if the flag lags
        assertEquals(WlTitle.CONNECTED, screen(WlMode.HOTSPOT, WlStage.UP).title)
        assertEquals(WlKind.SETUP, screen(WlMode.HOTSPOT).kind)
    }

    @Test
    fun boxSetupDependsOnFlashing() {
        val fresh = screen(WlMode.BOX, deviceSet = false)
        assertEquals(WlMain.FLASH_BOX, fresh.main)
        assertEquals(WlSecondary.ALREADY_FLASHED, fresh.secondary)
        val flashed = screen(WlMode.BOX, deviceSet = false, flashed = true)
        assertEquals(WlMain.PICK_BOX, flashed.main)
        assertTrue(flashed.flashedRow)
        assertEquals(WlSecondary.RESTORE_STOCK, flashed.secondary)
    }

    @Test
    fun boxWaitingAndConnecting() {
        val off = screen(WlMode.BOX)
        assertEquals(WlKind.BOX_WAIT, off.kind)
        assertEquals(WlMain.CONNECT_BOX, off.main)
        assertFalse(off.stop)
        val wait = screen(WlMode.BOX, WlStage.WAIT)
        assertEquals(WlKind.BOX_WAIT, wait.kind)
        assertEquals(WlMain.NONE, wait.main)
        assertTrue(wait.stop)
        assertEquals(WlTitle.NO_BOX_WIFI, screen(WlMode.BOX, WlStage.NO_LINK).title)
        assertEquals(WlMain.OPEN_WIFI, screen(WlMode.BOX, WlStage.NO_LINK).main)
        assertEquals(WlTitle.CONNECTING, screen(WlMode.BOX, WlStage.LINK).title)
        assertEquals(WlTitle.CONNECTED, screen(WlMode.BOX, WlStage.UP).title)
    }

    @Test
    fun bluetoothIsPolledOnlyForActiveP2p() {
        assertTrue(WlScreenLogic.needsBt(WlMode.P2P, true, WlStage.WAIT))
        assertFalse(WlScreenLogic.needsBt(WlMode.P2P, true, WlStage.OFF))
        assertFalse(WlScreenLogic.needsBt(WlMode.P2P, false, WlStage.WAIT))
        for (m in listOf(WlMode.CAR_WIFI, WlMode.HOTSPOT, WlMode.BOX)) assertFalse(WlScreenLogic.needsBt(m, true, WlStage.UP))
    }
}
