package com.autobridge.app.ui

import com.autobridge.app.aa.BridgeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingPathTest {
    private val none: (StepId) -> Boolean = { false }

    @Test
    fun launcherPathSkipsAaSteps() {
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, false, none)
        assertEquals(
            listOf(
                StepId.MODE, StepId.DEVMODE, StepId.NOTIF, StepId.ACTIVATE, StepId.BACKGROUND,
                StepId.MIC, StepId.BLUETOOTH, StepId.LOCATION, StepId.FIRST, StepId.CAR,
            ),
            q,
        )
    }

    @Test
    fun noModeStepWithoutChoice() {
        // AutoBridge: there is no mode choice (desktopOk = false on the screen) - the launcher path without the MODE step, "of 9"
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, false, false, none)
        assertEquals(OnboardingPath.LAUNCHER, q)
        assertFalse(StepId.MODE in q)
    }

    @Test
    fun developerModeAlreadyOnIsSkippedOnFirstRun() {
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, false, { it == StepId.DEVMODE })
        assertFalse(StepId.DEVMODE in q)
        assertEquals(StepId.NOTIF, q[1])
        // the step number is counted in order without the skipped one
        assertEquals(3 to 9, OnboardingPath.progress(q, StepId.ACTIVATE))
    }

    @Test
    fun rerunShowsDoneSteps() {
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, true, { true })
        assertEquals(OnboardingPath.full(BridgeMode.DESKTOP, true), q)
    }

    @Test
    fun resumesAfterActivationRestart() {
        // activation restarts the app: mode marked, developer mode on, access granted - move on
        val done = setOf(StepId.MODE, StepId.DEVMODE, StepId.NOTIF, StepId.ACTIVATE)
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, false, { it in done })
        assertEquals(StepId.BACKGROUND, q.first())
    }

    @Test
    fun keptStepStaysEvenIfDone() {
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, false, { true }, keep = StepId.MODE)
        assertEquals(listOf(StepId.MODE), q)
    }

    @Test
    fun launcherStepsOpenFromDebugCommandEvenWithAaStored() {
        assertEquals(BridgeMode.DESKTOP, OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, StepId.DEVMODE))
        assertEquals(BridgeMode.DESKTOP, OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, StepId.ACTIVATE))
        assertEquals(BridgeMode.ANDROID_AUTO, OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, StepId.MODE))
        assertEquals(BridgeMode.ANDROID_AUTO, OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, null))
        // and the step does not drop out when it is already done (developer mode on a debug phone)
        val mode = OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, StepId.DEVMODE)
        val q = OnboardingPath.queue(mode, true, false, { true }, keep = StepId.DEVMODE)
        assertTrue(StepId.DEVMODE in q)
    }

    @Test
    fun progressCountsByPath() {
        val launcher = OnboardingPath.full(BridgeMode.DESKTOP, true)
        assertEquals(1 to 10, OnboardingPath.progress(launcher, StepId.MODE))
        assertEquals(4 to 10, OnboardingPath.progress(launcher, StepId.ACTIVATE))
        assertEquals(10 to 10, OnboardingPath.progress(launcher, StepId.CAR))
        assertEquals(1 to 9, OnboardingPath.progress(OnboardingPath.LAUNCHER, StepId.MODE))      // not in the path - the first
    }

    @Test
    fun everyPathStepHasInfo() {
        for (id in OnboardingPath.full(BridgeMode.DESKTOP, true)) {
            assertNotNull(id.key, Readiness.info(id))
        }
        assertEquals(setOf("mode", "devmode", "activate"), Readiness.EXTRA_STEPS.map { it.id.key }.toSet())
    }
}
