package com.autobridge.app.aa

/**
 * Honda 20772122 (h1235): the HU resets USB after an IDR ≥ ~605 KiB, the bitrate does not bound IDR size. An IDR larger than [limit]
 * does not go to the HU: request a new one, P-frames without a reference IDR are dropped until an IDR that fits arrives.
 */
class IdrSizeGuard(private val limit: Int) {
    enum class Verdict { SEND, DROP_REQUEST_IDR, DROP }

    private var waiting = false

    /** How many P-frames were dropped during the last wait; read right after leaving it. */
    var lastDroppedP = 0
        private set
    private var droppedP = 0

    /** true if the previous decision ended the wait (an IDR that fits arrived). */
    var justRecovered = false
        private set

    fun decide(size: Int, idr: Boolean): Verdict {
        justRecovered = false
        if (idr) {
            if (size > limit) {
                waiting = true
                return Verdict.DROP_REQUEST_IDR
            }
            if (waiting) {
                waiting = false
                justRecovered = true
                lastDroppedP = droppedP
                droppedP = 0
            }
            return Verdict.SEND
        }
        if (!waiting) return Verdict.SEND
        droppedP++
        return Verdict.DROP
    }

    fun reset() {
        waiting = false
        droppedP = 0
        justRecovered = false
    }
}
