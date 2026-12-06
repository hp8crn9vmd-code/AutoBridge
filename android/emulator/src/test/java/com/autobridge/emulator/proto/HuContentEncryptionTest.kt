package com.autobridge.emulator.proto

import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

/** Scripted independent phone, not a claim of an AutoBridge APK end-to-end test. */
class HuContentEncryptionTest {
    private class Lab {
        var now = 1000L
        val sent = ArrayList<Message>()
        val failures = ArrayList<String>()
        var video: ByteArray? = null
        val audio = ArrayList<Pair<Int, ByteArray>>()
        val key = "Test123456789ABC".toByteArray()
        val s = HuSession(HuProfile.ENCRYPTED_LAB, { ch, inner -> sent += Frames.parseInner(ch, inner)!! },
            object : HuSession.Events {
                override fun failed(reason: String) { failures += reason }
                override fun video(frame: ByteArray, idr: Boolean) { video = frame }
                override fun audio(chan: Int, pcm: ByteArray, gain: Float) { audio += chan to pcm }
            }, { now }, { "2.0;lab" })

        fun cmd(type: Int, body: ByteArray = ByteArray(0)) = s.onInner(Ch.CMD, Frames.cmdInner(type, body))
        fun transform(mode: Int, body: ByteArray): ByteArray {
            if (body.isEmpty()) return body
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(mode, SecretKeySpec(key, "AES"))
            return cipher.doFinal(body)
        }
        fun encrypt(body: ByteArray) = transform(Cipher.ENCRYPT_MODE, body)
        fun decrypt(body: ByteArray) = transform(Cipher.DECRYPT_MODE, body)
        fun auth() {
            s.start()
            cmd(Msg.MD_INFO, Pb.join(Pb.str(4, "LAB"), Pb.str(14, "phone"), Pb.str(20, "31")))
            assertFalse(sent.any { it.type == Msg.VIDEO_ENCODER_INIT })
            cmd(Msg.MD_AUTHEN_RESPONSE, Pb.str(1, Auth.expected("LAB", "phone", "31", "lab")))
            val features = Pb.parse(sent.last { it.type == Msg.HU_FEATURE_CONFIG_RESPONSE }.body)!!
            assertTrue(features.all(2).mapNotNull { (it as? ByteArray)?.let(Pb::parse) }
                .any { it.str(1) == "CONTENT_ENCRYPTION" && it.int(2) == 1 })
        }
        fun exchange() {
            cmd(Msg.MD_RSA_PUBLIC_KEY_REQUEST)
            val response = sent.last { it.type == Msg.HU_RSA_PUBLIC_KEY_RESPONSE }
            val pub = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(Pb.parse(response.body)!!.str(1)!!)))
            val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            rsa.init(Cipher.ENCRYPT_MODE, pub)
            cmd(Msg.MD_AES_KEY_SEND_REQUEST, Pb.str(1, Base64.getEncoder().encodeToString(rsa.doFinal(key))))
            assertEquals(Msg.HU_AES_REC_RESPONSE, sent.last().type)
            assertFalse(sent.any { it.type == Msg.VIDEO_ENCODER_INIT })
        }
        fun ready() { auth(); exchange(); cmd(Msg.MD_ENCRYPT_READY) }
    }

    @Test fun encryptedHandshakeVideoTouchAndMic() {
        val l = Lab()
        l.ready()
        val init = l.sent.last { it.type == Msg.VIDEO_ENCODER_INIT }
        val fields = Pb.parse(l.decrypt(init.body))!!
        assertEquals(1280, fields.int(1))
        assertEquals(720, fields.int(2))
        l.cmd(Msg.VIDEO_ENCODER_INIT_DONE, l.encrypt(Pb.join(Pb.int(1, 1280), Pb.int(2, 720), Pb.int(3, 30))))
        assertEquals(HuSession.State.STREAMING, l.s.state)
        val frame = byteArrayOf(0, 0, 0, 1, 0x65, 1)
        l.s.onInner(Ch.VIDEO, Frames.dataInner(Msg.VIDEO_DATA, l.encrypt(frame)))
        assertArrayEquals(frame, l.video)
        l.s.touch(0, 123, 45)
        val touch = Pb.parse(l.decrypt(l.sent.last { it.type == Msg.TOUCH_ACTION }.body))!!
        assertEquals(123, touch.int(2))
        assertEquals(45, touch.int(3))
        l.cmd(Msg.MIC_RECORD_WAKEUP_START)
        val pcm = byteArrayOf(1, 2, 3, 4)
        assertTrue(l.s.micData(pcm))
        assertArrayEquals(pcm, l.decrypt(l.sent.last { it.type == Msg.VR_MIC_DATA }.body))
        assertTrue(l.failures.isEmpty())
    }

    @Test fun timeoutBeforeKeyExchange() {
        val l = Lab()
        l.auth()
        l.now += HuSession.AUTH_TIMEOUT_MS
        l.s.tick()
        assertEquals(HuSession.State.ENDED, l.s.state)
        assertEquals(1, l.failures.size)
    }

    @Test fun rejectsMalformedKeyAndPrematureReady() {
        val l = Lab()
        l.auth()
        l.cmd(Msg.MD_RSA_PUBLIC_KEY_REQUEST)
        l.cmd(Msg.MD_AES_KEY_SEND_REQUEST, Pb.str(1, "not-a-key"))
        assertEquals(HuSession.State.ENDED, l.s.state)
        val second = Lab()
        second.auth()
        second.cmd(Msg.MD_ENCRYPT_READY)
        assertEquals(HuSession.State.ENDED, second.s.state)
    }

    @Test fun rejectsMalformedCiphertextWithoutPlaintextFallback() {
        val l = Lab()
        l.ready()
        l.cmd(Msg.VIDEO_ENCODER_INIT_DONE, byteArrayOf(1, 2, 3))
        assertEquals(HuSession.State.ENDED, l.s.state)
        assertEquals(1, l.failures.size)
    }
}
