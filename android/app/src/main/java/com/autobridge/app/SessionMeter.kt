package com.autobridge.app

/**
 * Замеры этапа 2 плана (ADR 0103), чистая логика: время приходит параметром.
 *
 * [TouchToFrame]: от DOWN касания ГУ до следующего кадра H.264, ушедшего в ГУ. Стол неподвижен (ADR 0097), кадры
 * идут только на изменения, поэтому это близко к «касание -> отклик на экране» со стороны телефона (без декодера ГУ).
 */
class TouchToFrame(private val window: Int = 64) {
    data class Stats(val count: Int, val medianMs: Long, val p95Ms: Long, val maxMs: Long)

    private var pendingAt = NEVER
    private val samples = LongArray(window)
    private var size = 0
    private var next = 0

    /** DOWN; пока ждём кадр, новые касания замер не сдвигают. */
    @Synchronized fun onTouchDown(nowMs: Long) {
        if (pendingAt == NEVER) pendingAt = nowMs
    }

    /** Кадр ушёл в ГУ. Дольше [MAX_MS] - касание ничего не изменило на экране, не считаем. */
    @Synchronized fun onFrame(nowMs: Long) {
        if (pendingAt == NEVER) return
        val d = nowMs - pendingAt
        pendingAt = NEVER
        if (d < 0 || d > MAX_MS) return
        samples[next] = d
        next = (next + 1) % window
        if (size < window) size++
    }

    @Synchronized fun stats(): Stats? {
        if (size == 0) return null
        val s = samples.copyOf(size).also { it.sort() }
        return Stats(size, s[size / 2], s[minOf(size - 1, size * 95 / 100)], s[size - 1])
    }

    companion object {
        const val MAX_MS = 2_000L
        private const val NEVER = Long.MIN_VALUE
    }
}

/** Доля процессора процесса между замерами, % одного ядра (на 8 ядрах может быть больше 100). */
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
