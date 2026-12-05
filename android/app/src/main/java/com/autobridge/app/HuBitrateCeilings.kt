package com.autobridge.app

import android.os.SystemClock
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.BitratePolicy
import com.autobridge.app.aa.IdrBitrateCeiling

/**
 * Потолки битрейта энкодера под конкретные ГУ, которые рвут USB на больших IDR (VW ID, Pioneer RM56E8B, Mazda 20622111,
 * Bon-Auto 20362105, Honda 20772122, Mobis CCNC), и страховки по размеру ушедшего IDR. Флаги ГУ берутся из [bridge],
 * политика битрейта - текущая политика сессии ([policy]: legacy или surface). Вынесено из [CarLifeSession] без
 * изменения логики и строк лога (ADR 0109).
 */
internal class HuBitrateCeilings(
    private val bridge: AaBridgeCore,
    private val policy: () -> BitratePolicy,
) {
    @Volatile private var vwIdrCutMs = NEVER_MS
    @Volatile private var hondaIdrCutMs = NEVER_MS

    /**
     * VW ID (h196): ГУ рвёт USB EIO на IDR > ~600 КиБ. Потолок перекодирования 2 Мбит/с под флагом ГУ (флаг мог прийти
     * после старта энкодера - битрейт снижается на лету). С 4 Мбит/с сессия рвалась в первые 10-15 с, пока страховка
     * опускала потолок; за поездку он сам сходился к 1,7 Мбит/с. Остальные ГУ не затрагиваются.
     */
    private fun applyVwCeiling() {
        if (!bridge.huVw20082138) return
        val old = policy().current
        if (!policy().lowerCeiling(VW_20082138_CEILING_BPS)) return
        AppLog.i("VW ID: потолок битрейта ${policy().ceilingBps / 1000} кбит/с (лимит размера IDR)")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /**
     * Pioneer RM56E8B (h277): ГУ рвёт USB EIO за 25-30 с на 4-5 Мбит/с, на ~2 Мбит/с прожила 195 с, стабильно только на 800 кбит/с.
     * Потолок 1 Мбит/с под флагом ГУ (HU_INFO приходит до INIT, но потолок применяется и на лету). Тепловой потолок
     * ([BitratePolicy.thermalCapBps]) живёт отдельно и берётся через min в update(), поэтому с ним не конфликтует.
     */
    private fun applyPioneerCeiling() {
        if (!bridge.huPioneerRm56) return
        val old = policy().current
        if (!policy().lowerCeiling(AaBridgeCore.PIONEER_RM56_CEILING_BPS)) return
        AppLog.i("Pioneer RM56E8B: потолок битрейта ${policy().ceilingBps / 1000} кбит/с")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /** Mazda 20622111 (h238/h359): потолок 1,5 Мбит/с, чтобы IDR реже вылезали за лимит пакета ГУ. */
    private fun applyMazda20622111Ceiling() {
        if (!bridge.huMazda20622111) return
        val old = policy().current
        if (!policy().lowerCeiling(AaBridgeCore.MAZDA_20622111_CEILING_BPS)) return
        AppLog.i("Mazda 20622111: потолок битрейта ${policy().ceilingBps / 1000} кбит/с")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /** Bon-Auto 20362105 (h1111): потолок 1 Мбит/с, чтобы кадры (особенно IDR) были поменьше. */
    private fun applyBonAuto20362105Ceiling() {
        if (!bridge.huBonAuto20362105) return
        val old = policy().current
        if (!policy().lowerCeiling(AaBridgeCore.BONAUTO_20362105_CEILING_BPS)) return
        AppLog.i("Bon-Auto 20362105: потолок битрейта ${policy().ceilingBps / 1000} кбит/с")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    fun applyAll() {
        applyVwCeiling()
        applyPioneerCeiling()
        applyMazda20622111Ceiling()
        applyBonAuto20362105Ceiling()
        applyHonda20772122Ceiling()
    }

    /**
     * Honda XR-V 2022 (channel 20772122, h1235): ГУ сбрасывает USB (EIO, VBUS пропадает) в 4 с после IDR ≥ ~605 КиБ,
     * IDR ≤ 597 КиБ живут. Навигатор на весь экран при 8 Мбит/с VBR даёт 600-700 КиБ, на 6 Мбит/с ~440. Стартуем с 6.
     */
    private fun applyHonda20772122Ceiling() {
        if (!bridge.huHonda20772122) return
        val old = policy().current
        if (!policy().lowerCeiling(minOf(AaBridgeCore.HONDA_20772122_CEILING_BPS, AaBridgeCore.hondaLearnedCeilingBps))) return
        AppLog.i("Honda 20772122: потолок битрейта ${policy().ceilingBps / 1000} кбит/с (лимит размера IDR)")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /** Honda 20772122: IDR > 450 КБ - потолок = min(потолок, текущий) ×0,75 (не ниже 3 Мбит/с), не чаще раза в секунду. */
    private fun honda20772122KeyFrame(size: Int) {
        if (size <= AaBridgeCore.HONDA_20772122_IDR_LIMIT) return
        val now = SystemClock.elapsedRealtime()
        if (hondaIdrCutMs != NEVER_MS && now - hondaIdrCutMs < VW_20082138_CUT_INTERVAL_MS) return
        applyHonda20772122Ceiling()
        val old = policy().current
        val target = maxOf(AaBridgeCore.HONDA_20772122_MIN_BPS, (minOf(policy().ceilingBps, old) * 0.75).toInt())
        if (!policy().lowerCeiling(target)) return
        AaBridgeCore.hondaLearnedCeilingBps = policy().ceilingBps
        hondaIdrCutMs = now
        AppLog.i("Honda 20772122: IDR $size Б > ${AaBridgeCore.HONDA_20772122_IDR_LIMIT}, потолок битрейта -> ${policy().ceilingBps}")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /** Потолок fps под ГУ (Pioneer RM56E8B: 15), null = без ограничения. */
    fun maxFps(): Int? = if (bridge.huPioneerRm56) AaBridgeCore.PIONEER_RM56_MAX_FPS else null

    /**
     * Mobis CCNC (h242): ГУ уходит в цикл START -> EIO на IDR > ~600 КБ, а IDR qti VBR на движении растёт каждую
     * секунду (200 -> 712 КБ при 3,84 Мбит/с). Каждый IDR > 300 КБ режет битрейт энкодера ×0,7 (пол 1 Мбит/с), несколько
     * маленьких подряд возвращают его ×1,15 ([IdrBitrateCeiling]). [apply] применяет новый битрейт к энкодеру-источнику.
     */
    fun mobisKeyFrame(size: Int, ceiling: IdrBitrateCeiling, who: String, apply: (Int) -> Unit) {
        val old = ceiling.current
        val bps = ceiling.onKeyFrame(size)
        if (bps == null) {
            if (ceiling.stuckAtFloor == 1) {
                AppLog.i("Mobis: IDR ${size / 1024} КБ > ${IdrBitrateCeiling.LIMIT_BYTES / 1024}, битрейт $who ${old / 1000} кбит/с уже на полу")
            }
            return
        }
        try {
            apply(bps)
        } catch (e: Exception) {
            AppLog.e("Mobis: битрейт $who", e)
        }
        if (bps < old) {
            AppLog.i("Mobis: IDR ${size / 1024} КБ > ${IdrBitrateCeiling.LIMIT_BYTES / 1024}, битрейт $who ${old / 1000} -> ${bps / 1000} кбит/с")
        } else {
            AppLog.i("Mobis: ${IdrBitrateCeiling.CALM_COUNT} IDR подряд < ${IdrBitrateCeiling.CALM_BYTES / 1024} КБ, битрейт $who ${old / 1000} -> ${bps / 1000} кбит/с")
        }
    }

    /** Страховка VW ID: IDR > 450 КБ - потолок ×0,75 (не ниже 1,5 Мбит/с), не чаще раза в секунду; кадр уже ушёл. Mobis - [mobisKeyFrame]. */
    fun onEncodedKeyFrame(size: Int) {
        if (bridge.huHonda20772122) {
            honda20772122KeyFrame(size)
            return
        }
        if (size <= VW_20082138_IDR_LIMIT) return
        val now = SystemClock.elapsedRealtime()
        if (vwIdrCutMs != NEVER_MS && now - vwIdrCutMs < VW_20082138_CUT_INTERVAL_MS) return
        applyVwCeiling()
        val old = policy().current
        if (!policy().lowerCeiling(maxOf(VW_20082138_MIN_BPS, (policy().ceilingBps * 0.75).toInt()))) return
        vwIdrCutMs = now
        AppLog.i("VW ID: IDR $size Б > $VW_20082138_IDR_LIMIT, потолок битрейта -> ${policy().ceilingBps}")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    private companion object {
        const val VW_20082138_CEILING_BPS = 2_000_000
        const val VW_20082138_MIN_BPS = 1_500_000
        const val VW_20082138_IDR_LIMIT = 450_000
        const val VW_20082138_CUT_INTERVAL_MS = 1000L
        const val NEVER_MS = Long.MIN_VALUE
    }
}
