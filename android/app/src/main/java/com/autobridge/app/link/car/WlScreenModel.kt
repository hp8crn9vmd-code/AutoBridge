package com.autobridge.app.link.car

/** Which variant of the "Over the air" section to show. CHOOSE - method choice; SETUP - "Set up once"; READY - everything set, stage OFF; STATE - a card with steps; BOX_WAIT - a compact "Waiting for the box". */
enum class WlKind { CHOOSE, SETUP, READY, STATE, BOX_WAIT }

enum class WlTitle { WAITING_CAR, CONNECTED, CONNECTING, HOTSPOT_OFF, NO_BOX_WIFI }

/** The dot colour at the title: pri / ok / warn. */
enum class WlDot { PRI, OK, WARN }

enum class WlStep { BT_CAR, WIFI_DIRECT, JOIN_CAR_WIFI, HOTSPOT, CAR_IN_NET, BT_BOX, WIFI_BOX, CAR_LIVE }

enum class WlStepState { DONE, ACTIVE, WAIT, ERROR }

enum class WlMain { NONE, PICK_CAR, PICK_BOX, FLASH_BOX, SAVE_NET, WAIT_WIFI, CONNECT_BOX, HOTSPOT_ON, OPEN_WIFI }

/** An outlined button under the main one (except "Stop"). */
enum class WlSecondary { NONE, ALREADY_FLASHED, RESTORE_STOCK }

/** What to draw. The renderer reads only this (plus names and texts that are not here: the device, SSID, CarLifeState.wireless). */
data class WlScreen(
    val kind: WlKind,
    val mode: WlMode,
    /** The line "Car/Network/Box remembered · name · Forget". */
    val deviceRow: Boolean = false,
    val title: WlTitle? = null,
    val dot: WlDot = WlDot.PRI,
    val steps: List<Pair<WlStep, WlStepState>> = emptyList(),
    val main: WlMain = WlMain.NONE,
    val stop: Boolean = false,
    /** The box is flashed but not chosen: a "Box flashed · name" line on top, shorter steps. */
    val flashedRow: Boolean = false,
    val secondary: WlSecondary = WlSecondary.NONE,
)

/** Pure logic of the "Over the air" screen, without android.*: checked by JVM tests. */
object WlScreenLogic {
    /**
     * [choosing] - the person pressed "Change". [deviceSet] - a car (P2P) or a box (BOX) is chosen, [netSet] - the car network is set,
     * [btNear] - the remembered car's Bluetooth is connected (the box is not checked: it has no audio profiles), [hotspotUp] - the phone hotspot is on,
     * [flashed] - the box is flashed with our firmware (`WlModePrefs.flashed()`); checked only in BOX mode while no box is chosen.
     */
    fun screen(
        mode: WlMode,
        choosing: Boolean,
        stage: WlStage,
        deviceSet: Boolean,
        netSet: Boolean,
        btNear: Boolean,
        hotspotUp: Boolean,
        flashed: Boolean = false,
    ): WlScreen {
        if (mode == WlMode.NONE || choosing) return WlScreen(WlKind.CHOOSE, mode)
        val off = stage == WlStage.OFF
        val up = stage == WlStage.UP
        // the link between the phone and the car: the Wi-Fi Direct group, the car network
        val link = when (stage) {
            WlStage.LINK, WlStage.UP -> WlStepState.DONE
            WlStage.WAIT -> WlStepState.ACTIVE
            else -> WlStepState.WAIT
        }
        val live = if (up) WlStepState.DONE else WlStepState.WAIT
        val waiting = if (up) WlTitle.CONNECTED else WlTitle.WAITING_CAR
        val dot = if (up) WlDot.OK else WlDot.PRI
        fun state(title: WlTitle, steps: List<Pair<WlStep, WlStepState>>, d: WlDot = dot, main: WlMain = WlMain.NONE) =
            WlScreen(WlKind.STATE, mode, deviceRow = mode != WlMode.HOTSPOT, title = title, dot = d, steps = steps, main = main, stop = true)
        return when (mode) {
            WlMode.P2P -> when {
                !deviceSet -> WlScreen(WlKind.SETUP, mode, main = WlMain.PICK_CAR)
                off -> WlScreen(WlKind.READY, mode, deviceRow = true, main = WlMain.WAIT_WIFI)
                else -> state(waiting, listOf(
                    WlStep.BT_CAR to if (btNear) WlStepState.DONE else WlStepState.WAIT,
                    WlStep.WIFI_DIRECT to link,
                    WlStep.CAR_LIVE to live,
                ))
            }
            WlMode.CAR_WIFI -> when {
                !netSet -> WlScreen(WlKind.SETUP, mode, main = WlMain.SAVE_NET)
                off -> WlScreen(WlKind.READY, mode, deviceRow = true, main = WlMain.WAIT_WIFI)
                else -> state(waiting, listOf(WlStep.JOIN_CAR_WIFI to link, WlStep.CAR_LIVE to live))
            }
            WlMode.HOTSPOT -> when {
                off -> WlScreen(WlKind.SETUP, mode, main = WlMain.WAIT_WIFI)
                hotspotUp || up -> state(waiting, listOf(
                    WlStep.HOTSPOT to WlStepState.DONE,
                    WlStep.CAR_IN_NET to if (up) WlStepState.DONE else WlStepState.ACTIVE,
                    WlStep.CAR_LIVE to live,
                ))
                else -> state(WlTitle.HOTSPOT_OFF, listOf(
                    WlStep.HOTSPOT to WlStepState.ERROR,
                    WlStep.CAR_IN_NET to WlStepState.WAIT,
                    WlStep.CAR_LIVE to WlStepState.WAIT,
                ), WlDot.WARN, WlMain.HOTSPOT_ON)
            }
            else -> when {      // BOX
                !deviceSet && !flashed -> WlScreen(WlKind.SETUP, mode, main = WlMain.FLASH_BOX, secondary = WlSecondary.ALREADY_FLASHED)
                !deviceSet -> WlScreen(WlKind.SETUP, mode, main = WlMain.PICK_BOX, flashedRow = true, secondary = WlSecondary.RESTORE_STOCK)
                stage == WlStage.OFF || stage == WlStage.WAIT -> WlScreen(
                    WlKind.BOX_WAIT, mode, deviceRow = true,
                    main = if (off) WlMain.CONNECT_BOX else WlMain.NONE, stop = !off,
                )
                stage == WlStage.NO_LINK -> state(WlTitle.NO_BOX_WIFI, listOf(
                    WlStep.BT_BOX to WlStepState.DONE,
                    WlStep.WIFI_BOX to WlStepState.ERROR,
                    WlStep.CAR_LIVE to WlStepState.WAIT,
                ), WlDot.WARN, WlMain.OPEN_WIFI)
                else -> state(if (up) WlTitle.CONNECTED else WlTitle.CONNECTING, listOf(
                    WlStep.BT_BOX to WlStepState.DONE,
                    WlStep.WIFI_BOX to WlStepState.DONE,
                    WlStep.CAR_LIVE to if (up) WlStepState.DONE else WlStepState.ACTIVE,
                ))
            }
        }
    }

    /** Whether this screen needs the [CarBtState.check] answer: otherwise Bluetooth is not polled. */
    fun needsBt(mode: WlMode, deviceSet: Boolean, stage: WlStage): Boolean = deviceSet && when (mode) {
        WlMode.P2P -> stage != WlStage.OFF
        else -> false
    }
}
