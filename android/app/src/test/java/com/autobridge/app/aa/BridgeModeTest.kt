package com.autobridge.app.aa

import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class BridgeModeTest {
    private class MemoryPrefs : ContextWrapper(null) {
        val values = mutableMapOf<String, Any>()
        private val editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when (method.name) {
                "putString" -> { values[args!![0] as String] = args[1]; proxy }
                "apply" -> null
                else -> error("Unexpected editor ${method.name}")
            }
        } as SharedPreferences.Editor
        private val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getString" -> values[args!![0] as String] ?: args[1]
                "edit" -> editor
                else -> error("Unexpected preferences ${method.name}")
            }
        } as SharedPreferences
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
    }

    @Test fun defaultIsDesktopAndJunkFallsBackToIt() {
        assertEquals(BridgeMode.DESKTOP, BridgeMode.DEFAULT)
        assertEquals(BridgeMode.DESKTOP, BridgeMode.parse(null))
        assertEquals(BridgeMode.DESKTOP, BridgeMode.parse(""))
        assertEquals(BridgeMode.DESKTOP, BridgeMode.parse("DESKTOP"))      // the key, not the constant name
        assertEquals(BridgeMode.ANDROID_AUTO, BridgeMode.parse("aa"))
        assertEquals(BridgeMode.DESKTOP, BridgeMode.parse("desktop"))
    }

    @Test fun keysAreUniqueAndRoundTrip() {
        assertEquals(BridgeMode.values().size, BridgeMode.values().map { it.key }.toSet().size)
        for (m in BridgeMode.values()) assertEquals(m, BridgeMode.parse(m.key))
    }

    @Test fun desktopIsAndroid13Plus() {
        assertEquals(33, BridgeMode.DESKTOP_MIN_SDK)
        assertFalse(BridgeMode.desktopSupported(29))
        assertFalse(BridgeMode.desktopSupported(32))
        assertTrue(BridgeMode.desktopSupported(33))
        assertTrue(BridgeMode.desktopSupported(37))
    }

    @Test fun effectiveModeBelowAndroid13IsAlwaysAndroidAuto() {
        for (sdk in listOf(0, 29, 31, 32)) {
            assertEquals(BridgeMode.ANDROID_AUTO, BridgeMode.effective(BridgeMode.DESKTOP, sdk))
            assertEquals(BridgeMode.ANDROID_AUTO, BridgeMode.effective(BridgeMode.ANDROID_AUTO, sdk))
        }
    }

    @Test fun effectiveModeOnAndroid13PlusFollowsTheSetting() {
        for (sdk in listOf(33, 34, 36, 37)) {
            assertEquals(BridgeMode.DESKTOP, BridgeMode.effective(BridgeMode.DESKTOP, sdk))
            assertEquals(BridgeMode.ANDROID_AUTO, BridgeMode.effective(BridgeMode.ANDROID_AUTO, sdk))
        }
    }

    @Test fun hostIsReusedOnlyInTheSameMode() {
        for (a in BridgeMode.values()) for (b in BridgeMode.values()) assertEquals(a == b, BridgeMode.hostReusable(a, b))
    }

    @Test fun withAndroidAutoDisabledTheModeIsAlwaysDesktop() {
        assertFalse(BridgeMode.AA_ENABLED)
        val context = MemoryPrefs()
        assertEquals(BridgeMode.DESKTOP, AaPrefs(context).bridgeMode)
        // an old saved value "aa" (e.g. after a settings transfer) does not change the mode
        AaPrefs(context).bridgeMode = BridgeMode.ANDROID_AUTO
        assertEquals(BridgeMode.DESKTOP, AaPrefs(context).bridgeMode)
    }

    @Test fun storedDesktopOnOldAndroidStaysStoredButIsAppliedAsAndroidAuto() {
        val context = MemoryPrefs()
        AaPrefs(context).bridgeMode = BridgeMode.DESKTOP
        val stored = AaPrefs(context).bridgeMode
        assertEquals(BridgeMode.DESKTOP, stored)      // after updating to Android 13 the choice is not lost
        assertEquals(BridgeMode.ANDROID_AUTO, BridgeMode.effective(stored, 31))
        assertEquals(BridgeMode.DESKTOP, BridgeMode.effective(stored, 34))
    }
}
