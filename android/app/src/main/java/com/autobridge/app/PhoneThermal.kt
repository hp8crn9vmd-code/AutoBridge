package com.autobridge.app

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.autobridge.app.aa.ThermalSource

/** Phone heat from PowerManager: the status (API 29) and the headroom forecast for 10 s (API 30; on old ones and without a HAL - NaN). */
class PhoneThermal(ctx: Context) : ThermalSource {
    private val pm = ctx.getSystemService(PowerManager::class.java)

    override fun status(): Int = try {
        pm?.currentThermalStatus ?: 0
    } catch (_: Exception) {
        0
    }

    override fun headroom(): Float = if (Build.VERSION.SDK_INT < 30) Float.NaN else try {
        pm?.getThermalHeadroom(HEADROOM_FORECAST_S) ?: Float.NaN
    } catch (_: Exception) {
        Float.NaN
    }

    private companion object {
        const val HEADROOM_FORECAST_S = 10
    }
}
