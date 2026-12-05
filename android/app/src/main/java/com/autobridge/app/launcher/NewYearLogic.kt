package com.autobridge.app.launcher

import java.time.LocalDateTime

/** Часы плитки: системные, со сдвигом для проверки на стенде ([shiftMs] ставит только [LauncherDebug]). */
object NewYearClock {
    @Volatile var shiftMs = 0L
    fun now(): LocalDateTime = LocalDateTime.now().plusNanos(shiftMs * 1_000_000L)
}
