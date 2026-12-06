package com.autobridge.app

import com.autobridge.app.link.Tcp6Listener
import com.autobridge.app.link.Tcp6Ports
import com.autobridge.emulator.net.Tcp6Link
import com.autobridge.emulator.proto.HuEngine
import com.autobridge.emulator.proto.HuProfile
import com.autobridge.emulator.proto.HuSession
import com.autobridge.emulator.proto.Msg as HuMsg
import com.autobridge.emulator.proto.Pb
import com.autobridge.emulator.proto.Auth
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Six actual loopback TCP sockets, real transport and receiver engine, scripted phone orchestration. */
class CarLifeEncryptedTcp6LoopbackTest {
    @Test fun encryptedSessionOverSixSocketsAndReconnectWithFreshKeys() {
        val first = runSession()
        val second = runSession()
        assertFalse("reconnect must not reuse ciphertext", first.contentEquals(second))
    }

    private fun runSession(): ByteArray {
        val listener = Tcp6Listener(InetAddress.getLoopbackAddress(), Tcp6Ports.DEFAULT.mapValues { 0 },
            dataPort = null, clock = { System.currentTimeMillis() }).open()
        try {
            val link = Tcp6Link.connect(InetAddress.getLoopbackAddress().hostAddress!!,
                Tcp6Ports.DEFAULT.mapValues { listener.boundPort(it.key) })
            val transport = listener.await(5000, "encrypted loopback")
            val incoming = LinkedBlockingQueue<Pair<Int, ByteArray>>()
            val frames = CountDownLatch(1)
            val disconnected = CountDownLatch(1)
            val disconnectCount = java.util.concurrent.atomic.AtomicInteger()
            val frame = AtomicReference<ByteArray>()
            val crypto = CarLifeContentCrypto()
            val gate = CarLifeTcp6EncryptionGate()
            val engine = HuEngine(HuProfile.ENCRYPTED_LAB, link, object : HuSession.Events {
                override fun video(bytes: ByteArray, idr: Boolean) { frame.set(bytes); frames.countDown() }
            }, randomValue = { "2.0;socket" })
            try {
                transport.start({ ch, inner -> incoming.add(ch to inner) }, { _, _ -> }, {
                    disconnectCount.incrementAndGet()
                    disconnected.countDown()
                })
                engine.start()
                fun receive(type: Int): ByteArray {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                    while (System.nanoTime() < deadline) {
                        val item = incoming.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        if (Ch.isCmdStyle(item.first)) {
                            val m = Wire.parseCmd(item.second) ?: continue
                            if (m.type == type) return m.body
                        }
                    }
                    throw AssertionError("Timed out awaiting type " + type.toString(16))
                }
                fun cmd(type: Int, body: ByteArray? = null) {
                    transport.send(Ch.CMD, crypto.protect(Ch.CMD, Wire.cmdInner(type, body)))
                }
                receive(Msg.HU_PROTOCOL_VERSION)
                cmd(Msg.MD_INFO, Pb.join(Pb.str(4, "LAB"), Pb.str(14, "phone"), Pb.str(20, "31")))
                receive(Msg.HU_AUTHEN_REQUEST)
                cmd(Msg.MD_AUTHEN_RESPONSE, Pb.str(1, Auth.expected("LAB", "phone", "31", "socket")))
                receive(Msg.HU_FEATURE_CONFIG_RESPONSE)
                assertTrue(gate.begin())
                assertTrue(crypto.begin())
                cmd(Msg.MD_RSA_PUBLIC_KEY_REQUEST)
                val pub = Pb.parse(receive(Msg.HU_RSA_PUBLIC_KEY_RESPONSE))!!.str(1)!!
                cmd(Msg.MD_AES_KEY_SEND_REQUEST, Pb.str(1, crypto.prepareKey(pub)))
                assertTrue(receive(Msg.HU_AES_REC_RESPONSE).isEmpty())
                assertTrue(crypto.acknowledge())
                assertTrue(gate.acknowledged())
                assertFalse(gate.allowsOutgoing(Ch.VIDEO, 1))
                cmd(Msg.MD_ENCRYPT_READY)
                val init = Pb.parse(crypto.unprotect(receive(Msg.VIDEO_ENCODER_INIT)))!!
                assertEquals(1280, init.int(1))
                assertEquals(720, init.int(2))
                assertTrue(gate.videoInit())
                cmd(Msg.VIDEO_ENCODER_INIT_DONE, Pb.join(Pb.int(1, 1280), Pb.int(2, 720), Pb.int(3, 30)))
                receive(Msg.VIDEO_ENCODER_START)
                val video = byteArrayOf(0, 0, 0, 1, 0x65, 1)
                val encryptedFrame = crypto.protect(Ch.VIDEO, Wire.dataInner(Msg.VIDEO_DATA, 123, video))
                transport.send(Ch.VIDEO, encryptedFrame)
                assertTrue(frames.await(5, TimeUnit.SECONDS))
                assertArrayEquals(video, frame.get())
                engine.post { touch(0, 123, 45) }
                val touch = Pb.parse(crypto.unprotect(receive(HuMsg.TOUCH_ACTION)))!!
                assertEquals(123, touch.int(2))
                assertEquals(45, touch.int(3))
                // Drop the receiver link after real encrypted traffic. The phone transport must notify once.
                link.close()
                assertTrue("disconnect not reported", disconnected.await(5, TimeUnit.SECONDS))
                assertEquals(1, disconnectCount.get())
                return encryptedFrame
            } finally {
                engine.stop("test complete")
                transport.close()
                link.close()
                crypto.close()
                gate.close()
            }
        } finally { listener.close() }
    }
}
