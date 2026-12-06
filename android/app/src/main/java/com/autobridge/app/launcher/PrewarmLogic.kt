package com.autobridge.app.launcher

/**
 * Pre-launch of the dock apps when the car connects (ADR 0140): each app is started once, hidden, into the car app window,
 * so the first dock tap only brings its task to the front. Pure logic.
 */
object PrewarmLogic {
    /** Wait after the launcher is ready before the first pre-launch: the connection's own work goes first. */
    const val START_DELAY_MS = 3000L
    /** Pause between two pre-launches. */
    const val GAP_MS = 1000L
    /** Below this much free phone memory nothing more is pre-launched: Android would start killing apps for it. */
    const val MIN_AVAIL_MB = 800L
    /** While the head unit is not reading, the next pre-launch is retried this much later, at most [WEAK_RETRIES] times. */
    const val WEAK_RETRY_MS = 2000L
    const val WEAK_RETRIES = 15

    /**
     * Keys to pre-launch, in dock order, each once: not the navigator (its own window starts with the connection), not
     * [excluded] packages (they handed their screen to another app, ADR 0137: their launch opens that app, e.g. a voice
     * assistant, which must not start unseen).
     */
    fun queue(dock: List<AppRef>, navigatorPkg: String?, excluded: Set<String>): List<String> =
        dock.filter { it.pkg != navigatorPkg && it.pkg !in excluded }.map { it.key }.distinct()

    /** Go on with the next pre-launch: the user has not opened an app yet and the phone has memory to spare. */
    fun mayContinue(userOpened: Boolean, memLow: Boolean?, availMb: Long?): Boolean =
        !userOpened && memLow != true && (availMb == null || availMb >= MIN_AVAIL_MB)

    /** What to do next: the link is weak - wait (until the retries run out, then stop), otherwise [mayContinue]. */
    enum class Next { GO, WAIT, STOP }

    fun next(userOpened: Boolean, memLow: Boolean?, availMb: Long?, linkWeak: Boolean, waits: Int): Next = when {
        !mayContinue(userOpened, memLow, availMb) -> Next.STOP
        linkWeak -> if (waits < WEAK_RETRIES) Next.WAIT else Next.STOP
        else -> Next.GO
    }
}
