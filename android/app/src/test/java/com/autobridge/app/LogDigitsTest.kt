package com.autobridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LogDigitsTest {
    @Test fun arabicDigitsBecomeWestern() {
        assertEquals("выход в CarLife 18.6 fps", LogDigits.ascii("выход в CarLife ١٨٫٦ fps"))
        assertEquals("1,234", LogDigits.ascii("١٬٢٣٤"))
        assertEquals("0123456789", LogDigits.ascii("۰۱۲۳۴۵۶۷۸۹"))
    }

    @Test fun arabicWordsStay() {
        assertEquals("DEX: سطح المكتب 800×1168 جاهز", LogDigits.ascii("DEX: سطح المكتب ٨٠٠×١١٦٨ جاهز"))
    }

    @Test fun plainLineIsNotCopied() {
        val s = "EMBED app: статус READY -> STARTING"
        assertSame(s, LogDigits.ascii(s))
    }
}
