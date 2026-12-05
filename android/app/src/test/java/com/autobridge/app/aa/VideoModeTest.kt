package com.autobridge.app.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.autobridge.app.aa.AapMessages as M

class VideoModeTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun table() {
        data class Row(val aa: String, val mw: Int, val mh: Int, val density: Int, val w: Int, val h: Int, val bitrate: Int)
        val expected = mapOf(
            VideoMode.R800 to Row("800x480", 0, 0, 120, 800, 480, 4_000_000),
            VideoMode.R1024 to Row("1280x720", 256, 120, 160, 1024, 600, 2_000_000),
            VideoMode.R720 to Row("1280x720", 0, 0, 160, 1280, 720, 4_000_000),
            VideoMode.R1080 to Row("1920x1080", 0, 0, 240, 1920, 1080, 8_000_000),
            VideoMode.WIDE to Row("1280x720", 0, 240, 160, 1280, 480, 4_000_000),
            VideoMode.WIDE_MID to Row("1920x1080", 192, 432, 160, 1728, 648, 5_000_000),
            VideoMode.WIDE_HD to Row("1920x1080", 0, 360, 160, 1920, 720, 6_000_000),
            VideoMode.WIDE_640 to Row("1920x1080", 0, 440, 160, 1920, 640, 6_000_000),
            VideoMode.WIDE_2_1 to Row("1280x720", 0, 80, 160, 1280, 640, 4_000_000),
            VideoMode.WIDE_976 to Row("1920x1080", 0, 244, 160, 2240, 976, 8_000_000),
            VideoMode.WIDE_836 to Row("1920x1080", 0, 244, 160, 1920, 836, 6_000_000),
            VideoMode.PORTRAIT_960 to Row("1080x1920", 120, 640, 160, 960, 1280, 6_000_000),
            VideoMode.PORTRAIT_1152 to Row("1080x1920", 120, 768, 160, 960, 1152, 6_000_000),
            VideoMode.SQUARE_1080 to Row("1920x1080", 840, 0, 160, 1080, 1080, 6_000_000),
        )
        assertEquals(expected.keys, VideoMode.values().toSet())
        for ((m, r) in expected) {
            assertEquals(m.name, r.aa, m.aaResolution)
            assertEquals(m.name, r.mw, m.marginW)
            assertEquals(m.name, r.mh, m.marginH)
            assertEquals(m.name, r.density, m.density)
            assertEquals(m.name, r.w, m.outW)
            assertEquals(m.name, r.h, m.outH)
            assertEquals(m.name, r.bitrate, m.bitrate)
            // CarLife output = the AA frame without margins (WIDE_976 is the exception: the 1920x836 area is scaled into 2240x976)
            if (m != VideoMode.WIDE_976) {
                assertEquals(m.name, m.aaW - m.marginW, m.outW)
                assertEquals(m.name, m.aaH - m.marginH, m.outH)
            }
        }
        assertEquals(VideoMode.R720, VideoMode.DEFAULT)
    }

    @Test
    fun r1024() {
        val m = VideoMode.R1024
        // the 1024x600 center is cut from the 1280x720 AA frame, no scaling: touch 1:1 with a clamp into the area
        assertEquals(1023 to 599, m.mapTouch(1100, 700))
        assertEquals(57 to 301, m.mapTouch(57, 301))
        assertEquals(128f / 1280f, m.crop.u0, 1e-6f)
        assertEquals(1152f / 1280f, m.crop.u1, 1e-6f)
        assertEquals(60f / 720f, m.crop.v0, 1e-6f)
        assertEquals(660f / 720f, m.crop.v1, 1e-6f)
        assertTrue(m.needsTranscode)
        assertEquals(m, m.effective(transcode = false))         // 1:1 with margins: SPS crop in passthrough
        assertEquals(m, m.effective(transcode = true))
        assertEquals("1024×600", m.outLabel)
        assertEquals(VideoMode.R1024, VideoMode.parse("R1024"))
    }

    @Test
    fun cropFractions() {
        for (m in listOf(VideoMode.R800, VideoMode.R720, VideoMode.R1080)) assertTrue(m.name, m.crop.isNone)
        val c = VideoMode.WIDE.crop
        assertFalse(c.isNone)
        assertEquals(0f, c.u0, 1e-6f)
        assertEquals(1f, c.u1, 1e-6f)
        assertEquals(120f / 720f, c.v0, 1e-6f)          // 0.1667
        assertEquals(600f / 720f, c.v1, 1e-6f)          // 0.8333
        assertTrue(VideoMode.WIDE.needsTranscode)
        assertFalse(VideoMode.R1080.needsTranscode)
    }

    @Test
    fun effectiveAndParse() {
        assertEquals(VideoMode.WIDE, VideoMode.WIDE.effective(transcode = false))
        assertEquals(VideoMode.WIDE, VideoMode.WIDE.effective(transcode = true))
        assertEquals(VideoMode.R1080, VideoMode.R1080.effective(transcode = false))
        assertEquals(VideoMode.R800, VideoMode.R800.effective(transcode = false))
        assertEquals(VideoMode.WIDE, VideoMode.parse("WIDE"))
        assertEquals(VideoMode.R720, VideoMode.parse(null))
        assertEquals(VideoMode.R720, VideoMode.parse("мусор"))
    }

    @Test
    fun describeLine() {
        assertEquals(
            "видео-режим WIDE: AA 1280x720 margins 0x240 density 160, CarLife 1280x480, кроп v 0.167..0.833",
            VideoMode.WIDE.describe(),
        )
        assertEquals(
            "видео-режим R720: AA 1280x720 margins 0x0 density 160, CarLife 1280x720, без кропа",
            VideoMode.R720.describe(),
        )
    }

    @Test
    fun touchMappingR720IsIdentity() {
        assertEquals(640 to 360, VideoMode.R720.mapTouch(640, 360))
        assertEquals(0 to 0, VideoMode.R720.mapTouch(0, 0))
        assertEquals(40 to 675, VideoMode.R720.mapTouch(40, 675))
        for (m in listOf(VideoMode.R800, VideoMode.R1080)) assertEquals(m.name, 7 to 9, m.mapTouch(7, 9))
    }

    @Test
    fun touchMappingWideIsContentSpace() {
        val w = VideoMode.WIDE
        assertEquals(640 to 0, w.mapTouch(640, 0))
        assertEquals(640 to 479, w.mapTouch(640, 479))
        assertEquals(38 to 441, w.mapTouch(38, 441))         // the grid button on Desay G6S
        assertEquals(1279 to 240, w.mapTouch(1279, 240))
        // outside the HU frame - clamp into the 1280x480 UI area
        assertEquals(0 to 0, w.mapTouch(-5, -300))
        assertEquals(1279 to 479, w.mapTouch(2000, 900))
        assertEquals(1919 to 719, VideoMode.WIDE_HD.mapTouch(2000, 900))
        assertEquals(57 to 661, VideoMode.WIDE_HD.mapTouch(57, 661))
        assertEquals(180f / 1080f, VideoMode.WIDE_HD.crop.v0, 1e-6f)
        assertEquals(900f / 1080f, VideoMode.WIDE_HD.crop.v1, 1e-6f)
        // h521: margins at the bottom (SPS crop) while transcoding is forced - the transcoder cuts the top 720 lines (v up)
        val bottom = VideoMode.WIDE_HD.cropFor(marginsAtBottom = true)
        assertEquals(360f / 1080f, bottom.v0, 1e-6f)
        assertEquals(1f, bottom.v1, 1e-6f)
        assertEquals(VideoMode.WIDE_HD.crop, VideoMode.WIDE_HD.cropFor(marginsAtBottom = false))
        assertTrue(VideoMode.R720.cropFor(marginsAtBottom = true).isNone)
        val mid = VideoMode.WIDE_MID
        assertEquals(1727 to 647, mid.mapTouch(2000, 900))
        assertEquals(864 to 324, mid.mapTouch(864, 324))
        assertEquals(96f / 1920f, mid.crop.u0, 1e-6f)
        assertEquals(1824f / 1920f, mid.crop.u1, 1e-6f)
        assertEquals(216f / 1080f, mid.crop.v0, 1e-6f)
        assertEquals(864f / 1080f, mid.crop.v1, 1e-6f)
        assertTrue(mid.needsTranscode)
        val c640 = VideoMode.WIDE_640
        assertEquals(1919 to 639, c640.mapTouch(2000, 900))
        assertEquals(57 to 601, c640.mapTouch(57, 601))
        assertEquals(220f / 1080f, c640.crop.v0, 1e-6f)
        assertEquals(860f / 1080f, c640.crop.v1, 1e-6f)
        assertEquals(0f, c640.crop.u0, 1e-6f)
        assertEquals(1f, c640.crop.u1, 1e-6f)
        assertTrue(c640.needsTranscode)
        assertEquals("1920×640", c640.outLabel)
        assertEquals(VideoMode.WIDE_640, VideoMode.parse("WIDE_640"))
        assertEquals(listOf(VideoMode.WIDE, VideoMode.WIDE_MID, VideoMode.WIDE_HD, VideoMode.WIDE_640, VideoMode.WIDE_2_1, VideoMode.WIDE_976, VideoMode.WIDE_836), VideoMode.values().toList().subList(4, 11))
    }

    @Test
    fun square1080() {
        // Honda e:NS1 (ADR 0105): the 1080×1080 center of 1920×1080 one to one - SPS crop, no transcoding
        val s = VideoMode.SQUARE_1080
        assertTrue(s.spsCropable)
        assertEquals(s, s.effective(false))
        assertEquals(s, s.effective(true))
        assertEquals("1080×1080", s.outLabel)
        assertEquals(1079 to 1079, s.mapTouch(2000, 2000))
        assertEquals(540 to 540, s.mapTouch(540, 540))
        val c = CustomVideoMode(1080, 1080)
        assertEquals(c.aaResolution, s.aaResolution)
        assertEquals(c.marginW to c.marginH, s.marginW to s.marginH)
        assertEquals(VideoMode.SQUARE_1080, VideoMode.parse("SQUARE_1080"))
    }

    @Test
    fun wide21() {
        val k = VideoMode.WIDE_2_1
        assertEquals(1279 to 639, k.mapTouch(2000, 900))
        assertEquals(57 to 601, k.mapTouch(57, 601))
        assertEquals(0f, k.crop.u0, 1e-6f)
        assertEquals(1f, k.crop.u1, 1e-6f)
        assertEquals(40f / 720f, k.crop.v0, 1e-6f)
        assertEquals(680f / 720f, k.crop.v1, 1e-6f)
        assertTrue(k.needsTranscode)
        assertEquals(k, k.effective(transcode = false))
        assertEquals("1280×640", k.outLabel)
        assertEquals(VideoMode.WIDE_2_1, VideoMode.parse("WIDE_2_1"))
    }

    @Test
    fun wide976() {
        val k = VideoMode.WIDE_976
        assertEquals(122f / 1080f, k.crop.v0, 1e-6f)
        assertEquals(958f / 1080f, k.crop.v1, 1e-6f)
        assertEquals(0f, k.crop.u0, 1e-6f)
        assertEquals(1f, k.crop.u1, 1e-6f)
        assertTrue(k.needsTranscode)
        assertEquals(VideoMode.WIDE_836, k.effective(transcode = false))
        // the 1920x836 AA working area is scaled into the 2240x976 HU frame: touch is rescaled and clamped into the area
        assertEquals(1919 to 835, k.mapTouch(3000, 2000))
        assertEquals(960 to 418, k.mapTouch(1120, 488))
        assertEquals(0 to 0, k.mapTouch(0, 0))
        assertEquals(1919 to 835, k.mapTouch(2239, 975))
        assertEquals("2240×976", k.outLabel)
        assertEquals(VideoMode.WIDE_976, VideoMode.parse("WIDE_976"))
        // a removed mode from old prefs - the default mode
        assertEquals(VideoMode.DEFAULT, VideoMode.parse("R1440"))
    }

    @Test
    fun coreMapsTouchByMode() {
        val core = AaBridgeCore({ _, _ -> })
        val peer = FakePeer()
        core.peer = peer
        core.onCarlifeTouch(0, 640, 0)                       // default R720: 1:1
        core.videoMode = VideoMode.WIDE
        core.onCarlifeTouch(0, 640, 0)
        core.onCarlifeTouch(2, 640, 479)
        core.onCarlifeTouch(1, 640, 500)
        assertEquals(
            listOf(Triple(0, 640, 0), Triple(0, 640, 0), Triple(2, 640, 479), Triple(1, 640, 479)),
            peer.touches.toList(),
        )
    }

    @Test
    fun coreLogsRawAndMappedTouch() {
        val logs = ArrayList<String>()
        val core = AaBridgeCore({ l, _ -> logs.add(l) })
        core.peer = FakePeer()
        core.videoMode = VideoMode.WIDE
        core.onCarlifeTouch(0, 640, 500)
        assertTrue(logs.toString(), logs.any { it.contains("640,500") && it.contains("640,479") })
    }

    @Test
    fun densityDescribeMarksOverride() {
        assertEquals(VideoMode.R720.describe(), VideoMode.R720.describe(AaDensity.AUTO))
        assertEquals(
            "видео-режим R720: AA 1280x720 margins 0x0 density 200 (вручную, авто 160), CarLife 1280x720, без кропа",
            VideoMode.R720.describe(200),
        )
    }

    @Test
    fun densityParseAndStep() {
        assertEquals(listOf(100, 120, 140, 160, 180, 200, 220, 240, 260, 280), AaDensity.VALUES)
        assertEquals(AaDensity.AUTO, AaDensity.parse(0))
        assertEquals(200, AaDensity.parse(200))
        assertEquals(AaDensity.AUTO, AaDensity.parse(210))      // off the grid
        assertEquals(AaDensity.AUTO, AaDensity.parse(320))      // out of range
        assertEquals(AaDensity.AUTO, AaDensity.parse(80))
        // from auto - the neighboring value from the mode's density
        assertEquals(180, AaDensity.step(AaDensity.AUTO, 160, up = true))
        assertEquals(140, AaDensity.step(AaDensity.AUTO, 160, up = false))
        assertEquals(100, AaDensity.step(AaDensity.AUTO, 120, up = false))
        assertEquals(280, AaDensity.step(AaDensity.AUTO, 320, up = false))      // auto above the grid maximum
        assertEquals(AaDensity.AUTO, AaDensity.step(AaDensity.AUTO, 320, up = true))
        // we stay at the edges
        assertEquals(280, AaDensity.step(280, 160, up = true))
        assertEquals(100, AaDensity.step(100, 160, up = false))
        assertEquals(220, AaDensity.step(200, 160, up = true))
    }
}
