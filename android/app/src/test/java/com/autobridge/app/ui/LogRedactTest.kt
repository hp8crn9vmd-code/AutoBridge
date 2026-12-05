package com.autobridge.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LogRedactTest {
    @Test fun masksMacKeepingTheLastTwoBytes() {
        assertEquals("BT XX:XX:XX:XX:9A:bc ok", LogRedact.text("BT 00:1A:7d:DA:9A:bc ok"))
        assertEquals("wifi XX-XX-XX-XX-EE-FF", LogRedact.text("wifi aa-bb-cc-dd-EE-FF"))
    }

    @Test fun leavesTimesHexDumpsAndLongerChainsAlone() {
        for (s in listOf("12:30:45.123 WL start", "00 1a 7d da 9a bc", "aa:bb:cc:dd:ee:ff:11", "fe80::1", "aa:bb-cc:dd:ee:ff"))
            assertEquals(s, LogRedact.text(s))
    }
}
