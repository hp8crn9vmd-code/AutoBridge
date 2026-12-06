package com.autobridge.app.aa

import com.autobridge.app.aa.AaBridgeCore.Companion as C

/**
 * Head-unit identification as data (ADR 0126, phase 4): which [HuQuirks] flag is turned on by which HU_INFO fields or
 * STATISTIC_INFO channel. The behaviour behind a flag stays in code ([AaBridgeCore], `CarLifeSession`); recognising a
 * new head unit for an existing behaviour is one row here, the open replacement for the OEM blobs root projects ship.
 *
 * Order matters only for the log: rows are applied top to bottom, as the if-chains they replace.
 * The VW ID IDR cap (`huVw20082138`) is not here: it needs a BT name + channel pair and the car preset (`updateVwId`).
 */
data class HuInfoMatch(
    val manufacturer: String? = null,
    val model: String? = null,
    val product: String? = null,
    val board: String? = null,
) {
    /** Every field given here must be equal; at least one field must be given. */
    fun matches(i: HuInfoMatch): Boolean {
        val pairs = listOf(manufacturer to i.manufacturer, model to i.model, product to i.product, board to i.board)
            .filter { it.first != null }
        return pairs.isNotEmpty() && pairs.all { it.first == it.second }
    }
}

data class HuProfile(
    /** A [HuQuirks] property name. */
    val flag: String,
    /** HU_INFO: any of these matches. */
    val info: List<HuInfoMatch> = emptyList(),
    /** STATISTIC_INFO channel: exact values. */
    val channels: Set<String> = emptySet(),
    /** STATISTIC_INFO channel: 8-digit channels with one of these prefixes (a whole brand, CLAUDE.md). */
    val channelPrefixes: List<String> = emptyList(),
    /** Logged once when the flag turns on; `{channel}` is replaced by the channel. Russian, like all log lines (ADR 0016). */
    val log: String? = null,
    /** Passthrough cannot carry this head unit: transcoding is forced for the session; the name goes to the log. */
    val forceTranscode: String? = null,
) {
    fun matchesInfo(i: HuInfoMatch): Boolean = info.any { it.matches(i) }

    fun matchesChannel(channel: String?): Boolean = channel != null &&
        (channel in channels || (channel.length == 8 && channelPrefixes.any { channel.startsWith(it) }))
}

object HuProfiles {
    val ALL: List<HuProfile> = listOf(
        HuProfile(
            "huMobisNx4c",
            info = listOf(HuInfoMatch(board = C.MOBIS_BOARD), HuInfoMatch(model = C.MOBIS_BOARD)),
            channels = setOf(C.MOBIS_NX4C_CHANNEL),
            log = "MOBIS CCNC: режим Baidu включён",
            forceTranscode = "Mobis CCNC",
        ),
        HuProfile(
            "huDesayG6S",
            info = listOf(HuInfoMatch(manufacturer = C.DESAY_MANUFACTURER, model = C.DESAY_G6S_MODEL)),
            channels = setOf(C.DESAY_G6S_CHANNEL),
        ),
        HuProfile("huVwBt1420", info = listOf(HuInfoMatch(manufacturer = C.VW_BT_1420_MANUFACTURER))),
        HuProfile(
            "huHyundaiCn7",
            info = listOf(HuInfoMatch(product = C.HYUNDAI_CN7_PRODUCT)),
            forceTranscode = "Hyundai CN7",
        ),
        HuProfile(
            "huPioneerRm56",
            info = listOf(HuInfoMatch(manufacturer = C.PIONEER_MANUFACTURER, model = C.PIONEER_RM56_MODEL)),
            log = "BRIDGE ГУ Pioneer RM56E8B: потолок ${C.PIONEER_RM56_CEILING_BPS / 1000} кбит/с, fps ≤ ${C.PIONEER_RM56_MAX_FPS}",
            forceTranscode = "Pioneer RM56E8B",
        ),
        HuProfile("huHondaVezel", channels = setOf(C.HONDA_20832125_CHANNEL)),
        HuProfile("huToyotaDesay", channels = C.TOYOTA_DESAY_CHANNELS),
        HuProfile("huHonda20772104", channels = setOf(C.HONDA_20772104_CHANNEL)),
        HuProfile(
            "huKia20032131", channels = setOf(C.KIA_20032131_CHANNEL),
            log = "BRIDGE ГУ Kia 20032131: LAUNCH_MODE_PHONE (кнопка трубки на руле) -> AA KEYCODE_CALL",
        ),
        HuProfile(
            "huMazda20622111", channels = setOf(C.MAZDA_20622111_CHANNEL),
            log = "BRIDGE ГУ Mazda 20622111: VIDEO_DATA режу на куски ≤ ${C.MAZDA_20622111_MAX_VIDEO_PACKET} Б, " +
                "потолок ${C.MAZDA_20622111_CEILING_BPS / 1000} кбит/с",
        ),
        HuProfile(
            "huSemidriveX9", channels = setOf(C.SEMIDRIVE_X9_CHANNEL),
            log = "BRIDGE ГУ SEMIDRIVE X9 21580005: MEDIA_INFO повторяю через 0,7 с (обложка на приборке)",
        ),
        HuProfile(
            "huHonda20772122", channels = setOf(C.HONDA_20772122_CHANNEL),
            log = "BRIDGE ГУ Honda 20772122: потолок битрейта ${C.HONDA_20772122_CEILING_BPS / 1000} кбит/с, " +
                "срез по IDR > ${C.HONDA_20772122_IDR_LIMIT / 1000} КБ (h1235)",
        ),
        HuProfile(
            "huBonAuto20362105", channels = setOf(C.BONAUTO_20362105_CHANNEL),
            log = "BRIDGE ГУ Bon-Auto 20362105: потолок битрейта ${C.BONAUTO_20362105_CEILING_BPS / 1000} кбит/с (h1111)",
        ),
        HuProfile(
            "huVw20082120",
            channels = setOf(
                C.VW_20082120_CHANNEL, C.VW_CNS3_20082122_CHANNEL, C.VW_CNS3_20082134_CHANNEL,
                C.VW_CNS2_20082114_CHANNEL, C.SKODA_CNS3_21290002_CHANNEL,
            ),
        ),
        HuProfile("huIdleVideoHeartbeat", channels = setOf(C.VW_CNS2_20082114_CHANNEL, C.SKODA_CNS3_21290002_CHANNEL)),
        HuProfile(
            "huVwCns3_20082122", channels = setOf(C.VW_CNS3_20082122_CHANNEL),
            log = "BRIDGE ГУ VW CNS3 20082122: звонок по флажку сообщаю ГУ (MODULE_STATUS PHONE + TELE_STATE), MEDIA на паузу",
        ),
        HuProfile(
            "huVwCns2Delphi", channels = setOf(C.VW_CNS2_20082114_CHANNEL),
            log = "BRIDGE ГУ VW CNS2 Delphi 20082114: ответ ассистента в канал VR, антидребезг кнопки голоса",
        ),
        HuProfile(
            "huHonda", channelPrefixes = C.HONDA_CHANNEL_PREFIXES,
            log = "BRIDGE ГУ Honda (channel {channel}): roadName под приборку, стрелки после SUBSCRIBE_START, перевзвод NAVI 0->1",
        ),
    )

    fun forInfo(i: HuInfoMatch): List<HuProfile> = ALL.filter { it.matchesInfo(i) }

    fun forChannel(channel: String?): List<HuProfile> = ALL.filter { it.matchesChannel(channel) }
}
