package com.autobridge.app.link

/**
 * Здоровье записи одного писателя (этап 4, ADR 0089): ссылка слабеет раньше, чем рвётся.
 * Перед EIO/таймаутом write обычно сначала начинает подолгу висеть: это видно здесь, пока сокет/USB ещё живы.
 * Чистый класс: время даёт вызывающий.
 */
class WriteWatch {
    private var startedAt = 0L
    private var busy = false
    private var maxMs = 0L

    @Synchronized fun begin(now: Long) {
        startedAt = now
        busy = true
    }

    @Synchronized fun end(now: Long) {
        if (!busy) return
        busy = false
        maxMs = maxOf(maxMs, now - startedAt)
    }

    /** Сколько мс висит текущая запись; 0 - писатель сейчас не пишет. */
    @Synchronized fun stallMs(now: Long): Long = if (busy) maxOf(0L, now - startedAt) else 0L

    /** Самая долгая запись с прошлого вызова (вместе с текущей, если она ещё висит); сбрасывает окно. */
    @Synchronized fun takeMaxMs(now: Long): Long {
        val m = maxOf(maxMs, stallMs(now))
        maxMs = 0
        return m
    }
}
