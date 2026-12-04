package com.autobridge.emulator.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The engine end to end over an in-memory link, with a scripted phone on the other side. */
class HuEngineTest {
    private class Pipe : LinkIo {
        val toHu = PipedOutputStream()
        private val huIn = PipedInputStream(toHu, 1 shl 20)
        val fromHu = LinkedBlockingQueue<ByteArray>()
        @Volatile var closed = false
        override fun read(buf: ByteArray): Int = try { huIn.read(buf) } catch (e: Exception) { if (closed) -1 else throw e }
        override fun write(b: ByteArray, off: Int, len: Int) { if (closed) throw java.io.IOException("closed"); fromHu.put(b.copyOfRange(off, off + len)) }
        override fun close() { closed = true; try { toHu.close() } catch (_: Exception) {} }
    }

    @Test fun handshakeAndVideoOverTheLink() {
        val pipe = Pipe()
        val frames = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val e = HuEngine(HuProfile.VEZEL, pipe, object : HuSession.Events {
            override fun video(frame: ByteArray, idr: Boolean) = frames.countDown()
            override fun state(s: HuSession.State, note: String) { if (s == HuSession.State.ENDED) ended.countDown() }
        }, randomValue = { "2.0;2026-10-14-12-01-33" })
        e.start()
        val got = ArrayList<Message>()
        val r = FrameReader()
        fun pump(until: (List<Message>) -> Boolean) {
            val deadline = System.currentTimeMillis() + 5000
            while (!until(got) && System.currentTimeMillis() < deadline) {
                val b = pipe.fromHu.poll(100, TimeUnit.MILLISECONDS) ?: continue
                r.feed(b) { c, i -> got += Frames.parseInner(c, i)!! }
            }
        }
        fun send(chan: Int, inner: ByteArray) { pipe.toHu.write(Frames.outer(chan, inner)); pipe.toHu.flush() }

        pump { it.any { m -> m.type == Msg.HU_PROTOCOL_VERSION } }
        send(Ch.CMD, Frames.cmdInner(Msg.MD_INFO, Pb.join(Pb.str(4, "HUAWEI"), Pb.str(14, "ADY-LX9"), Pb.str(20, "31"))))
        pump { it.any { m -> m.type == Msg.HU_AUTHEN_REQUEST } }
        send(Ch.CMD, Frames.cmdInner(Msg.MD_AUTHEN_RESPONSE, Pb.str(1, Auth.expected("HUAWEI", "ADY-LX9", "31", "2026-10-14-12-01-33"))))
        pump { it.any { m -> m.type == Msg.HU_AUTHEN_RESULT } }
        send(Ch.CMD, Frames.cmdInner(Msg.VIDEO_ENCODER_INIT_DONE, Pb.join(Pb.int(1, 1280), Pb.int(2, 720))))
        send(Ch.VIDEO, Frames.dataInner(Msg.VIDEO_DATA, byteArrayOf(0, 0, 0, 1, 0x65, 1)))
        assertTrue(frames.await(5, TimeUnit.SECONDS))
        e.post { hardKey(HardKey.HOME) }
        pump { it.any { m -> m.type == Msg.TOUCH_CAR_HARD_KEY_CODE } }
        pump { it.any { m -> m.type == Msg.VIDEO_HEARTBEAT } }
        assertEquals(1, got.count { it.type == Msg.HU_AUTHEN_RESULT })
        assertEquals(HuSession.State.STREAMING, e.session.state)

        // the phone goes away: the engine ends by itself
        pipe.closed = true
        pipe.toHu.close()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        assertTrue(e.isStopped)
    }
}
