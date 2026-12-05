// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.dex

/** Why a desktop source ended; the host decides whether a recovery attempt is worth making. */
enum class DesktopFailure {
    HELPER_UNAVAILABLE,
    /** h1598: the VDM host died together with adbd (vivo, on every screen-off); the desktop is recreated both over Wi-Fi and with the screen off. */
    VDM_HOST_RESTARTING,
    OTHER,
}
