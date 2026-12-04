package com.autobridge.emulator.proto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Byte-for-byte against pc-headunit/carlife_hu.py (the head unit used in CI). */
class WireTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    @Test fun protocolVersion() =
        assertEquals("000400000001800108041002", hex(Frames.cmdInner(Msg.HU_PROTOCOL_VERSION, Pb.join(Pb.int(1, 4), Pb.int(2, 2)))))

    @Test fun heartbeat() = assertEquals("000000000000000000020002", hex(Frames.dataInner(Msg.VIDEO_HEARTBEAT)))

    @Test fun authRequest() = assertEquals("00190000000180480a17322e303b323032362d31302d31342d31322d30312d3333",
        hex(Frames.cmdInner(Msg.HU_AUTHEN_REQUEST, Pb.str(1, "2.0;2026-10-14-12-01-33"))))

    @Test fun authExpected() =
        assertEquals("2fce147802726d1aeae532116434339d", Auth.expected("HUAWEI", "ADY-LX9", "31", "2026-10-14-12-01-33"))

    @Test fun videoInit() = assertEquals("000a00000001800708800a10d005181e2002",
        hex(Frames.cmdInner(Msg.VIDEO_ENCODER_INIT, Pb.join(Pb.int(1, 1280), Pb.int(2, 720), Pb.int(3, 30), Pb.int(4, 2)))))

    @Test fun touchAndKey() {
        assertEquals("00070000000680010800106418c801",
            hex(Frames.cmdInner(Msg.TOUCH_ACTION, Pb.join(Pb.int(1, 0), Pb.int(2, 100), Pb.int(3, 200)))))
        assertEquals("0002000000068008080e", hex(Frames.cmdInner(Msg.TOUCH_CAR_HARD_KEY_CODE, Pb.int(1, HardKey.BACK))))
    }

    @Test fun authResult() = assertEquals("000200000001804a0801", hex(Frames.cmdInner(Msg.HU_AUTHEN_RESULT, Pb.int(1, 1))))

    @Test fun statistic() = assertEquals(
        "00290000000180270a0c333034414334303635313441120676322e332e3418871022083230383332313235280030003800",
        hex(Frames.cmdInner(Msg.STATISTIC_INFO, Pb.join(Pb.str(1, "304AC406514A"), Pb.str(2, "v2.3.4"), Pb.int(3, 2055),
            Pb.str(4, "20832125"), Pb.int(5, 0), Pb.int(6, 0), Pb.int(7, 0)))))

    @Test fun negativeIntIsTenBytes() = assertEquals(11, Pb.int(1, -1).size)

    @Test fun pbRoundTrip() {
        val f = Pb.parse(Pb.join(Pb.int(1, 300), Pb.str(4, "HUAWEI"), Pb.bytes(7, byteArrayOf(1, 2, 3))))!!
        assertEquals(300, f.int(1))
        assertEquals("HUAWEI", f.str(4))
        assertArrayEquals(byteArrayOf(1, 2, 3), f.bytes(7))
        assertNull(f.int(9))
        assertNull(Pb.parse(byteArrayOf(0x0A, 0x05, 1)))   // length beyond the end
    }

    @Test fun innerParse() {
        val m = Frames.parseInner(Ch.CMD, Frames.cmdInner(Msg.MD_INFO, Pb.str(4, "x")))!!
        assertEquals(Msg.MD_INFO, m.type)
        assertEquals("x", Pb.parse(m.body)!!.str(4))
        val d = Frames.parseInner(Ch.VIDEO, Frames.dataInner(Msg.VIDEO_DATA, byteArrayOf(9, 9), 77))!!
        assertEquals(77, d.time)
        assertEquals(2, d.body.size)
        assertNull(Frames.parseInner(Ch.VIDEO, ByteArray(5)))
        assertTrue(Frames.parseInner(Ch.CMD, byteArrayOf(0, 9, 0, 0, 0, 1, 0, 4, 1))!!.truncated)
    }

    @Test fun frameReaderAnySplit() {
        val msgs = listOf(
            Ch.CMD to Frames.cmdInner(Msg.MD_INFO, Pb.str(4, "HUAWEI")),
            Ch.VIDEO to Frames.dataInner(Msg.VIDEO_DATA, ByteArray(70_000) { (it % 251).toByte() }),
            Ch.MEDIA to Frames.dataInner(Msg.MEDIA_DATA, ByteArray(4096)),
            Ch.TOUCH to Frames.cmdInner(Msg.TOUCH_ACTION),
        )
        val stream = msgs.fold(ByteArray(0)) { a, (c, i) -> a + Frames.outer(c, i) }
        for (chunk in listOf(1, 3, 7, 8, 9, 512, 16384, stream.size)) {
            val got = ArrayList<Pair<Int, ByteArray>>()
            val r = FrameReader()
            var p = 0
            while (p < stream.size) {
                val n = minOf(chunk, stream.size - p)
                r.feed(stream, p, n) { c, i -> got += c to i }
                p += n
            }
            assertEquals("chunk $chunk", msgs.size, got.size)
            msgs.zip(got).forEach { (a, b) -> assertEquals(a.first, b.first); assertArrayEquals(a.second, b.second) }
            assertEquals(0, r.pending)
        }
    }

    @Test fun frameReaderDesync() {
        try {
            FrameReader().feed(byteArrayOf(0x7F, 0, 0, 1, 0, 0, 0, 1)) { _, _ -> }
            fail("bad header accepted")
        } catch (_: ProtocolError) {
        }
    }

    @Test fun nal() {
        assertEquals(listOf(7, 8, 5), nalTypes(byteArrayOf(0, 0, 0, 1, 0x67, 1, 0, 0, 1, 0x68, 2, 0, 0, 1, 0x65, 3)))
    }

    @Test fun profileFit() {
        assertEquals(1280 to 720, HuProfile.fit(0, 0))
        assertEquals(1920 to 1080, HuProfile.fit(2560, 1440))
        assertEquals(1340 to 716, HuProfile.fit(1340, 716))
        val (w, h) = HuProfile.fit(1201, 1921)
        assertTrue(w % 2 == 0 && h % 2 == 0 && w <= 1080 && h <= 1920)
        assertEquals(HuProfile.AUTO, HuProfile.byId("nope"))
        assertEquals(HuProfile.VW_CNS3, HuProfile.byId("cns3"))
    }
}
