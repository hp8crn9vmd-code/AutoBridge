package com.autobridge.emulator.proto

/**
 * A head unit the emulator plays: screen it asks for, identity it reports, behaviour quirks.
 * Channels and identities are the ones AutoBridge recognises (AaBridge.onHuStatistic / onHuInfo), so the bridge
 * takes the same code paths it takes in that car.
 */
data class HuProfile(
    val id: String,
    val title: String,
    val width: Int,
    val height: Int,
    val fps: Int = 30,
    /** STATISTIC_INFO.channel: the bridge's per-car flags key on it. */
    val channel: String,
    val manufacturer: String,
    val model: String,
    /** HU_INFO field 2 (board): Mobis CCNC is recognised by it. */
    val board: String = "stream",
    /** Send VIDEO_ENCODER_START in the init burst, as the logged Honda/SEMIDRIVE units do; false = after auth and INIT_DONE. */
    val startInBurst: Boolean = true,
    /** VW CNS3 (h222): while paused, drops the link after this long without VIDEO_HEARTBEAT from the phone; 0 = never. */
    val pauseSilenceLimitMs: Long = 0,
    /** Size follows this screen (the tablet viewport) instead of a fixed one. */
    val fitScreen: Boolean = false,
    /** CARLIFE_DATA_SUBSCRIBE after auth: 0 navigation, 2 music. Without it the phone sends no MEDIA_INFO / next turn. */
    val subscribe: List<Int> = listOf(0, 2),
) {
    val label: String get() = "$title · ${width}×$height"

    fun withSize(w: Int, h: Int) = copy(width = w, height = h)

    companion object {
        val AUTO = HuProfile("auto", "هذه الشاشة", 1280, 720, channel = "stream", manufacturer = "STREAM",
            model = "CarLife HU emulator", fitScreen = true)
        val VEZEL = HuProfile("vezel", "Honda Vezel", 1280, 720, channel = "20832125", manufacturer = "Honda", model = "Vezel",
            subscribe = listOf(0))   // the logged Vezel subscribes to navigation only
        val SEMIDRIVE_X9 = HuProfile("crv2026", "Honda CR-V 2026 (SEMIDRIVE X9)", 1920, 720, channel = "21580005",
            manufacturer = "SEMIDRIVE", model = "x9 for arm64", board = "honda_3ya")
        val MAZDA_CX5 = HuProfile("cx5", "Mazda CX-5 (Desay G6S)", 1728, 648, channel = "20622116",
            manufacturer = "Desay SV Automotive", model = "G6S")
        val VW_CNS3 = HuProfile("cns3", "VW CNS3", 2240, 976, channel = "20082122", manufacturer = "VW", model = "CNS3",
            pauseSilenceLimitMs = 5600)
        val MOBIS_CCNC = HuProfile("ccnc", "Hyundai Tucson (Mobis CCNC)", 960, 1152, channel = "20022188",
            manufacturer = "Mobis", model = "CCNC", board = "CCNC")
        val PORTRAIT = HuProfile("portrait", "عمودي", 1080, 1728, channel = "stream", manufacturer = "STREAM",
            model = "CarLife HU emulator")

        val ALL = listOf(AUTO, VEZEL, SEMIDRIVE_X9, MAZDA_CX5, VW_CNS3, MOBIS_CCNC, PORTRAIT)

        fun byId(id: String?): HuProfile = ALL.firstOrNull { it.id == id } ?: AUTO

        /**
         * Size for [AUTO]: the viewport, even sides, within what CarLife phones encode (long side <= 1920 landscape,
         * <= 1920 portrait height), never smaller than 640x480.
         */
        fun fit(w: Int, h: Int): Pair<Int, Int> {
            if (w <= 0 || h <= 0) return 1280 to 720
            val landscape = w >= h
            val scale = minOf(1.0, minOf((if (landscape) 1920.0 else 1080.0) / w, (if (landscape) 1080.0 else 1920.0) / h))
            val a = (w * scale).toInt() and 1.inv()
            val b = (h * scale).toInt() and 1.inv()
            if (a < (if (landscape) 640 else 480) || b < 480) return if (landscape) 1280 to 720 else 720 to 1280
            return a to b
        }
    }
}
