package com.autobridge.app

import android.os.SystemClock
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.EncoderLadder
import com.autobridge.app.aa.EncoderMemory
import com.autobridge.app.aa.EncoderProbe
import com.autobridge.app.aa.EncoderTry
import com.autobridge.app.aa.VideoGeometry

/**
 * Лестница энкодера рабочего стола из [CarLifeSession] (ADR 0088, ADR 0109 порция 8): выбор ступени до INIT_DONE и
 * приговор по факту. Режим сессии - лямбдой (меняется по VIDEO_INIT).
 */
internal class DesktopEncoderLadder(
    private val encoderProbe: EncoderProbe,
    private val encoderMemory: EncoderMemory,
    private val bridge: AaBridgeCore,
    private val mode: () -> VideoGeometry,
) {
    /** Выбранная попытка лестницы и её ключ в памяти; null - лестницы не было (кодеки не перечислены). */
    @Volatile var pick: EncoderTry? = null
    private var key = ""
    private var judged = false
    private var encoderAt = 0L

    /** Энкодер рабочего стола (прямой Surface) создан: от этого момента ждём кадры. */
    fun onDesktopEncoder() {
        encoderAt = SystemClock.elapsedRealtime()
    }

    /**
     * Лестница энкодера (ADR 0088): запомненное для этой ГУ - первым, дальше полный размер с частотой ниже, другой
     * кодек, меньший размер. Каждая ступень - настоящий configure/start кодека. Не дольше [BUDGET_MS]:
     * ГУ ждёт INIT_DONE. Ничего не поднялось - null, работаем как раньше.
     */
    fun climb(reqW: Int, reqH: Int, fps: Int): EncoderTry? {
        val w = mode().outW
        val h = mode().outH
        val encoders = encoderProbe.encoders(w, h)
        if (encoders.isEmpty()) return null
        key = EncoderMemory.key(CarLifeState.huName, CarLifeState.huChannel, reqW, reqH)
        val remembered = encoderMemory.remembered(key)
        val plan = EncoderLadder.plan(w, h, fps, encoders, remembered, encoderMemory.failed(key))
        val until = SystemClock.elapsedRealtime() + BUDGET_MS
        for ((i, t) in plan.withIndex()) {
            if (i > 0 && SystemClock.elapsedRealtime() > until) break
            if (encoderProbe.works(t, mode().bitrate)) {
                AppLog.i("ENCODER LADDER ${key}: step ${i + 1}/${plan.size} ${t.w}x${t.h}@${t.fps} ${t.encoder}" +
                    (if (t == remembered) " (remembered)" else ""))
                pick = t
                return t
            }
        }
        AppLog.i("ENCODER LADDER ${key}: nothing configured in ${plan.size} steps, keeping ${w}x$h@$fps")
        return null
    }

    /**
     * Приговор выбранной ступени по факту: рабочий стол пошёл кадрами - запомнить для этой ГУ; остановился с ошибкой
     * или 8 с без кадров - записать в упавшие, в следующий раз лестница её пропустит.
     */
    fun judge(now: Long, measuredFps: Double) {
        val pick = pick ?: return
        if (judged) return
        val r = CarLifeState.report ?: return
        when {
            bridge.desktopVideoError != null || (!r.placeholder && measuredFps == 0.0 && now - encoderAt > 8_000) -> {
                judged = true
                encoderMemory.markFailed(key, pick)
                AppLog.i("ENCODER LADDER ${key}: ${pick.w}x${pick.h}@${pick.fps} ${pick.encoder} failed in use, skipped next time")
            }
            !r.placeholder && measuredFps > 0.0 -> {
                judged = true
                encoderMemory.remember(key, pick)
                AppLog.i("ENCODER LADDER ${key}: ${pick.w}x${pick.h}@${pick.fps} ${pick.encoder} works, remembered")
            }
        }
    }

    private companion object {
        const val BUDGET_MS = 2_500L
    }
}
