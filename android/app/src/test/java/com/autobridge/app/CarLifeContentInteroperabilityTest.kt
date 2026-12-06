package com.autobridge.app

import com.autobridge.emulator.proto.Ch as HuCh
import com.autobridge.emulator.proto.Frames
import com.autobridge.emulator.proto.HuProfile
import com.autobridge.emulator.proto.HuSession
import com.autobridge.emulator.proto.Message
import com.autobridge.emulator.proto.Msg as HuMsg
import com.autobridge.emulator.proto.Pb
import com.autobridge.emulator.proto.Auth
import org.junit.Assert.*
import org.junit.Test

/**
 * Actual AutoBridge sender crypto + actual emulator receiver session, connected at the
 * inner-message boundary. The phone session orchestration is scripted; no Android USB
 * hardware, codec, touch injection or app lifecycle is involved.
 */
class CarLifeContentInteroperabilityTest {
    private class Link {
        val crypto = CarLifeContentCrypto()
        val sent = ArrayList<Message>()
        val failures = ArrayList<String>()
        var video: ByteArray? = null
        val audio = ArrayList<Pair<Int, ByteArray>>()
        var now = 1000L
        val hu = HuSession(HuProfile.ENCRYPTED_LAB, { c, i -> sent += Frames.parseInner(c, i)!! },
            object : HuSession.Events {
                override fun failed(reason: String) { failures += reason }
                override fun video(frame: ByteArray, idr: Boolean) { video = frame }
                override fun audio(chan: Int, pcm: ByteArray, gain: Float) { audio += chan to pcm }
            }, { now }, { "2.0;interop" })

        fun send(ch: Int, inner: ByteArray) = hu.onInner(ch, crypto.protect(ch, inner))
        fun cmd(type: Int, body: ByteArray? = null) = send(Ch.CMD, Wire.cmdInner(type, body))
        fun message(type: Int): Message = sent.last { it.type == type }
        fun lastBody(type: Int) = crypto.unprotect(message(type).body)
        fun connect() {
            hu.start()
            cmd(Msg.MD_INFO, Pb.join(Pb.str(4, "LAB"), Pb.str(14, "phone"), Pb.str(20, "31")))
            cmd(Msg.MD_AUTHEN_RESPONSE, Pb.str(1, Auth.expected("LAB", "phone", "31", "interop")))
            assertFalse(sent.any { it.type == HuMsg.VIDEO_ENCODER_INIT })
            val features = Pb.parse(message(HuMsg.HU_FEATURE_CONFIG_RESPONSE).body)!!
            assertTrue(features.all(2).mapNotNull { (it as? ByteArray)?.let(Pb::parse) }
                .any { it.str(1) == "CONTENT_ENCRYPTION" && it.int(2) == 1 })
            assertTrue(crypto.begin())
            cmd(Msg.MD_RSA_PUBLIC_KEY_REQUEST)
            val pub = Pb.parse(message(HuMsg.HU_RSA_PUBLIC_KEY_RESPONSE).body)!!.str(1)!!
            val wrapped = crypto.prepareKey(pub)
            cmd(Msg.MD_AES_KEY_SEND_REQUEST, Pb.str(1, wrapped))
            assertTrue(message(HuMsg.HU_AES_REC_RESPONSE).body.isEmpty())
            assertTrue(crypto.acknowledge())
            cmd(Msg.MD_ENCRYPT_READY)
            val init = Pb.parse(lastBody(HuMsg.VIDEO_ENCODER_INIT))!!
            assertEquals(1280, init.int(1))
            assertEquals(720, init.int(2))
            cmd(Msg.VIDEO_ENCODER_INIT_DONE, Pb.join(Pb.int(1, 1280), Pb.int(2, 720), Pb.int(3, 30)))
            assertEquals(HuSession.State.STREAMING, hu.state)
            assertTrue(failures.isEmpty())
        }
        fun close() { hu.end("lab complete"); crypto.close() }
    }

    @Test fun actualEnginesRoundTripOnAllSixChannels() {
        val l = Link()
        try {
            l.connect()
            val frame = byteArrayOf(0, 0, 0, 1, 0x65, 1)
            l.send(Ch.VIDEO, Wire.dataInner(Msg.VIDEO_DATA, 123, frame))
            assertArrayEquals(frame, l.video)
            val pcm = ByteArray(34) { it.toByte() }
            for ((channel, type) in listOf(Ch.MEDIA to HuMsg.MEDIA_DATA, Ch.TTS to HuMsg.TTS_DATA, Ch.VR to HuMsg.VR_DATA)) {
                l.send(channel, Wire.dataInner(type, 124, pcm))
                assertEquals(channel, l.audio.last().first)
                assertArrayEquals(pcm, l.audio.last().second)
            }
            l.hu.touch(0, 123, 45)
            val touch = Pb.parse(l.lastBody(HuMsg.TOUCH_ACTION))!!
            assertEquals(123, touch.int(2))
            assertEquals(45, touch.int(3))
            assertEquals(HuCh.TOUCH, l.message(HuMsg.TOUCH_ACTION).chan)
            l.cmd(HuMsg.MIC_RECORD_WAKEUP_START)
            assertTrue(l.hu.micData(pcm))
            assertArrayEquals(pcm, l.lastBody(HuMsg.VR_MIC_DATA))
            l.hu.pause()
            assertEquals(HuSession.State.PAUSED, l.hu.state)
            l.hu.resume()
            assertEquals(HuSession.State.STREAMING, l.hu.state)
            assertTrue(l.failures.isEmpty())
        } finally { l.close() }
    }

    @Test fun freshSessionKeysAndMalformedCiphertextRejection() {
        // ECB is unauthenticated: valid padding is possible by chance. Verify session isolation
        // by comparing ciphertext for the same message and by refusing a structurally invalid packet.
        val first = Link()
        val second = Link()
        try {
            first.connect()
            second.connect()
            val packet = Wire.dataInner(Msg.VIDEO_DATA, 123, ByteArray(64) { it.toByte() })
            val a = first.crypto.protect(Ch.VIDEO, packet)
            val b = second.crypto.protect(Ch.VIDEO, packet)
            assertFalse(a.contentEquals(b))
            second.hu.onInner(Ch.VIDEO, Wire.dataInner(Msg.VIDEO_DATA, 123, byteArrayOf(1, 2, 3)))
            assertEquals(HuSession.State.ENDED, second.hu.state)
            assertEquals(1, second.failures.size)
            assertEquals(HuSession.State.STREAMING, first.hu.state)
        } finally { first.close(); second.close() }
    }
}
