package com.autobridge.app

import android.os.SystemClock
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.BitratePolicy
import com.autobridge.app.aa.IdrBitrateCeiling

/**
 * Encoder bitrate caps for specific head units that drop USB on large IDRs (VW ID, Pioneer RM56E8B, Mazda 20622111,
 * Bon-Auto 20362105, Honda 20772122, Mobis CCNC), and safeguards by the size of a sent IDR. Head-unit flags come from [bridge],
 * the bitrate policy is the session's current one ([policy]: legacy or surface). Moved out of [CarLifeSession] without
 * changing the logic or the log lines (ADR 0109).
 */
internal class HuBitrateCeilings(
    private val bridge: AaBridgeCore,
    private val policy: () -> BitratePolicy,
) {
    @Volatile private var vwIdrCutMs = NEVER_MS
    @Volatile private var hondaIdrCutMs = NEVER_MS

    /**
     * VW ID (h196): the head unit drops USB with EIO on an IDR > ~600 KiB. A 2 Mbit/s re-encode cap under the head-unit flag (the flag may come
     * after the encoder started - the bitrate is lowered on the fly). At 4 Mbit/s the session dropped in the first 10-15 s while the safeguard
     * lowered the cap; over a drive it converged to 1.7 Mbit/s by itself. Other head units are not affected.
     */
    private fun applyVwCeiling() {
        if (!bridge.huVw20082138) return
        val old = policy().current
        if (!policy().lowerCeiling(VW_20082138_CEILING_BPS)) return
        AppLog.i("VW ID: потолок битрейта ${policy().ceilingBps / 1000} кбит/с (лимит размера IDR)")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /**
     * Pioneer RM56E8B (h277): the head unit drops USB with EIO within 25-30 s at 4-5 Mbit/s, lived 195 s at ~2 Mbit/s, stable only at 800 kbit/s.
     * A [AaBridgeCore.PIONEER_RM56_CEILING_BPS] (800 kbit/s) cap under the head-unit flag (HU_INFO comes before INIT, but the cap is applied on the fly too). The thermal cap
     * ([BitratePolicy.thermalCapBps]) lives separately and is taken via min in update(), so it does not conflict with it.
     */
    private fun applyPioneerCeiling() {
        if (!bridge.huPioneerRm56) return
        val old = policy().current
        if (!policy().lowerCeiling(AaBridgeCore.PIONEER_RM56_CEILING_BPS)) return
        AppLog.i("Pioneer RM56E8B: потолок битрейта ${policy().ceilingBps / 1000} кбит/с")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /** Mazda 20622111 (h238/h359): a 1.5 Mbit/s cap so that IDRs exceed the head unit's packet limit less often. */
    private fun applyMazda20622111Ceiling() {
        if (!bridge.huMazda20622111) return
        val old = policy().current
        if (!policy().lowerCeiling(AaBridgeCore.MAZDA_20622111_CEILING_BPS)) return
        AppLog.i("Mazda 20622111: потолок битрейта ${policy().ceilingBps / 1000} кбит/с")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /** Bon-Auto 20362105 (h1111): a 1 Mbit/s cap so that frames (especially IDRs) are smaller. */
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
     * Honda XR-V 2022 (channel 20772122, h1235): the head unit resets USB (EIO, VBUS disappears) 4 s after an IDR ≥ ~605 KiB;
     * IDRs ≤ 597 KiB survive. A full-screen navigator at 8 Mbit/s VBR gives 600-700 KiB, at 6 Mbit/s ~440. We start at 6.
     */
    private fun applyHonda20772122Ceiling() {
        if (!bridge.huHonda20772122) return
        val old = policy().current
        if (!policy().lowerCeiling(minOf(AaBridgeCore.HONDA_20772122_CEILING_BPS, AaBridgeCore.hondaLearnedCeilingBps))) return
        AppLog.i("Honda 20772122: потолок битрейта ${policy().ceilingBps / 1000} кбит/с (лимит размера IDR)")
        if (policy().current != old) bridge.setEncoderBitrate(policy().current)
    }

    /** Honda 20772122: IDR > 450 KB - cap = min(cap, current) ×0.75 (not below [AaBridgeCore.HONDA_20772122_MIN_BPS]), at most once a second. */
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

    /** The fps cap for the head unit (Pioneer RM56E8B: [AaBridgeCore.PIONEER_RM56_MAX_FPS]), null = no limit. */
    fun maxFps(): Int? = if (bridge.huPioneerRm56) AaBridgeCore.PIONEER_RM56_MAX_FPS else null

    /**
     * Mobis CCNC (h242): the head unit falls into a START -> EIO loop on IDR > ~600 KB, and the qti VBR IDR grows every
     * second in motion (200 -> 712 KB at 3.84 Mbit/s). Every IDR > 300 KB cuts the encoder bitrate ×0.7 (floor 1 Mbit/s); several
     * small ones in a row bring it back ×1.15 ([IdrBitrateCeiling]). [apply] applies the new bitrate to the source encoder.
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

    /** The VW ID safeguard: IDR > 450 KB - cap ×0.75 (not below 1.5 Mbit/s), at most once a second; the frame has already gone. Mobis - [mobisKeyFrame]. */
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
