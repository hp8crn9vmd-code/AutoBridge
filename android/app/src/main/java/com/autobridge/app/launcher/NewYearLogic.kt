package com.autobridge.app.launcher

import java.time.LocalDateTime

/** Tile clock: the system one, with a shift for testing on the stand ([shiftMs] is set only by [LauncherDebug]). */
object NewYearClock {
    @Volatile var shiftMs = 0L
    fun now(): LocalDateTime = LocalDateTime.now().plusNanos(shiftMs * 1_000_000L)
}
