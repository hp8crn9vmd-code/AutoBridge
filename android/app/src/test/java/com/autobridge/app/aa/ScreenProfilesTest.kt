package com.autobridge.app.aa

import org.junit.Assert.*
import org.junit.Test

class ScreenProfilesTest {
    private class MapKv : ScreenProfiles.Kv {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String?) {
            if (value == null) m.remove(key) else m[key] = value
        }
    }

    private val car = mapOf("fps" to "FPS30", "dpi" to "0")
    private val tablet = mapOf("fps" to "FPS60", "dpi" to "240")

    @Test fun firstScreenStartsFromCurrentSettings() {
        val p = ScreenProfiles(MapKv())
        val e = p.enter("Honda|1920x720", "Honda 1920x720", car)
        assertEquals(car, e.settings)
        assertFalse(e.restored)
        assertFalse(e.changed)
        assertEquals("Honda 1920x720", p.lastLabel())
    }

    @Test fun eachScreenGetsBackItsOwnSettings() {
        val p = ScreenProfiles(MapKv())
        p.enter("car", "car", car)
        // on the tablet a person changed settings (the shared ones are now its), then the car again
        val t = p.enter("tab", "tab", car)
        assertFalse(t.restored)
        val back = p.enter("car", "car", tablet)          // the shared ones now are the edits for the tablet
        assertTrue(back.restored)
        assertTrue(back.changed)
        assertEquals(car, back.settings)
        val tabAgain = p.enter("tab", "tab", car)
        assertEquals(tablet, tabAgain.settings)
    }

    @Test fun sameScreenKeepsEditsMadeWithoutTheCar() {
        val p = ScreenProfiles(MapKv())
        p.enter("car", "car", car)
        val e = p.enter("car", "car", tablet)               // an edit between trips - for the same car
        assertEquals(tablet, e.settings)
        assertFalse(e.restored)
        assertFalse(e.changed)
    }

    @Test fun newKeysFromCurrentAreKeptWhenRestoring() {
        val p = ScreenProfiles(MapKv())
        p.enter("a", "a", mapOf("fps" to "FPS30"))
        p.enter("b", "b", mapOf("fps" to "FPS30"))
        val e = p.enter("a", "a", mapOf("fps" to "FPS15", "range" to "AUTO"))
        assertEquals(mapOf("fps" to "FPS30", "range" to "AUTO"), e.settings)
    }

    @Test fun onlyTheLastSixteenScreensAreKept() {
        val kv = MapKv()
        val p = ScreenProfiles(kv)
        for (i in 0 until 20) p.enter("s$i", "s$i", car)
        assertEquals((4 until 20).map { "s$it" }, p.known())
        assertNull(kv.get("p|s0"))
        assertNotNull(kv.get("p|s19"))
    }

    @Test fun encodingSurvivesSeparators() {
        val s = mapOf("a=b" to "x;y", "p%" to "%3B")
        assertEquals(s, ScreenProfiles.decode(ScreenProfiles.encode(s)))
    }
}
