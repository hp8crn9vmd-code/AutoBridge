package com.autobridge.app.aa

import com.autobridge.app.R

/** Bridge settings set by the car choice in the "My car" section. */
data class CarSettings(
    val transcode: Boolean = false,
    val videoMode: VideoMode = VideoMode.DEFAULT,
    val fps: FpsSetting = FpsSetting.DEFAULT,
    val musicRate: MusicRate = MusicRate.DEFAULT,
    /** null = the preset does not set the desktop frame rate, the manual setting is left alone. */
    val desktopFps: FpsSetting? = null,
    /** CR-V 2026: final H.264 in limited range - otherwise the HU flickers in brightness. */
    val limitedRange: Boolean = false,
    /** CR-V 2026: fixed 30 fps pacer, "Auto" up to 30 and a 6 Mbit/s cap on Wi-Fi without rising. */
    val crvDesktopPacing: Boolean = false,
    /**
     * The desktop takes the size the head unit asks for, not the video mode's (ADR 0146). Honda e:NS1: asks for
     * 1024×768 and shows any other size in a strip at the top of its window; HSD fills the window this way.
     */
    val desktopFollowsHu: Boolean = false,
)

/** Korean HUs are weak: at 30 frames and 48 kHz they drop USB, 32 kHz is recommended (h139, h218, h260); "Auto" frames as for everyone. */
private val KOREAN = CarSettings(musicRate = MusicRate.HZ32)

/**
 * Confirmed cars (README, "Compatibility") and community-tested settings for each.
 * Choosing a car writes [settings] to AaPrefs at once, after which any setting can be changed manually.
 * The same for all cars: direct passthrough and "Auto" frames (1280×720 by default, cars with a special screen have their own resolution), music "Auto"; individual values only where tested live.
 * Exceptions - Elantra 7: transcoding and 15 frames; CR-V 2026/Hybrid: transcoding and 30 frames (h72, logs 05–10.11);
 * Tucson NX4c: transcoding (portrait frame with margins on both axes).
 * HU quirks the bridge detects itself (Hyundai CN7 - 32 kHz music in "Auto", VW ID - bitrate cap) are not duplicated here.
 * The element name is stored in prefs: do not rename.
 */
enum class CarPreset(val titleRes: Int, val settings: CarSettings = CarSettings()) {
    /** HU 1920×640 (h269). */
    CITROEN_C5_X(R.string.car_citroen_c5_x, CarSettings(videoMode = VideoMode.WIDE_640)),
    /** Screen 1024×600, weak HU USB (h277): the bridge itself forces transcoding and an 800 kbit/s cap. */
    DONGFENG_DF6_2023(R.string.car_dongfeng_df6_2023, CarSettings(videoMode = VideoMode.R1024)),
    PEUGEOT_5008_2024(R.string.car_peugeot_5008_2024),
    HONDA_BREEZE_2(R.string.car_honda_breeze_2),
    /** h243: 1920×1080, "works decently". */
    HONDA_CRV_6(R.string.car_honda_crv_6, CarSettings(videoMode = VideoMode.R1080)),
    /**
     * SEMIDRIVE X9, screen 1920×720; with "Auto" frames stripes and flicker (h72). Per logs 05–10.11:
     * 8 Mbit/s on Wi-Fi and own IDR in passthrough cause flicker, transcode + 30 is stable.
     */
    HONDA_CRV_2026(R.string.car_honda_crv_2026, CarSettings(
        transcode = true, videoMode = VideoMode.WIDE_HD, fps = FpsSetting.FPS30, desktopFps = FpsSetting.FPS30,
        limitedRange = true, crvDesktopPacing = true)),
    HONDA_CRV_2026_HYBRID(R.string.car_honda_crv_2026_hybrid, CarSettings(
        transcode = true, videoMode = VideoMode.WIDE_HD, fps = FpsSetting.FPS30, desktopFps = FpsSetting.FPS30,
        limitedRange = true, crvDesktopPacing = true)),
    /**
     * Portrait screen with an almost square CarLife window. The head unit asks for 1024×768 (car log 06.12) and shows
     * 16:9 and 1:1 frames in a strip at the top: the desktop follows the request (ADR 0146). SQUARE_1080 (ADR 0105) is
     * kept as the stored mode: it applies if the head unit asks for nothing usable.
     */
    HONDA_ENS1(R.string.car_honda_ens1, CarSettings(videoMode = VideoMode.SQUARE_1080, desktopFollowsHu = true)),
    /** The owner's car: 1280×720. */
    HONDA_VEZEL_2022(R.string.car_honda_vezel_2022, CarSettings(videoMode = VideoMode.R720)),
    /** CN7 HU: direct passthrough flickers and goes dark (h638), the channel is weak - transcoding 1280×480 at 15 frames. */
    HYUNDAI_ELANTRA_7(R.string.car_hyundai_elantra_7, KOREAN.copy(transcode = true, videoMode = VideoMode.WIDE, fps = FpsSetting.FPS15)),
    /** HSAE, portrait screen: 1280×480 runs fast (h86). */
    HYUNDAI_IX35_2021(R.string.car_hyundai_ix35_2021, KOREAN.copy(videoMode = VideoMode.WIDE)),
    /** Portrait screen 960×1280, CarLife modified to full screen, climate 130 px at the bottom: 960×1152 with transcoding - no stretching (h670). */
    HYUNDAI_TUCSON_NX4C(R.string.car_hyundai_tucson_nx4c, KOREAN.copy(transcode = true, videoMode = VideoMode.PORTRAIT_1152)),
    JETTA_VS(R.string.car_jetta_vs),
    KIA_K3_2023(R.string.car_kia_k3_2023, KOREAN),
    KIA_SPORTAGE_ACE(R.string.car_kia_sportage_ace, KOREAN),

    /** Mazda Connect 2 from China (channel 20622111, h238/h359): the HU asks for 1280×480. */
    MAZDA_3_CN_2025(R.string.car_mazda_3_cn_2025, CarSettings(videoMode = VideoMode.WIDE)),
    /** Desay SV G6S: native screen 1728×648. */
    MAZDA_CX5_2025(R.string.car_mazda_cx5_2025, CarSettings(videoMode = VideoMode.WIDE_MID)),
    /** alps, CarLife 4.1: 1920×720 (h166). */
    MAZDA_CX50(R.string.car_mazda_cx50, CarSettings(videoMode = VideoMode.WIDE_HD)),
    /** yftech: worked at 15 frames (h10, h41). */
    MITSUBISHI_OUTLANDER_4(R.string.car_mitsubishi_outlander_4, CarSettings()),
    SKODA_KAMIQ_GT_2021(R.string.car_skoda_kamiq_gt_2021),
    /** CNS3 asks for 2:1, 1280×640 (h292); hangs at 1080p (h305). */
    SKODA_OCTAVIA_PRO(R.string.car_skoda_octavia_pro, CarSettings(videoMode = VideoMode.WIDE_2_1)),
    /** Screen 1280×720: everything default (the owner, 22.11). */
    TOYOTA_BZ4X(R.string.car_toyota_bz4x),
    /** HSAE 21070007, 1920×720 (h420): the Xiaomi encoder fails at 1920×720, the HU ignores the SPS crop and takes the top 720 lines - direct passthrough with margins at the bottom. */
    TOYOTA_COROLLA_CROSS_2024(R.string.car_toyota_corolla_cross_2024, CarSettings(videoMode = VideoMode.WIDE_HD)),
    TOYOTA_LEVIN(R.string.car_toyota_levin),
    /** China 2025 and nearby years, Desay G6SA: 1920×720 - all tabs fit in "Own launcher", 1280×480 is a bit large (h1066). */
    TOYOTA_RAV4_2025(R.string.car_toyota_rav4_2025, CarSettings(videoMode = VideoMode.WIDE_HD)),
    /** China: 1920×1080, 30 frames (the owner, 18.10). */
    VW_BORA_2021(R.string.car_vw_bora_2021, CarSettings(videoMode = VideoMode.R1080)),
    /** Discover Pro 9.2 multimedia in all VW models: screen 1280×640, as on Octavia Pro (user request 04.11). */
    VW_DISCOVER_PRO_9_2(R.string.car_vw_discover_pro_9_2, CarSettings(videoMode = VideoMode.WIDE_2_1)),
    /** 1920×1080, the rest "Auto" (a tester). */
    VW_GOLF_8_PRO(R.string.car_vw_golf_8_pro, CarSettings(videoMode = VideoMode.R1080)),
    /** European Golf 8 R-Line: 2:1 frame as on Octavia Pro, wireless in full mode (a user, 08.11). */
    VW_GOLF_8_R_LINE(R.string.car_vw_golf_8_r_line, CarSettings(videoMode = VideoMode.WIDE_2_1)),
    VW_ID_UNYX(R.string.car_vw_id_unyx),
    VW_LAMANDO_L(R.string.car_vw_lamando_l),
    VW_SAGITAR_2021(R.string.car_vw_sagitar_2021),
    /** MIB 2.5, screen 1280×720: everything default, works (the owner, 08.11). */
    VW_TAYRON_GTE_2020(R.string.car_vw_tayron_gte_2020),
    VW_TROC_2026(R.string.car_vw_troc_2026),
    VW_THARU_XR(R.string.car_vw_tharu_xr),

    /** VW CNS3: CarLife window 2240×976 on a 2240×1260 screen. */
    VW_TIGUAN_L_PRO(R.string.car_vw_tiguan_l_pro, CarSettings(videoMode = VideoMode.WIDE_976));

    companion object {
        /** By name from prefs; unknown/empty = no car chosen. */
        fun parse(key: String?): CarPreset? = values().firstOrNull { it.name == key }

        /**
         * ADR 0146: the desktop follows the head unit's request while the chosen car asks for it and the user has not
         * picked another size since (a different video mode or a custom size is their choice and wins).
         */
        fun followsHu(car: CarPreset?, videoMode: VideoMode, customRes: Boolean): Boolean =
            car != null && car.settings.desktopFollowsHu && !customRes && videoMode == car.settings.videoMode
    }
}
