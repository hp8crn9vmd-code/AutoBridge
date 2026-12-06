package com.autobridge.app.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HuProfilesTest {
    private val names = HuQuirks().names

    private fun channel(ch: String?) = HuProfiles.forChannel(ch).map { it.flag }.toSet()

    @Test fun everyRowNamesARealFlag() {
        for (p in HuProfiles.ALL) assertTrue(p.flag, p.flag in names)
    }

    @Test fun everyFlagIsRecognisedByARowExceptTheVwIdPair() {
        val covered = HuProfiles.ALL.map { it.flag }.toSet()
        assertEquals(setOf("huVw20082138"), names - covered)
    }

    @Test fun everyRowHasAWayToMatch() {
        for (p in HuProfiles.ALL) assertTrue(p.flag, p.info.isNotEmpty() || p.channels.isNotEmpty() || p.channelPrefixes.isNotEmpty())
    }

    @Test fun channelsGiveTheSameFlagsAsTheOldIfChain() {
        assertEquals(setOf("huMobisNx4c"), channel("20022188"))
        assertEquals(setOf("huDesayG6S"), channel("20622116"))
        assertEquals(setOf("huHondaVezel", "huHonda"), channel("20832125"))
        assertEquals(setOf("huToyotaDesay"), channel("21050016"))
        assertEquals(setOf("huHonda20772104", "huHonda"), channel("20772104"))
        assertEquals(setOf("huHonda20772122", "huHonda"), channel("20772122"))
        assertEquals(setOf("huHonda"), channel("20772121"))
        assertEquals(setOf("huKia20032131"), channel("20032131"))
        assertEquals(setOf("huMazda20622111"), channel("20622111"))
        assertEquals(setOf("huSemidriveX9"), channel("21580005"))
        assertEquals(setOf("huBonAuto20362105"), channel("20362105"))
        assertEquals(setOf("huVw20082120"), channel("20082120"))
        assertEquals(setOf("huVw20082120", "huVwCns3_20082122"), channel("20082122"))
        assertEquals(setOf("huVw20082120"), channel("20082134"))
        assertEquals(setOf("huVw20082120", "huIdleVideoHeartbeat", "huVwCns2Delphi"), channel("20082114"))
        assertEquals(setOf("huVw20082120", "huIdleVideoHeartbeat"), channel("21290002"))
        assertEquals(emptySet<String>(), channel("20082138"))   // VW ID: the name + channel pair, not a row
        assertEquals(emptySet<String>(), channel(null))
        assertEquals(emptySet<String>(), channel("2077"))       // a Honda prefix needs a full 8-digit channel
        assertEquals(emptySet<String>(), channel("207712345"))
    }

    @Test fun huInfoNeedsEveryGivenField() {
        fun info(m: String?, mo: String?, p: String? = null, b: String? = null) =
            HuProfiles.forInfo(HuInfoMatch(m, mo, p, b)).map { it.flag }.toSet()
        assertEquals(setOf("huDesayG6S"), info("Desay SV Automotive", "G6S"))
        assertEquals(emptySet<String>(), info("Desay SV Automotive", "G6SA"))
        assertEquals(setOf("huPioneerRm56"), info("Pioneer", "RM56E8B"))
        assertEquals(emptySet<String>(), info("Pioneer", "other"))
        assertEquals(setOf("huHyundaiCn7"), info("QTI", "sm6150_au for arm64", "wp_cn7cpe_cn"))
        assertEquals(setOf("huMobisNx4c"), info(null, null, null, "CCNC"))
        assertEquals(setOf("huMobisNx4c"), info("Mobis", "CCNC"))
        assertEquals(setOf("huVwBt1420"), info("VW BT 1420", "VW BT 1420"))
        assertEquals(emptySet<String>(), info(null, null))
    }

    @Test fun hondaLogNamesTheChannel() {
        val logs = mutableListOf<String>()
        val core = AaBridgeCore(log = { m, _ -> logs += m })
        core.onHuStatistic("20832199")
        assertTrue(core.huHonda)
        assertEquals(1, logs.count { it.startsWith("BRIDGE ГУ Honda (channel 20832199)") })
        core.onHuStatistic("20832199")
        assertEquals(1, logs.count { it.startsWith("BRIDGE ГУ Honda (channel 20832199)") })
    }
}
