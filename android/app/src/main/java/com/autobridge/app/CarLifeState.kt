package com.autobridge.app

import com.autobridge.app.aa.AaDensity
import com.autobridge.app.aa.VideoGeometry

/** State for the screen; the service and the session write it, the activity reads it (one process). */
object CarLifeState {
    @Volatile var status: String = "не запущено"
    @Volatile var accessory: String = "-"
    @Volatile var protocol: String = "-"
    @Volatile var auth: String = "-"
    @Volatile var video: String = "-"
    @Volatile var touch: String = "-"

    /** The video mode of the current/last session (actual, accounting for passthrough); null - there was no session. */
    @Volatile var videoMode: VideoGeometry? = null

    /** The manual AA DPI of the same session (AaDensity.AUTO = the mode's density). */
    @Volatile var densityOverride: Int = AaDensity.AUTO
    @Volatile var running: Boolean = false
    /** Video in three columns "head unit asked / applied / measured" ([VideoReport]); null - no session with video. */
    @Volatile var report: VideoReport? = null

    /** The current session runs over Wi-Fi (TCP), not the cable; false - no session or it is over USB. */
    @Volatile var wirelessSession: Boolean = false

    /** The head unit from HU_INFO: "manufacturer model" and carlifeversion (the launcher's "System" section); null - not received yet. */
    @Volatile var huName: String? = null
    @Volatile var huCarlifeVersion: String? = null

    /** STATISTIC_INFO: channel and versionName - a fallback head-unit name when HU_INFO is empty (Honda Vezel). */
    @Volatile var huChannel: String? = null

    /** The head-unit screen whose desktop settings are in effect now (ADR 0090); null - not known yet. */
    @Volatile var screenLabel: String? = null
    @Volatile var huStatVersion: String? = null

    /** The last themeModes from CHANGE_MD_THEME (0 day, 1 night, 2 auto); null - the head unit has not sent it. The launcher's "Auto" theme. */
    @Volatile var huTheme: Int? = null

    /** Wireless (beta, branch B): what is going on now, for the screen; null - the mode is not on. */
    @Volatile var wireless: String? = null

    /** The wireless stage for the screen (BridgeService writes it; UP for the box - CarLifeSession on HU_PROTOCOL_VERSION). */
    @Volatile var wlStage: com.autobridge.app.link.car.WlStage = com.autobridge.app.link.car.WlStage.OFF

    /** "Dongle" mode is on: the service listens on :7250 (written by BridgeService). The status goes to [wireless]. */
    @Volatile var dongle: Boolean = false

    /** The branch A Bluetooth probe: what the head unit sent over the `carlife` RFCOMM; null - the probe did not run. */
    @Volatile var btProbe: String? = null

    /** Wireless auto mode: the chosen car is near over Bluetooth (written by BridgeService). */
    @Volatile var carAuto: Boolean = false

    /** The car Wi-Fi network request: idle / requesting / available / unavailable (written by BridgeService). */
    @Volatile var carNet: String = "idle"

    fun resetSession() {
        protocol = "-"
        auth = "-"
        video = "-"
        touch = "-"
        report = null
        screenLabel = null
    }

    fun summary(): String =
        "статус: $status\nаксессуар: $accessory\nпротокол: $protocol\nauth: $auth\nвидео: $video\nтач: $touch" +
            (wireless?.let { "\nбеспровод: $it" } ?: "")
}
