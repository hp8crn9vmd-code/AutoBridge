package com.autobridge.app

import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.BitratePolicy
import com.autobridge.app.aa.ThermalLevel
import com.autobridge.app.aa.ThermalMonitor
import com.autobridge.app.aa.ThermalSource
import com.autobridge.app.aa.ThermalThrottle
import com.autobridge.app.link.diag.WLog

/**
 * Phone heat in a CarLife session from [CarLifeSession] (ADR 0109, portion 10): polling the status and changing the fps and
 * re-encode bitrate caps. The target fps and the bitrate policy via lambdas: the session changes them. Thread cl-sched (tick).
 */
internal class SessionThermal(
    thermal: ThermalSource,
    private val bridge: AaBridgeCore,
    private val air: Boolean,
    private val targetFps: () -> Int,
    private val policy: () -> BitratePolicy,
) {
    private val monitor = ThermalMonitor(thermal)
    val throttle: ThermalThrottle get() = monitor.throttle
    private var passthroughLogged = false
    /** The status for the session summary. */
    val statusName: String get() = ThermalMonitor.name(monitor.status)
    /** getThermalHeadroom forecast (1.0 = SEVERE); null - unknown. */
    fun headroomOrNull(): Double? = monitor.headroom.takeIf { !it.isNaN() }?.toDouble()

    /**
     * Once a second: the thermal status (headroom forecast every 10 s, more often PowerManager gives NaN) -> ThermalThrottle.
     * The step changed - the fps cap and the re-encode bitrate on the fly. In passthrough there is nothing to unload, only the log.
     */
    fun check(now: Long) {
        try {
            val p = monitor.poll(now)
            p.oldStatus?.let { AppLog.i("нагрев: статус телефона ${ThermalMonitor.name(it)} -> ${ThermalMonitor.name(monitor.status)} (headroom ${monitor.headroomText()})") }
            val level = p.level ?: return
            applyThermal(level)
        } catch (e: Exception) {
            AppLog.e("нагрев", e)
        }
    }

    private fun applyThermal(level: ThermalLevel) {
        val why = "статус ${ThermalMonitor.name(monitor.status)}, headroom ${monitor.headroomText()}"
        if (!bridge.transcodeEnabled) {
            if (level != ThermalLevel.NORMAL && !passthroughLogged) {
                passthroughLogged = true
                AppLog.i("нагрев: ступень ${level.name} ($why), но видео passthrough: fps и битрейт не регулируются")
            }
            return
        }
        val fps = throttle.capFps(targetFps())
        val live = bridge.setTargetFps(fps)
        if (bridge.huMobisNx4c) {
            // Mobis CCNC: the encoder bitrate is left alone (Baidu keeps it fixed), heat only caps fps
            AppLog.i("нагрев: ступень ${level.name} ($why): Mobis CCNC, fps $fps (цель ${targetFps()}), битрейт не меняю")
            return
        }
        val old = policy().current
        val cap = if (level == ThermalLevel.NORMAL) Int.MAX_VALUE else throttle.capBitrate(policy().ceilingBps)
        if (policy().setThermalCap(cap)) bridge.setEncoderBitrate(policy().current)
        val capText = if (cap == Int.MAX_VALUE) "снят" else "${policy().thermalCapBps / 1000} кбит/с"
        AppLog.i("нагрев: ступень ${level.name} ($why): fps $fps (ГУ/настройка ${targetFps()}), потолок битрейта $capText, " +
            "битрейт ${old / 1000} -> ${policy().current / 1000} кбит/с${if (live) "" else " (транскодера нет, применится при старте)"}")
        if (air) WLog.ev(WLog.VIDEO, "thermal", "level" to level.name, "status" to monitor.status, "fps" to fps,
            "capKbps" to if (cap == Int.MAX_VALUE) 0 else policy().thermalCapBps / 1000)
    }
}
