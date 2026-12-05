package com.autobridge.app.ui

import com.autobridge.app.aa.BridgeMode

/** Which onboarding steps run for the selected mode and in what order. No Android: checked by tests. */
object OnboardingPath {
    /**
     * Own launcher: developer mode and activation, then the common steps without the Android Auto HU server. Notifications before
     * activation: the pairing code is entered in a notification, otherwise the permission request pops up in the middle of the activation step.
     */
    val LAUNCHER = listOf(
        StepId.DEVMODE, StepId.NOTIF, StepId.ACTIVATE, StepId.BACKGROUND,
        StepId.MIC, StepId.BLUETOOTH, StepId.LOCATION, StepId.FIRST, StepId.CAR,
    )

    /** Steps that exist only on the launcher path. */
    private val LAUNCHER_ONLY = setOf(StepId.DEVMODE, StepId.ACTIVATE)

    /** The whole path; mode selection first if "Own launcher" mode is available at all (Android 13+). */
    fun full(mode: BridgeMode, desktopSupported: Boolean): List<StepId> =
        (if (desktopSupported) listOf(StepId.MODE) else emptyList()) + LAUNCHER   // AutoBridge: the Android Auto path was removed, there is one path

    /** Debug (--es step devmode|activate): the launcher step opens even with Android Auto saved, the settings themselves are not touched. */
    fun modeFor(stored: BridgeMode, startAt: StepId?): BridgeMode =
        if (startAt in LAUNCHER_ONLY) BridgeMode.DESKTOP else stored

    /**
     * Display queue: on the first run completed steps are skipped (developer mode already on, activation already done,
     * mode already chosen), on a repeat run all are shown. [keep] stays in the queue even if completed.
     */
    fun queue(mode: BridgeMode, desktopSupported: Boolean, showAll: Boolean, isDone: (StepId) -> Boolean, keep: StepId? = null): List<StepId> =
        full(mode, desktopSupported).filter { showAll || it == keep || !isDone(it) }

    /** "Step n of N" for step [id] in list [ids]; not in the list - the first. */
    fun progress(ids: List<StepId>, id: StepId): Pair<Int, Int> = (ids.indexOf(id) + 1).coerceAtLeast(1) to ids.size
}
