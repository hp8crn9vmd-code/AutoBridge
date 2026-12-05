package com.autobridge.app.aa

/**
 * Where desktop navigator prompts go (our own Car App host, shadow AA): the desktop bridge (AaBridgeCore),
 * then the regular MetaRelay -> NAVI_NEXT_TURN_INFO to the HU. BridgeService sets it for the duration of a desktop session.
 */
object DesktopNavHints {
    @Volatile var target: AaMetaSink? = null
}
