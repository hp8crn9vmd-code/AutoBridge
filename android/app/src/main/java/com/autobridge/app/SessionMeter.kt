package com.autobridge.app

/**
 * Stage 2 measurements of the plan (ADR 0103), pure logic: time comes as a parameter.
 *
 * [TouchToFrame]: from a head-unit touch DOWN to the next H.264 frame sent to the head unit. The desktop is static (ADR 0097), frames
 * go only on changes, so this is close to "touch -> on-screen response" from the phone's side (without the head-unit decoder).
 */
class TouchToFrame(private val window: Int = 64) {
    data class Stats(val count: Int, val medianMs: Long, val p95Ms: Long, val maxMs: Long, val slow: Int = 0, val total: Int = count)

    private var pendingAt = NEVER
    private val samples = LongArray(window)
    private var size = 0
    private var next = 0
    /** Session totals (the window holds only the last [window]): all measured touches and those over [SLOW_MS]. */
    private var total = 0
    private var slow = 0

    /** DOWN; while waiting for a frame, new touches do not move the measurement. */
    @Synchronized fun onTouchDown(nowMs: Long) {
        if (pendingAt == NEVER) pendingAt = nowMs
    }

    /** A frame went to the head unit. Longer than [MAX_MS] - the touch changed nothing on screen, not counted. */
    @Synchronized fun onFrame(nowMs: Long) {
        if (pendingAt == NEVER) return
        val d = nowMs - pendingAt
        pendingAt = NEVER
        if (d < 0 || d > MAX_MS) return
        total++
        if (d >= SLOW_MS) slow++
        samples[next] = d
        next = (next + 1) % window
        if (size < window) size++
    }

    @Synchronized fun stats(): Stats? {
        if (size == 0) return null
        val s = samples.copyOf(size).also { it.sort() }
        return Stats(size, s[size / 2], s[minOf(size - 1, size * 95 / 100)], s[size - 1], slow, total)
    }

    companion object {
        const val MAX_MS = 2_000L
        /** A response this slow feels like the screen did not react (ADR 0138). */
        const val SLOW_MS = 1_000L
        private const val NEVER = Long.MIN_VALUE
    }
}

/** The process CPU share between measurements, % of one core (may exceed 100 on 8 cores). */
class CpuMeter {
    private var lastWall = NEVER
    private var lastCpu = 0L

    fun sample(wallMs: Long, cpuMs: Long): Int? {
        val prevWall = lastWall
        val prevCpu = lastCpu
        lastWall = wallMs
        lastCpu = cpuMs
        if (prevWall == NEVER || wallMs <= prevWall) return null
        return ((cpuMs - prevCpu) * 100 / (wallMs - prevWall)).toInt().coerceAtLeast(0)
    }

    private companion object { const val NEVER = Long.MIN_VALUE }
}
