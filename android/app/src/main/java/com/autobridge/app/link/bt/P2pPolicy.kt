package com.autobridge.app.link.bt

/** What to do with the next TARGET_INFO from the head unit. */
enum class P2pOnTarget { START, RESTART, SKIP }

/** Pure logic for joining the head unit's P2P group, without android.*: checked by JVM tests. */
object P2pPolicy {
    /**
     * A new TARGET_INFO (the head unit sends it on every Bluetooth connect): already in the group - skip, the IP is given again on
     * IP_REQUEST; an attempt is running but not joined (BUSY, peer not found, Wi-Fi turned on later, the head unit changed its name) - start
     * again with the new details (h126). The same details and the attempt is younger than [freshMs] - leave it: rejoin asks for
     * TARGET_INFO every 5-10 s, and a restart on every answer broke the discovery and the pending invitation (h211, a tester on 21.10).
     */
    fun onTarget(active: Boolean, joined: Boolean, same: Boolean = false, ageMs: Long = Long.MAX_VALUE, freshMs: Long = 30_000L): P2pOnTarget = when {
        joined -> P2pOnTarget.SKIP
        active && same && ageMs < freshMs -> P2pOnTarget.SKIP
        active -> P2pOnTarget.RESTART
        else -> P2pOnTarget.START
    }

    /**
     * The head-unit group broke up while Bluetooth is alive (h211, Mazda G6S: reverse for longer than ~25 s): the head unit itself does not send TARGET_INFO
     * until it reconnects Bluetooth, which happens only after the car sleeps. Ask for it ourselves: after 2 s, 5 s, then
     * every 10 s; null - enough (~10 min without joining, the head unit clearly does not want to).
     */
    fun rejoinDelayMs(attempt: Int): Long? = when {
        attempt < 0 -> null
        attempt == 0 -> 2_000L
        attempt == 1 -> 5_000L
        attempt < REJOIN_ATTEMPTS -> 10_000L
        else -> null
    }

    /**
     * Requests for TARGET_INFO at seconds 2, 7, 17 and 27 are answered by the head unit, but the peer never appeared on air (the first 30-second
     * join attempt ended at ~32 s): the Desay G6S brings up Wi-Fi Direct only on a new Bluetooth connection (h211,
     * S23 23.10: 2 min of rejoin without a peer, after a BT reconnect the peer in 1.5 s; h185). At ~37 s we cut RFCOMM.
     */
    fun rejoinDropBt(attempt: Int): Boolean = attempt >= REJOIN_DROP_BT_AFTER

    const val REJOIN_ATTEMPTS = 60
    const val REJOIN_DROP_BT_AFTER = 4
}
