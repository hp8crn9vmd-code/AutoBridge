// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.aa

import org.junit.Assert.*
import org.junit.Test

class DesktopVideoSelectionTest {
    @Test fun autoLocksHuNativeGeometryUntilANewTransportSession() {
        val first = DesktopVideoSelection(DesktopResolution.AUTO, 0)
        val mode = first.resolve(1024, 768)
        assertEquals(1024 to 768, mode.outW to mode.outH)
        assertSame(mode, first.resolve(1600, 900)) // repeated INIT / software reconnect
        assertEquals(213, first.densityFor(mode))
        val next = DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(1280, 720)
        assertEquals(1280 to 720, next.outW to next.outH)
    }
    @Test fun crvWiredAutoTakesTheWideScreenInsteadOf4by3OrNothing() {
        for ((w, h) in listOf(1024 to 768, 0 to 0)) {
            val selection = DesktopVideoSelection(DesktopResolution.AUTO, 0)
            val mode = selection.resolve(w, h, crvWired = true)
            assertEquals(1920 to 720, mode.outW to mode.outH)
            assertSame(mode, selection.resolve(1280, 720, crvWired = true)) // locked like any AUTO choice
        }
    }
    @Test fun crvRuleNeedsTheFlagAutoTheExactRequestAndTheEncoder() {
        assertEquals(1024 to 768, DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(1024, 768).let { it.outW to it.outH })
        assertEquals(1280 to 720, DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(1280, 720, crvWired = true).let { it.outW to it.outH })
        assertEquals(1280 to 720, DesktopVideoSelection(DesktopResolution.CUSTOM, 0, 1280, 720).resolve(1024, 768, crvWired = true)
            .let { it.outW to it.outH })
        val noWide = DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(1024, 768, crvWired = true) { w, _ -> w < 1920 }
        assertEquals(1024 to 768, noWide.outW to noWide.outH)
    }
    @Test fun invalidOrMissingInitLocksSafe720FallbackEvenIfValidInitArrivesLater() {
        for ((w, h) in listOf(0 to 0, -2 to 720, 8192 to 4320, 1281 to 720, 1082 to 1920, 720 to 1922, Int.MAX_VALUE to Int.MAX_VALUE)) {
            val selection = DesktopVideoSelection(DesktopResolution.AUTO, 0)
            val fallback = selection.resolve(w, h)
            assertEquals(1280 to 720, fallback.outW to fallback.outH)
            assertSame(fallback, selection.resolve(1024, 768))
        }
    }
    @Test fun fixedPresetsIgnoreHuRequestsAndRemainNativeWithoutCroppingOrTouchScaling() {
        for (preset in DesktopResolution.entries.filter { it != DesktopResolution.AUTO && it != DesktopResolution.CUSTOM }) {
            val selection = DesktopVideoSelection(preset, 200)
            val mode = selection.resolve(800, 480)
            assertEquals(preset.width to preset.height, mode.outW to mode.outH)
            assertEquals(mode.outW to mode.outH, mode.aaW to mode.aaH)
            assertEquals(mode.outW - 1 to mode.outH - 1, mode.mapTouch(mode.outW - 1, mode.outH - 1))
            assertTrue(mode.crop.isNone)
            assertTrue(DesktopVideoGeometry.matchesNative(mode))
            assertEquals(200, selection.densityFor(mode))
        }
    }
    @Test fun customFullHdSnapshotPreservesEveryPixelAndRequestedDensity() {
        val selection = DesktopVideoSelection(DesktopResolution.CUSTOM, 640, 1920, 1080)
        val mode = selection.resolve(1280, 720)
        assertEquals(1920 to 1080, mode.outW to mode.outH)
        assertEquals(mode.outW to mode.outH, mode.aaW to mode.aaH)
        assertEquals(1919 to 1079, mode.mapTouch(1919, 1079))
        assertEquals(640, selection.densityFor(mode))
        assertSame(mode, selection.resolve(800, 480))
    }
    @Test fun displaySizeFollowsTheAaVideoSetting() {
        for ((video, size) in listOf(VideoMode.R1080 to (1920 to 1080), VideoMode.R720 to (1280 to 720), VideoMode.R800 to (800 to 480),
            VideoMode.R1024 to (1024 to 600), VideoMode.WIDE_HD to (1920 to 720), VideoMode.WIDE_836 to (1920 to 836))) {
            val mode = DesktopVideoSelection.forAaVideo(video, 0).resolve(1024, 768) // the head unit's request is ignored
            assertEquals(video.name, size, mode.outW to mode.outH)
            assertEquals(video.bitrate, mode.bitrate)
        }
        val custom = DesktopVideoSelection.forAaVideo(CustomVideoMode(1600, 700), 0).resolve()
        assertEquals(1600 to 700, custom.outW to custom.outH)
    }

    @Test fun oversizedLandscapeShrinksKeepingTheAspect() {
        assertEquals(1920 to 836, DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(2240, 976).let { it.outW to it.outH })
        assertEquals(1920 to 1080, DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(2560, 1440).let { it.outW to it.outH })
        // the encoder does not take 1920: shrink further with the same aspect
        val small = DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(2240, 976) { w, _ -> w <= 1600 }
        assertTrue(small.outW <= 1600)
        assertEquals(2240.0 / 976, small.outW.toDouble() / small.outH, 0.02)
        // a fixed preset does not touch the HU request
        assertEquals(1280 to 720, DesktopVideoSelection(DesktopResolution.R1280_720, 0).resolve(2240, 976).let { it.outW to it.outH })
        assertNull(DesktopGeometryPolicy.fitLandscape(1280, 720))
        assertNull(DesktopGeometryPolicy.fitLandscape(976, 2240))
    }
    @Test fun aaVideoOutsideTheDisplayLimitsFallsBackToAuto() {
        // 2240×976 (WIDE_976 with transcoding) is wider than 1920: as the head unit asks, without a request - 1280×720
        val wide = DesktopVideoSelection.forAaVideo(VideoMode.WIDE_976, 0)
        assertEquals(1024 to 768, wide.resolve(1024, 768).let { it.outW to it.outH })
        val noInit = DesktopVideoSelection.forAaVideo(VideoMode.WIDE_976, 0).resolve()
        assertEquals(1280 to 720, noInit.outW to noInit.outH)
        // without transcoding WIDE_976 becomes WIDE_836, and it fits
        val passthrough = DesktopVideoSelection.forAaVideo(VideoMode.WIDE_976.effective(false), 200).resolve()
        assertEquals(1920 to 836, passthrough.outW to passthrough.outH)
    }

    @Test fun invalidCustomInputsAreRejectedRatherThanRoundedOrClamped() {
        for ((w, h) in listOf(1921 to 1080, 1920 to 1081, 639 to 480, 640 to 479, 1082 to 1920, 720 to 1922)) {
            assertThrows(IllegalArgumentException::class.java) { DesktopVideoSelection(DesktopResolution.CUSTOM, 160, w, h) }
        }
        for (dpi in listOf(-1, 95, 641, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { DesktopVideoSelection(DesktopResolution.CUSTOM, dpi, 1920, 1080) }
        }
    }
    @Test fun proportionalDpiAndBoundedParentPolicyDoNotAdoptLargeChildBuffers() {
        // short side < 600 dp, otherwise Gboard splits the keyboard in half
        assertEquals(160, DesktopGeometryPolicy.density(480))
        assertEquals(200, DesktopGeometryPolicy.density(720))
        assertEquals(213, DesktopGeometryPolicy.density(768))
        assertEquals(250, DesktopGeometryPolicy.density(900))
        assertEquals(300, DesktopGeometryPolicy.density(1080))
        for (h in 480..1080 step 2) assertTrue(h * 160 / DesktopGeometryPolicy.density(h) < 600)
        assertTrue(DesktopGeometryPolicy.accepts(640, 480))
        assertTrue(DesktopGeometryPolicy.accepts(1600, 900))
        assertTrue(DesktopGeometryPolicy.accepts(1920, 1080))
        assertFalse(DesktopGeometryPolicy.accepts(3200, 1800))
        assertFalse(DesktopGeometryPolicy.accepts(1023, 768))
        assertFalse(DesktopGeometryPolicy.accepts(800, 902))
        assertFalse(DesktopGeometryPolicy.accepts(480, 640))
        assertEquals(DesktopResolution.R1600_900, DesktopResolution.restore(null))
        assertEquals(DesktopResolution.R1600_900, DesktopResolution.restore("corrupt"))
    }

    @Test fun portraitGeometryIsAcceptedOnlyForTheOwnDesktop() {
        assertTrue(DesktopGeometryPolicy.acceptsNative(960, 1152))
        assertFalse(DesktopGeometryPolicy.accepts(960, 1152)) // DeX and separate displays stay landscape
        assertTrue(DesktopGeometryPolicy.acceptsNative(720, 1280))
        assertTrue(DesktopGeometryPolicy.acceptsNative(960, 1138))
        assertTrue(DesktopGeometryPolicy.acceptsNative(1280, 720)) // landscape as before
        assertFalse(DesktopGeometryPolicy.acceptsNative(960, 1139))
        assertFalse(DesktopGeometryPolicy.acceptsNative(1082, 1920))
        assertFalse(DesktopGeometryPolicy.acceptsNative(720, 1922))
    }

    @Test fun portraitDensityFollowsTheShortSide() {
        assertEquals(267, DesktopGeometryPolicy.density(960, 1152))
        assertEquals(200, DesktopGeometryPolicy.density(1280, 720))
        assertEquals(200, DesktopGeometryPolicy.density(720, 1280))
        assertEquals(267, NativeDesktopGeometry(960, 1152).density)
        assertEquals(200, NativeDesktopGeometry(1280, 720).density)
    }

    @Test fun portraitAaVideoModeGivesPortraitDesktop() {
        val mode = DesktopVideoSelection.forAaVideo(VideoMode.PORTRAIT_1152, 0).resolve(1280, 720)
        assertEquals(960 to 1152, mode.outW to mode.outH)
        assertTrue(DesktopVideoGeometry.matchesNative(mode))
        val portrait960 = DesktopVideoSelection.forAaVideo(VideoMode.PORTRAIT_960, 0).resolve()
        assertEquals(960 to 1280, portrait960.outW to portrait960.outH)
    }

    @Test fun autoFollowsPortraitInitAndKeepsLandscapeAsBefore() {
        val portrait = DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(960, 1138)
        assertEquals(960 to 1138, portrait.outW to portrait.outH)
        assertEquals(267, portrait.density)
        assertTrue(DesktopVideoGeometry.matchesNative(portrait))
        val landscape = DesktopVideoSelection(DesktopResolution.AUTO, 0).resolve(1138, 960)
        assertEquals(1138 to 960, landscape.outW to landscape.outH)
        assertEquals(267, landscape.density)
    }

    @Test fun landscapeVideoSettingFollowsAPortraitHeadUnit() {
        // Honda e:NS1: vertical screen; a 1280×720 desktop filled only part of it
        val mode = DesktopVideoSelection.forAaVideo(VideoMode.R720, 0).resolve(1080, 1440)
        assertEquals(1080 to 1440, mode.outW to mode.outH)
        assertTrue(DesktopVideoGeometry.matchesNative(mode))
        // larger than the portrait limits: scaled down, aspect kept, even sides
        val big = DesktopVideoSelection.forAaVideo(VideoMode.R720, 0).resolve(1440, 1920)
        assertEquals(1080 to 1440, big.outW to big.outH)
        // a landscape request keeps the chosen setting
        val wide = DesktopVideoSelection.forAaVideo(VideoMode.R720, 0).resolve(1024, 768)
        assertEquals(1280 to 720, wide.outW to wide.outH)
        // an explicit portrait choice is kept
        val chosen = DesktopVideoSelection.forAaVideo(VideoMode.PORTRAIT_960, 0).resolve(1080, 1440)
        assertEquals(960 to 1280, chosen.outW to chosen.outH)
    }

    @Test fun squareModeFillsTheENs1Window() {
        // Honda e:NS1 (ADR 0105): the HU asks for a landscape frame, the window is almost square - a 1080×1080 desktop
        val mode = DesktopVideoSelection.forAaVideo(VideoMode.SQUARE_1080, 0).resolve(1280, 720)
        assertEquals(1080 to 1080, mode.outW to mode.outH)
        assertTrue(DesktopVideoGeometry.matchesNative(mode))
        // if the HU itself asks for portrait, take its size
        val asked = DesktopVideoSelection.forAaVideo(VideoMode.SQUARE_1080, 0).resolve(1080, 1440)
        assertEquals(1080 to 1440, asked.outW to asked.outH)
    }

    @Test fun fitPortraitRejectsLandscapeAndTinySizes() {
        assertNull(DesktopGeometryPolicy.fitPortrait(1280, 720))
        assertNull(DesktopGeometryPolicy.fitPortrait(0, 0))
        assertNull(DesktopGeometryPolicy.fitPortrait(300, 400))
        assertEquals(960 to 1138, DesktopGeometryPolicy.fitPortrait(960, 1138))
        assertEquals(1080 to 1918, DesktopGeometryPolicy.fitPortrait(1081, 1920))
    }

    @Test fun portraitShrinksUntilThePhoneEncoderTakesIt() {
        // an encoder with height up to 1088 (a common case): does not take 1080x1728 - shrink with the same aspect
        val tall = { _: Int, h: Int -> h <= 1088 }
        val fit = DesktopGeometryPolicy.fitPortrait(1200, 1920, tall)!!
        assertTrue(fit.second <= 1088 && fit.first >= DesktopGeometryPolicy.PORTRAIT_MIN_WIDTH)
        val mode = DesktopVideoSelection.forAaVideo(VideoMode.R720, 0).resolve(1200, 1920, encoderSupports = tall)
        assertEquals(fit, mode.outW to mode.outH)
        // the encoder takes no portrait at all - the desktop is landscape, as in the setting
        val none = DesktopVideoSelection.forAaVideo(VideoMode.R720, 0).resolve(1200, 1920) { _, _ -> false }
        assertEquals(1280 to 720, none.outW to none.outH)
    }

    @Test fun ens1DesktopTakesTheSizeTheHeadUnitAsksFor() {
        assertTrue(CarPreset.followsHu(CarPreset.HONDA_ENS1, VideoMode.SQUARE_1080, customRes = false))
        val mode = DesktopVideoSelection.forAaVideo(VideoMode.SQUARE_1080, 0, followHu = true).resolve(1024, 768)
        assertEquals(1024, mode.outW)
        assertEquals(768, mode.outH)
    }

    @Test fun ens1UserChoiceWinsOverTheHeadUnit() {
        assertFalse(CarPreset.followsHu(CarPreset.HONDA_ENS1, VideoMode.R720, customRes = false))
        assertFalse(CarPreset.followsHu(CarPreset.HONDA_ENS1, VideoMode.SQUARE_1080, customRes = true))
        assertFalse(CarPreset.followsHu(CarPreset.HONDA_VEZEL_2022, VideoMode.R720, customRes = false))
        assertFalse(CarPreset.followsHu(null, VideoMode.SQUARE_1080, customRes = false))
    }
}
