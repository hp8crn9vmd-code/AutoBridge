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
    /**
     * Width / height of the car's CarLife window when it differs from the size the head unit asks for; 0 = the window
     * is the whole video area. Honda e:NS1: asks landscape, the window between its status and climate bars is nearly
     * square, and the picture sits at the top of it (ADR 0105).
     */
    val windowAspect: Float = 0f,
    /** Synthetic laboratory profile only; no claim about any production car. */
    val requireContentEncryption: Boolean = false,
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

        /**
         * Honda e:NS1 (Alpine 31AA/31BA): asks a landscape size (ADR 0090; the exact size and channel are not in any
         * log yet, 1280x720 as the other Hondas), shows it in a nearly square window. Lets AutoBridge's SQUARE_1080
         * mode be checked without the car.
         */
        val ENS1 = HuProfile("ens1", "Honda e:NS1", 1280, 720, channel = "stream", manufacturer = "Alpine",
            model = "31AA (e:NS1)", windowAspect = 1f)

        val ENCRYPTED_LAB = HuProfile("encrypted_lab", "CarLife RSA/AES LAB (USB)", 1280, 720,
            channel = "stream", manufacturer = "LAB", model = "Encrypted test receiver", startInBurst = false,
            requireContentEncryption = true)

        val ALL = listOf(AUTO, VEZEL, SEMIDRIVE_X9, MAZDA_CX5, VW_CNS3, MOBIS_CCNC, PORTRAIT, ENS1, ENCRYPTED_LAB)

        fun byId(id: String?): HuProfile = ALL.firstOrNull { it.id == id } ?: AUTO

        /** x, y, width, height inside the video area. */
        data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

        /** The car's CarLife window in a [boxW]x[boxH] area: centred, largest with [windowAspect]; 0 = the whole area. */
        fun window(boxW: Int, boxH: Int, windowAspect: Float): Box {
            if (windowAspect <= 0f || boxW <= 0 || boxH <= 0) return Box(0, 0, boxW, boxH)
            val w = minOf(boxW.toFloat(), boxH * windowAspect).toInt()
            val h = minOf(boxH.toFloat(), boxW / windowAspect).toInt()
            return Box((boxW - w) / 2, (boxH - h) / 2, w, h)
        }

        /**
         * The phone's [videoW]x[videoH] picture in that window, aspect kept: centred in a whole-area window, at the
         * top of a car window (what the e:NS1 does with a 16:9 frame).
         */
        fun picture(boxW: Int, boxH: Int, videoW: Int, videoH: Int, windowAspect: Float): Box {
            val win = window(boxW, boxH, windowAspect)
            if (videoW <= 0 || videoH <= 0 || win.w <= 0 || win.h <= 0) return win
            val scale = minOf(win.w.toFloat() / videoW, win.h.toFloat() / videoH)
            val w = (videoW * scale).toInt()
            val h = (videoH * scale).toInt()
            val y = if (windowAspect > 0f) win.y else win.y + (win.h - h) / 2
            return Box(win.x + (win.w - w) / 2, y, w, h)
        }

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
