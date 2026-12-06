package com.autobridge.app.dex

import org.junit.Assert.assertEquals
import org.junit.Test

class SpaceProbeTest {
    @Test fun userTypesAreShortened() {
        assertEquals("managed", SpaceProbe.shortType("android.os.usertype.profile.MANAGED"))
        assertEquals("private", SpaceProbe.shortType("android.os.usertype.profile.PRIVATE"))
        assertEquals("clone", SpaceProbe.shortType("android.os.usertype.profile.CLONE"))
    }
}
