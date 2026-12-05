package com.autobridge.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectScreenTest {
    @Test
    fun progressCaptionsAreHiddenActionsAreShown() {
        ConnectScreen.routineTexts = listOf("Starting the desktop…", "Desktop %1\$d×%2\$d is ready, waiting for video…",
            "Restoring the desktop (%1\$d/3)…")
        assertTrue(ConnectScreen.isRoutine(""))
        assertTrue(ConnectScreen.isRoutine("Starting the desktop…"))
        assertTrue(ConnectScreen.isRoutine("Desktop 1280×720 is ready, waiting for video…"))
        assertTrue(ConnectScreen.isRoutine("Restoring the desktop (2/3)…"))
        assertFalse(ConnectScreen.isRoutine("Unlock the phone"))
        assertFalse(ConnectScreen.isRoutine("Restore stopped. Check USB, desktop access and unlock the phone"))
        assertFalse(ConnectScreen.isRoutine("Starting the desktop… failed"))
    }
}
