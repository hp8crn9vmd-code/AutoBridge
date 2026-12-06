package com.autobridge.app.aa

/** Transcoder feed queue element: an AA frame or a feed thread command. */
sealed class FeedItem {
    class Frame(val annexB: ByteArray, val ptsUs: Long, val idr: Boolean, val atNs: Long) : FeedItem()
    class Config(val annexB: ByteArray) : FeedItem()
    object Reset : FeedItem()
    object Stop : FeedItem()
}

enum class Offer { ACCEPTED, DROPPED_FULL, DROPPED_GATED }

/**
 * Queue between the AA thread and the decoder feed thread (pure JVM logic). Input never blocks.
 * Frames are limited to [maxFrames]: on overflow the frame is lost and the queue "closes" until the next IDR
 * (P frames without a reference are useless to the decoder). An IDR is self-sufficient: it displaces all waiting frames
 * (commands stay in place), lifts the closure and always passes. Commands ([post]) are never refused.
 * One consumer ([take]), several producers.
 */
class FeedQueue(private val maxFrames: Int = DEFAULT_MAX_FRAMES) {
    private val items = ArrayDeque<FeedItem>()
    private var frames = 0
    private var gated = false
    private var maxSeen = 0
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") // java.lang.Object for wait/notifyAll
    private val mon = Object()

    val pendingFrames: Int get() = synchronized(mon) { frames }

    /** Maximum frame depth since the last [resetMaxPending] (no reset). */
    val maxPendingSeen: Int get() = synchronized(mon) { maxSeen }

    /** Returns the maximum depth since the previous call and restarts the window from the current depth. */
    fun resetMaxPending(): Int = synchronized(mon) {
        val m = maxSeen
        maxSeen = frames
        m
    }

    fun offerFrame(f: FeedItem.Frame): Offer = synchronized(mon) {
        if (gated && !f.idr) return Offer.DROPPED_GATED
        if (f.idr) {
            if (frames > 0) {
                items.removeAll { it is FeedItem.Frame }
                frames = 0
            }
            gated = false
        } else if (frames >= maxFrames) {
            gated = true
            return Offer.DROPPED_FULL
        }
        items.addLast(f)
        frames++
        if (frames > maxSeen) maxSeen = frames
        mon.notifyAll()
        Offer.ACCEPTED
    }

    /** Config/Reset/Stop: always appended to the tail, regardless of fill. */
    fun post(cmd: FeedItem) {
        require(cmd !is FeedItem.Frame) { "кадры - через offerFrame" }
        synchronized(mon) {
            items.addLast(cmd)
            mon.notifyAll()
        }
    }

    /** Waits for an element up to [timeoutMs] ms; null - timeout (or thread interrupt). */
    fun take(timeoutMs: Long): FeedItem? = synchronized(mon) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (items.isEmpty()) {
            val leftNs = deadline - System.nanoTime()
            if (leftNs <= 0) return null
            try {
                mon.wait(leftNs / 1_000_000L, (leftNs % 1_000_000L).toInt())
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
        val x = items.removeFirst()
        if (x is FeedItem.Frame) frames--
        x
    }

    /** Drop everything and lift the closure. */
    fun clear() = synchronized(mon) {
        items.clear()
        frames = 0
        gated = false
    }

    companion object {
        /**
         * ~0.5 s at 30 fps. The decoder is created in 80-300 ms (at 60 fps that is up to 18 frames), and those frames must wait
         * for it rather than trigger an IDR request to AA on every start. With 4 frames a burst of 10 frames overflowed the queue
         * right during createDecoder (transcode_test burst, 23.10.2026).
         */
        const val DEFAULT_MAX_FRAMES = 16
    }
}
