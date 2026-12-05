package com.autobridge.app

import android.os.SystemClock
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.EncoderLadder
import com.autobridge.app.aa.EncoderMemory
import com.autobridge.app.aa.EncoderProbe
import com.autobridge.app.aa.EncoderTry
import com.autobridge.app.aa.VideoGeometry

/**
 * The desktop encoder ladder from [CarLifeSession] (ADR 0088, ADR 0109 portion 8): choosing a step before INIT_DONE and
 * the verdict by result. The session mode via a lambda (changes on VIDEO_INIT).
 */
internal class DesktopEncoderLadder(
    private val encoderProbe: EncoderProbe,
    private val encoderMemory: EncoderMemory,
    private val bridge: AaBridgeCore,
    private val mode: () -> VideoGeometry,
) {
    /** The chosen ladder attempt and its key in memory; null - there was no ladder (codecs not listed). */
    @Volatile var pick: EncoderTry? = null
    private var key = ""
    private var judged = false
    private var encoderAt = 0L

    /** The desktop encoder (direct Surface) is created: from this moment we wait for frames. */
    fun onDesktopEncoder() {
        encoderAt = SystemClock.elapsedRealtime()
    }

    /**
     * The encoder ladder (ADR 0088): what is remembered for this head unit first, then full size at a lower rate, another
     * codec, a smaller size. Every step is a real configure/start of the codec. No longer than [BUDGET_MS]:
     * the head unit waits for INIT_DONE. Nothing came up - null, we work as before.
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
     * The verdict on the chosen step by result: the desktop produced frames - remember it for this head unit; it stopped with an error
     * or 8 s without frames - record it as failed, next time the ladder skips it.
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
