package com.autobridge.app.dex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildParkPolicyTest {
    @Test fun appAndNavigatorWindowsWithALaunchedAppAreParked() {
        assertTrue(ChildParkPolicy.eligible("app", "com.whatsapp"))
        assertTrue(ChildParkPolicy.eligible("nav", "ru.yandex.yandexnavi"))
    }

    @Test fun assistantEmptyAndUnnamedWindowsAreReleased() {
        assertFalse(ChildParkPolicy.eligible("alice", "com.google.android.apps.bard"))
        assertFalse(ChildParkPolicy.eligible("app", null))
        assertFalse(ChildParkPolicy.eligible("app", ""))
        assertFalse(ChildParkPolicy.eligible(null, "com.whatsapp"))
    }

    @Test fun expiresAfterTenMinutes() {
        assertFalse(ChildParkPolicy.expired(0, ChildParkPolicy.PARK_MS - 1))
        assertTrue(ChildParkPolicy.expired(0, ChildParkPolicy.PARK_MS))
    }

    @Test fun slotNamesArePlainWords() {
        ChildParkPolicy.requireSlot("app")
        for (bad in listOf("", "App", "app1", "a/b", "x".repeat(17))) {
            assertThrows(IllegalArgumentException::class.java) { ChildParkPolicy.requireSlot(bad) }
        }
    }

    @Test fun parkedAppsGoWhenMemoryIsShort() {
        assertTrue(ChildParkPolicy.releaseOnTrim(15)) // running critical
        assertTrue(ChildParkPolicy.releaseOnTrim(60)) // background, moderate
        assertTrue(ChildParkPolicy.releaseOnTrim(80)) // background, complete
        assertFalse(ChildParkPolicy.releaseOnTrim(5)) // running moderate
        assertFalse(ChildParkPolicy.releaseOnTrim(20)) // UI hidden
        assertFalse(ChildParkPolicy.releaseOnTrim(40)) // background
    }
}
