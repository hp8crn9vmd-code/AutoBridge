package com.autobridge.app.aa

/** A snapshot of the CarLife video queue for the bridge statistics (CarlifeLink.videoStats). */
class LinkVideoStats(
    /** Queue drain rate into USB, bytes/s (0 = not measured yet). */
    val drainBytesPerSec: Double,
    /** Video bytes in the queue / drain rate, ms. */
    val backlogMs: Long,
    val queueFrames: Int,
    val queueBytes: Long,
)

/**
 * Video queue drain rate into USB: video frame bytes over the write time (write+flush) in ~1 s windows, EWMA smoothing.
 * Time is taken from writing ALL packets (audio and commands share the channel with video), bytes - video only: this gives
 * the real channel throughput for video at the current mix. One thread (writer) writes, any thread reads.
 */
class DrainMeter(private val windowMs: Long = WINDOW_MS) {
    /** Bytes/s, 0 = not measured yet. */
    @Volatile var bytesPerSec = 0.0
        private set

    private var winStartMs = NEVER
    private var winVideoBytes = 0L
    private var winBusyNs = 0L

    fun onWrite(nowMs: Long, video: Boolean, bytes: Int, durNs: Long) {
        if (winStartMs == NEVER) winStartMs = nowMs
        if (video) winVideoBytes += bytes
        winBusyNs += durNs
        if (nowMs - winStartMs < windowMs) return
        if (winVideoBytes > 0 && winBusyNs >= MIN_BUSY_NS) {
            val sample = winVideoBytes * 1e9 / winBusyNs
            val old = bytesPerSec
            bytesPerSec = if (old <= 0) sample else ALPHA * sample + (1 - ALPHA) * old
        }
        winStartMs = nowMs
        winVideoBytes = 0
        winBusyNs = 0
    }

    private companion object {
        const val WINDOW_MS = 1000L
        const val ALPHA = 0.5
        const val MIN_BUSY_NS = 50_000_000L     // almost nothing was written in the window: the estimate is noisy, the previous one is left alone
        const val NEVER = Long.MIN_VALUE
    }
}

/** CarLife video queue limit and conversion of its length to time. Pure functions. */
object VideoQueueLimit {
    const val MAX_FRAMES = 30
    const val MAX_BACKLOG_MS = 500L

    /** Until the drain is measured. */
    const val UNMEASURED_MAX_BYTES = 512 * 1024L

    /** Lower bound of the byte limit: with a very slow drain a single IDR must not count as an overflow by itself. */
    const val MIN_BYTES = 64 * 1024L

    /** How long after an overflow it counts as pressure on the bitrate and with what backlog (see [policyBacklogMs]). */
    const val OVERFLOW_HOLD_MS = 1500L
    const val OVERFLOW_BACKLOG_MS = 1000.0

    /** Queue backlog in ms; 0 until the drain is measured. */
    fun backlogMs(queueBytes: Long, drainBytesPerSec: Double): Long =
        if (drainBytesPerSec > 0) (queueBytes * 1000 / drainBytesPerSec).toLong() else 0L

    /**
     * The queue is full: more than 30 video frames already waiting or their bytes exceed ~500 ms of drain. The new frame is not
     * counted: an empty queue always accepts any frame (a 160 KB IDR), otherwise the HU would not get a single one.
     */
    fun overflow(queueFrames: Int, queueBytes: Long, drainBytesPerSec: Double): Boolean {
        if (queueFrames > MAX_FRAMES) return true
        val limit = if (drainBytesPerSec > 0) maxOf((drainBytesPerSec * MAX_BACKLOG_MS / 1000).toLong(), MIN_BYTES) else UNMEASURED_MAX_BYTES
        return queueBytes > limit
    }

    /**
     * Backlog for the bitrate policy. The queue limit itself cuts the backlog (frames are not queued on overflow,
     * the backlog saws from zero to an IDR), and the EWMA of such a saw does not reach 300 ms. So a recent overflow
     * ([sinceOverflowMs] < [OVERFLOW_HOLD_MS]) counts as a backlog of at least [OVERFLOW_BACKLOG_MS].
     */
    fun policyBacklogMs(realMs: Long, sinceOverflowMs: Long): Double =
        if (sinceOverflowMs in 0 until OVERFLOW_HOLD_MS) maxOf(realMs.toDouble(), OVERFLOW_BACKLOG_MS) else realMs.toDouble()
}

/** Limiter of encoder IDR requests on queue overflow: no more than once every [minIntervalMs]. */
class IdrThrottle(private val minIntervalMs: Long = MIN_INTERVAL_MS) {
    private var lastMs = NEVER

    /** true = the request may be sent (the time is remembered); false = wait for the already requested or the nearest natural IDR. */
    fun tryRequest(nowMs: Long): Boolean {
        if (lastMs != NEVER && nowMs - lastMs < minIntervalMs) return false
        lastMs = nowMs
        return true
    }

    fun reset() {
        lastMs = NEVER
    }

    companion object {
        const val MIN_INTERVAL_MS = 1500L
        private const val NEVER = Long.MIN_VALUE
    }
}
