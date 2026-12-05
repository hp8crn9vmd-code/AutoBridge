package com.autobridge.app.link

/**
 * ADR 0121: the USB session closed with a read/write error while the cable is in place (accessory in the list, permission granted) -
 * open the accessory again without waiting for a new USB_ACCESSORY_ATTACHED, which will not come without the head unit reconnecting.
 * At most [DELAYS_MS].size attempts in a row; a session that lived [STABLE_MS] restores the budget. Main thread only.
 */
class UsbReopenPolicy(private val now: () -> Long) {
    private var used = 0
    private var startedAt = 0L

    fun sessionStarted() { startedAt = now() }

    /** Cable physically pulled or Stop: the next connection starts with the full budget. */
    fun reset() { used = 0; startedAt = 0L }

    /** In how many ms to try again; null - do not try. */
    fun onClosed(stopRequested: Boolean, physicallyDetached: Boolean): Long? {
        if (startedAt != 0L && now() - startedAt >= STABLE_MS) used = 0
        startedAt = 0L
        if (stopRequested || physicallyDetached || used >= DELAYS_MS.size) return null
        return DELAYS_MS[used++]
    }

    /** The attempt moment: no session yet, the cable and the permission are in place. */
    fun shouldFire(stopRequested: Boolean, physicallyDetached: Boolean, sessionActive: Boolean, accessoryReady: Boolean) =
        !stopRequested && !physicallyDetached && !sessionActive && accessoryReady

    companion object {
        val DELAYS_MS = longArrayOf(1_500, 4_000, 10_000)
        const val STABLE_MS = 20_000L
    }
}
