package com.autobridge.app.aa

/**
 * Опрос нагрева телефона для сессии (этап 3 плана, ADR 0104): перенесено из CarLifeSession без изменения.
 * Статус - каждый вызов (раз в секунду), прогноз headroom - не чаще [HEADROOM_POLL_MS] (чаще PowerManager отдаёт NaN).
 * Чистая логика: время приходит параметром, лог пишет вызывающий.
 */
class ThermalMonitor(private val source: ThermalSource, val throttle: ThermalThrottle = ThermalThrottle()) {
    /** [oldStatus] - прежний статус, если он сменился (иначе null); [level] - новая ступень разгрузки или null. */
    class Poll(val oldStatus: Int?, val level: ThermalLevel?)

    /** PowerManager.THERMAL_STATUS_* последнего опроса. */
    var status = 0
        private set
    var headroom = Float.NaN
        private set
    private var headroomAt = NEVER

    fun poll(nowMs: Long): Poll {
        val s = source.status()
        if (headroomAt == NEVER || nowMs - headroomAt >= HEADROOM_POLL_MS) {
            headroomAt = nowMs
            headroom = source.headroom()
        }
        val old = if (s != status) status.also { status = s } else null
        return Poll(old, throttle.update(nowMs, s, headroom))
    }

    fun headroomText(): String = if (headroom.isNaN()) "н/д" else "%.2f".format(headroom)

    companion object {
        /** getThermalHeadroom чаще раза в секунду отдаёт NaN, прогноз на 10 с - хватает раза в 10 с. */
        const val HEADROOM_POLL_MS = 10_000L
        private const val NEVER = Long.MIN_VALUE

        /** PowerManager.THERMAL_STATUS_* по порядку. */
        private val NAMES = listOf("NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")

        fun name(status: Int): String = NAMES.getOrElse(status) { "$status" }
    }
}
