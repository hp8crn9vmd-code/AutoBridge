package com.autobridge.app.launcher

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlin.math.roundToInt

/** Phone charge for the status line: [percent] 0..100, -1 - unknown; [charging] - on charge (or full while on it). */
data class BatteryInfo(val percent: Int = -1, val charging: Boolean = false) {
    companion object { val UNKNOWN = BatteryInfo() }
}

/** Parsing the sticky ACTION_BATTERY_CHANGED without touching the system: covered by a unit test. */
internal object BatteryLogic {
    /** Percent from EXTRA_LEVEL/EXTRA_SCALE; no data (-1, scale 0) - -1. */
    fun percent(level: Int, scale: Int): Int =
        if (level < 0 || scale <= 0) -1 else (level * 100f / scale).roundToInt().coerceIn(0, 100)

    /** Charging: status "charging", or "full" while plugged (plugged != 0). Discharging and "not charging" - no. */
    fun charging(status: Int, plugged: Int): Boolean =
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
            (status == BatteryManager.BATTERY_STATUS_FULL && plugged != 0)

    /** Filled fraction of the icon 0..1 in 1/8 steps (eight divisions inside the icon); unknown - empty. */
    fun fill(percent: Int): Float {
        if (percent <= 0) return 0f
        return (percent.coerceAtMost(100) * 8 / 100f).roundToInt().coerceAtLeast(1) / 8f
    }

    fun parse(i: Intent?): BatteryInfo {
        if (i == null) return BatteryInfo.UNKNOWN
        return BatteryInfo(
            percent(i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)),
            charging(i.getIntExtra(BatteryManager.EXTRA_STATUS, -1), i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)),
        )
    }

    /** The sticky intent is read without a receiver (receiver = null): nothing is registered and nothing leaks. */
    fun read(ctx: Context): BatteryInfo =
        runCatching { parse(ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))) }
            .getOrDefault(BatteryInfo.UNKNOWN)
}
