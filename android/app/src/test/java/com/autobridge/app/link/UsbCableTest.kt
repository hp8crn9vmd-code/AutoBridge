package com.autobridge.app.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbCableTest {
    private fun st(
        powered: Boolean = false, poweredUsb: Boolean = false, data: Boolean = false,
        configured: Boolean = false, acc: Boolean = false, perm: Boolean = false,
    ) = UsbCableState(powered, poweredUsb, data, configured, acc, perm)

    @Test fun verdicts() {
        assertEquals(UsbCableVerdict.NO_CABLE, UsbCableVerdict.of(st()))
        assertEquals(UsbCableVerdict.NO_DATA, UsbCableVerdict.of(st(powered = true)))
        assertEquals(UsbCableVerdict.DATA_NO_ACCESSORY, UsbCableVerdict.of(st(powered = true, poweredUsb = true, data = true, configured = true)))
        assertEquals(UsbCableVerdict.NO_PERMISSION, UsbCableVerdict.of(st(powered = true, data = true, acc = true)))
        assertEquals(UsbCableVerdict.OK, UsbCableVerdict.of(st(powered = true, data = true, acc = true, perm = true)))
    }

    @Test fun accessoryWinsEvenWithoutUsbStateBroadcast() {
        // some firmware does not send USB_STATE: the accessory list alone is enough
        assertEquals(UsbCableVerdict.OK, UsbCableVerdict.of(st(acc = true, perm = true)))
    }

    @Test fun wallChargerIsNotNagged() {
        val s = st(powered = true)
        assertFalse(UsbCableVerdict.worthNotice(UsbCableVerdict.NO_DATA, s, carNear = false, stableMs = 60_000, busy = false))
        assertTrue(UsbCableVerdict.worthNotice(UsbCableVerdict.NO_DATA, s, carNear = true, stableMs = 0, busy = false))
    }

    @Test fun usbHostWithoutDataIsWorthANotice() {
        val s = st(powered = true, poweredUsb = true)
        assertTrue(UsbCableVerdict.worthNotice(UsbCableVerdict.NO_DATA, s, carNear = false, stableMs = 0, busy = false))
    }

    @Test fun headUnitGetsTimeToSwitch() {
        val s = st(powered = true, poweredUsb = true, data = true)
        assertFalse(UsbCableVerdict.worthNotice(UsbCableVerdict.DATA_NO_ACCESSORY, s, false, stableMs = 3_000, busy = false))
        assertTrue(UsbCableVerdict.worthNotice(UsbCableVerdict.DATA_NO_ACCESSORY, s, false, stableMs = 9_000, busy = false))
    }

    @Test fun silentDuringSession() {
        val s = st(powered = true, poweredUsb = true)
        assertFalse(UsbCableVerdict.worthNotice(UsbCableVerdict.NO_DATA, s, carNear = true, stableMs = 0, busy = true))
    }

    @Test fun logLineHasMarker() {
        val s = st(powered = true)
        val line = UsbCableProbe.logLine(s, UsbCableVerdict.of(s))
        assertTrue(line, line.startsWith("USB КАБЕЛЬ: питание=ac данные=нет"))
        assertTrue(line, line.endsWith("вывод=NO_DATA"))
    }
}
