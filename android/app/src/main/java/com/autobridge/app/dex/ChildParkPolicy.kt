package com.autobridge.app.dex

/**
 * Which car windows keep their app display through a disconnect, and for how long (ADR 0144). Pure logic.
 *
 * The app window and the navigator window are kept: the user comes back to the same chat, video or route. The
 * assistant window is not: a voice request belongs to the moment it was made.
 */
object ChildParkPolicy {
    const val SLOT_APP = "app"
    const val SLOT_NAV = "nav"
    /** A parked display is closed after this long without a new car session. */
    const val PARK_MS = 10 * 60_000L

    fun eligible(slot: String?, launchedPackage: String?): Boolean =
        (slot == SLOT_APP || slot == SLOT_NAV) && !launchedPackage.isNullOrEmpty()

    fun expired(parkedAt: Long, now: Long): Boolean = now - parkedAt >= PARK_MS

    /** A slot name from the client: short and plain, never a display id. */
    fun requireSlot(slot: String) {
        require(slot.length in 1..16 && slot.all { it in 'a'..'z' }) { "Неверное имя окна" }
    }
}
