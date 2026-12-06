package com.autobridge.app

/**
 * TCP6 has independent TCP streams and therefore no cross-channel delivery barrier.
 * Only negotiate on a fresh session with no nonempty non-CMD traffic. The CMD FIFO
 * orders RSA/AES/READY; a valid encrypted video INIT from the receiver is evidence
 * that READY was processed. Until then, refuse non-CMD payloads rather than queue
 * stale media. Empty heartbeats have no cipher transition and remain compatible.
 */
internal class CarLifeTcp6EncryptionGate {
    enum class State { CLEAR, NEGOTIATING, WAIT_INIT, OPEN, CLOSED }

    @Volatile var state = State.CLEAR
        private set
    private var clearPayloadSeen = false

    @Synchronized fun observeClearPayload(channel: Int, size: Int) {
        if (state == State.CLEAR && channel != Ch.CMD && size > 0) clearPayloadSeen = true
    }

    @Synchronized fun begin(): Boolean {
        if (state != State.CLEAR || clearPayloadSeen) return false
        state = State.NEGOTIATING
        return true
    }

    @Synchronized fun acknowledged(): Boolean {
        if (state != State.NEGOTIATING) return false
        state = State.WAIT_INIT
        return true
    }

    @Synchronized fun videoInit(): Boolean {
        if (state != State.WAIT_INIT) return false
        state = State.OPEN
        return true
    }

    fun allowsOutgoing(channel: Int, size: Int): Boolean = when (state) {
        State.CLOSED -> false
        State.NEGOTIATING, State.WAIT_INIT -> channel == Ch.CMD || size == 0
        else -> true
    }

    /** No cross-socket input may be dispatched before the encrypted video INIT.
     * A WAIT_INIT packet can overtake CMD on the network: discard it, never inject it.
     */
    fun allowsIncoming(channel: Int, size: Int): Boolean = allowsOutgoing(channel, size)

    @Synchronized fun close() { state = State.CLOSED }
}
