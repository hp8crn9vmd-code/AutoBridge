package com.autobridge.app.launcher

import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale

/**
 * Desktop clock format: 24 h "14:05" or 12 h "2:05" ([LauncherPrefs.clock12h]). No AM/PM: the rail is designed
 * for five monospace characters, and "Medium" splits the time at the colon. Latin digits in any language (Locale.ROOT).
 */
object ClockFormat {
    private val h24 = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val h12 = DateTimeFormatter.ofPattern("h:mm", Locale.ROOT)

    fun format(t: TemporalAccessor, twelveHour: Boolean): String = (if (twelveHour) h12 else h24).format(t)

    /** Hours and minutes since midnight, for the navigator arrival time. */
    fun format(hour: Int, minute: Int, twelveHour: Boolean): String =
        if (twelveHour) "%d:%02d".format(Locale.ROOT, (hour + 11) % 12 + 1, minute)
        else "%02d:%02d".format(Locale.ROOT, hour, minute)
}
