package com.autobridge.emulator.proto

/**
 * What the head unit measured in one session: frames, data rate, gaps, time to the first frame after START,
 * messages per channel. Times come from the caller (milliseconds of any monotonic clock).
 */
class Stats {
    var frames = 0L
        private set
    var bytes = 0L
        private set
    var idrFrames = 0L
        private set
    /** Longest pause between two video frames, ms. */
    var maxGapMs = 0L
        private set
    /** From VIDEO_ENCODER_START to the first frame of that start, ms; null before the first frame. */
    var firstFrameMs: Long? = null
        private set
    /** From the last resume (START after PAUSE) to its first frame, ms. */
    var resumeMs: Long? = null
        private set
    var framesWhilePaused = 0L
    var micBytes = 0L
    var decoderDrops = 0L

    private var startAt = 0L
    private var waitingFirst = false
    private var resumeAt = 0L
    private var newResume: Long? = null
    private var lastFrameAt = 0L
    private val rxCounts = IntArray(8)
    private val txCounts = IntArray(8)
    private val window = ArrayDeque<LongArray>()   // [time, bytes]

    fun startSent(now: Long) {
        startAt = now
        waitingFirst = true
    }

    /** START after a pause: measured separately, the first-frame time of the session stays. */
    fun resumeSent(now: Long) {
        resumeAt = now
    }

    /** The resume time measured by the latest frame, once. */
    fun takeResumeMs(): Long? = newResume.also { newResume = null }

    /** One frame arrived; returns the gap since the previous frame (0 for the first). */
    fun video(size: Int, idr: Boolean, now: Long): Long {
        frames++
        bytes += size
        if (idr) idrFrames++
        if (waitingFirst) {
            firstFrameMs = now - startAt
            waitingFirst = false
        }
        if (resumeAt > 0) {
            resumeMs = now - resumeAt
            newResume = resumeMs
            resumeAt = 0
        }
        val gap = if (lastFrameAt == 0L) 0L else now - lastFrameAt
        if (gap > maxGapMs) maxGapMs = gap
        lastFrameAt = now
        window.addLast(longArrayOf(now, size.toLong()))
        trim(now)
        return gap
    }

    fun rx(chan: Int, type: Int) {
        if (chan in rxCounts.indices) rxCounts[chan]++
    }

    fun tx(chan: Int) {
        if (chan in txCounts.indices) txCounts[chan]++
    }

    fun received(chan: Int): Int = if (chan in rxCounts.indices) rxCounts[chan] else 0
    fun sent(chan: Int): Int = if (chan in txCounts.indices) txCounts[chan] else 0

    /** Frames per second over the last [WINDOW_MS]. */
    fun fps(now: Long): Double {
        trim(now)
        if (window.size < 2) return 0.0
        val span = now - window.first()[0]
        return if (span <= 0) 0.0 else (window.size - 1) * 1000.0 / maxOf(span, 1000L)
    }

    /** Video data rate over the last [WINDOW_MS], kbit/s. */
    fun kbps(now: Long): Int {
        trim(now)
        if (window.isEmpty()) return 0
        val span = maxOf(now - window.first()[0], 1000L)
        return (window.sumOf { it[1] } * 8 / span).toInt()
    }

    /** Milliseconds since the last frame; null before the first. */
    fun sinceLastFrame(now: Long): Long? = if (lastFrameAt == 0L) null else now - lastFrameAt

    private fun trim(now: Long) {
        while (window.isNotEmpty() && now - window.first()[0] > WINDOW_MS) window.removeFirst()
    }

    companion object {
        const val WINDOW_MS = 3000L
    }
}
