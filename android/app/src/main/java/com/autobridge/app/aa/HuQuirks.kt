package com.autobridge.app.aa

/**
 * Per-HU flags for one CarLife session (ADR 0122, step 1). Set in [AaBridgeCore] from HU_INFO /
 * STATISTIC_INFO (and the car preset); [reset] in `attach()` clears them all at once - a new flag cannot be forgotten.
 */
class HuQuirks {
    @Volatile var huDesayG6S = false  // Desay G6S HU (Mazda CX-5): NAVI=1 mutes the stock radio, route NAVI is not sent
    @Volatile var huHondaVezel = false  // Honda Vezel (channel 20832125): the HU's sound button sends MUSIC=0/1, play is resumed on MUSIC=1
    @Volatile var huToyotaDesay = false  // Toyota Desay G6SA (2105xxxx, h1334): after a call the HU itself sends MUSIC=1, play is resumed on it
    @Volatile var huHonda20772104 = false  // Honda Civic 2021 (channel 20772104, h629): after reverse AA is paused externally, the HU immediately asks for MUSIC=1
    @Volatile var huHonda = false  // Honda (STATISTIC_INFO channel 2077xxxx/2083xxxx, empty HU_INFO): roadName on the cluster is cut by bytes and cells
    @Volatile var huVwBt1420 = false  // VW BT 1420 (a tester, channel 20082138): wireless without heartbeat on PAUSE drops CarLife after ~1 min
    @Volatile var huVwCns2Delphi = false  // VW CNS2 Delphi 20082114 (h425): AA speech in a voice session is silent on TTS, send it to VR
    @Volatile var huVwCns3_20082122 = false  // VW CNS3 20082122 (Tharu XR, h602/h1239): calls are reported to the HU per the checkbox, as on Delphi
    @Volatile var huIdleVideoHeartbeat = false  // 20082114 (h425), Skoda CNS3 21290002 (h625): without video for 5-6 s drops USB even outside PAUSE
    @Volatile var huVw20082120 = false  // VW (STATISTIC_INFO channel 20082120 h93, 20082122 h222): without heartbeat drops USB after 3.7-5.6 s of PAUSE
    @Volatile var huVw20082138 = false  // VW ID (channel 20082138 except "VW BT 1420"; ID.6 Crozz: 20082128 + "VW BT 9491"; ID. UNYX preset): IDR > ~600 KiB drops USB with EIO
    @Volatile var huKia20032131 = false  // Kia Seltos sm6150 (channel 20032131, h672): the handset button on the wheel = LAUNCH_MODE_PHONE
    @Volatile var huHyundaiCn7 = false  // Hyundai CN7 HU (product wp_cn7cpe_cn, h218): in "Auto" mode music at 32 kHz with 48→32 resampling
    @Volatile var huPioneerRm56 = false  // Pioneer RM56E8B HU (Dongfeng DF6, h277): 4-5 Mbit/s drop USB with EIO within 25-30 s, lives at ~1 Mbit/s and fps ≤ 15
    @Volatile var huMazda20622111 = false  // Mazda Connect 2 from China (channel 20622111, h238/h359): VIDEO_DATA > ~16 KiB hangs USB reading
    @Volatile var huSemidriveX9 = false  // Honda CR-V 6 SEMIDRIVE X9 (channel 21580005, h219/h606): the cluster icon is updated only by a repeated MEDIA_INFO
    @Volatile var huHonda20772122 = false  // Honda XR-V 2022 (channel 20772122, h1235): IDR ≥ ~600 KiB - the HU resets USB (EIO)
    @Volatile var huBonAuto20362105 = false  // Bon-Auto (Mitsubishi Outlander, channel 20362105, h1063/h1111): the bottom of the frame is a mess at any resolution, EIO; trying a bitrate cap
    @Volatile var huMobisNx4c = false  // Hyundai Tucson NX4 (Mobis CCNC, channel 20022188, h242): everything as in Baidu (AOA write, keepalive, MIC, 20 fps encoder)

    /** Flags by property name, for [HuProfiles] rows (bound references: no kotlin-reflect needed). */
    private val byName: Map<String, kotlin.reflect.KMutableProperty0<Boolean>> by lazy {
        mapOf(
            "huDesayG6S" to ::huDesayG6S,
            "huHondaVezel" to ::huHondaVezel,
            "huToyotaDesay" to ::huToyotaDesay,
            "huHonda20772104" to ::huHonda20772104,
            "huHonda" to ::huHonda,
            "huVwBt1420" to ::huVwBt1420,
            "huVwCns2Delphi" to ::huVwCns2Delphi,
            "huVwCns3_20082122" to ::huVwCns3_20082122,
            "huIdleVideoHeartbeat" to ::huIdleVideoHeartbeat,
            "huVw20082120" to ::huVw20082120,
            "huVw20082138" to ::huVw20082138,
            "huKia20032131" to ::huKia20032131,
            "huHyundaiCn7" to ::huHyundaiCn7,
            "huPioneerRm56" to ::huPioneerRm56,
            "huMazda20622111" to ::huMazda20622111,
            "huSemidriveX9" to ::huSemidriveX9,
            "huHonda20772122" to ::huHonda20772122,
            "huBonAuto20362105" to ::huBonAuto20362105,
            "huMobisNx4c" to ::huMobisNx4c,
        )
    }

    /** All flag names; [HuProfiles] rows must use one of them (HuProfilesTest). */
    val names: Set<String> get() = byName.keys

    operator fun get(flag: String): Boolean = byName.getValue(flag).get()

    operator fun set(flag: String, on: Boolean) = byName.getValue(flag).set(on)

    fun reset() {
        huDesayG6S = false
        huHondaVezel = false
        huToyotaDesay = false
        huHonda20772104 = false
        huHonda = false
        huVwBt1420 = false
        huVwCns2Delphi = false
        huVwCns3_20082122 = false
        huIdleVideoHeartbeat = false
        huVw20082120 = false
        huVw20082138 = false
        huKia20032131 = false
        huHyundaiCn7 = false
        huPioneerRm56 = false
        huMazda20622111 = false
        huSemidriveX9 = false
        huHonda20772122 = false
        huBonAuto20362105 = false
        huMobisNx4c = false
    }
}
