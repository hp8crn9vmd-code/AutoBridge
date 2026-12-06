package com.autobridge.app.aa

/**
 * Frame-rate cap from link congestion (ADR 0142). [BitratePolicy] lowers the bitrate when the video queue grows, but a
 * frame still costs a fixed share of the link and of the head unit's decoder. When the queue keeps growing anyway
 * (or the write to the head unit hangs, or bridge audio is refused because the shared queue is full), fewer frames
 * per second clear it faster than a lower bitrate alone, and the head unit stops falling behind before EIO.
 *
 * Down one step after [DOWN_AFTER_MS] of congestion (at once on a hanging write or repeated audio refusal), at most
 * once per [DOWN_GAP_MS]. Back up one step after [UP_AFTER_MS] of a clear queue, no sooner than [UP_GAP_MS] after the
 * last change and [AUDIO_QUIET_MS] after the last audio refusal. Never above the ceiling (the head unit's or the
 * setting's frame rate). Pure logic: the caller supplies time; not thread-safe, called from one thread.
 */
class CongestionFps(ceiling: Int) {
    /** Current cap, frames per second; starts at the ceiling (no cap) and follows it down. */
    var current = ceiling.coerceIn(1, MAX_FPS)
        private set
    /** Steps down for congestion in the session. */
    var downs = 0
        private set
    /** What the last change was for, for the log line. */
    var lastReason = ""
        private set

    private var congestedSince = NEVER
    private var clearSince = NEVER
    private var lastChange = NEVER
    private var lastAudioRefusal = NEVER

    /**
     * The next sample: [backlogMs] video queued ahead of a new frame, [stalled] the write to the head unit hangs (LINK
     * WEAK), [audioRefused] bridge audio was refused since the last sample, [ceiling] the frame rate wanted without
     * congestion. Returns the new cap when it changed, otherwise null.
     */
    fun update(now: Long, backlogMs: Long, stalled: Boolean, audioRefused: Boolean, ceiling: Int): Int? {
        val top = ceiling.coerceIn(1, MAX_FPS)
        // the ceiling itself is applied by the caller (min with it): follow it down without reporting a change
        if (current > top) current = top
        val audioAgain = audioRefused && lastAudioRefusal != NEVER && now - lastAudioRefusal <= AUDIO_REPEAT_MS
        if (audioRefused) lastAudioRefusal = now
        val urgent = stalled || audioAgain
        if (urgent || backlogMs >= DOWN_BACKLOG_MS) {
            clearSince = NEVER
            if (congestedSince == NEVER) congestedSince = now
            if (!urgent && now - congestedSince < DOWN_AFTER_MS) return null
            if (lastChange != NEVER && now - lastChange < DOWN_GAP_MS) return null
            val target = STEPS.lastOrNull { it < current } ?: return null
            val why = when {
                stalled -> "запись в ГУ висит"
                audioAgain -> "аудио не помещается в очередь"
                else -> "бэклог $backlogMs мс дольше ${DOWN_AFTER_MS} мс"
            }
            downs++
            return change(target, now, why)
        }
        congestedSince = NEVER
        if (backlogMs > UP_BACKLOG_MS) {
            clearSince = NEVER
            return null
        }
        if (clearSince == NEVER) clearSince = now
        if (current >= top || now - clearSince < UP_AFTER_MS) return null
        if (lastChange != NEVER && now - lastChange < UP_GAP_MS) return null
        if (lastAudioRefusal != NEVER && now - lastAudioRefusal < AUDIO_QUIET_MS) return null
        val target = minOf(top, STEPS.firstOrNull { it > current } ?: top)
        return change(target, now, "очередь пуста ${(now - clearSince) / 1000} с")
    }

    private fun change(fps: Int, now: Long, why: String): Int? {
        if (fps == current) return null
        current = fps
        lastChange = now
        lastReason = why
        return fps
    }

    companion object {
        const val MAX_FPS = 60
        val STEPS = intArrayOf(10, 15, 20, 24, 30, 45, 60)
        const val DOWN_BACKLOG_MS = 150L
        const val UP_BACKLOG_MS = 50L
        const val DOWN_AFTER_MS = 500L
        const val DOWN_GAP_MS = 1_000L
        const val UP_AFTER_MS = 3_000L
        const val UP_GAP_MS = 3_000L
        const val AUDIO_REPEAT_MS = 2_000L
        const val AUDIO_QUIET_MS = 10_000L
        private const val NEVER = Long.MIN_VALUE
    }
}
