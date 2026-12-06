package com.autobridge.app.link

import com.autobridge.app.Ch
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SendQueueTest {
    private data class M(val chan: Int, val id: Int)

    private fun q() = SendQueue<M> { it.chan }

    private fun drain(q: SendQueue<M>): List<M> = generateSequence { q.poll(0) }.toList()

    @Test fun controlBeforeAudioBeforeVideoAndFifoInsideChannel() {
        val q = q()
        q.put(M(Ch.VIDEO, 1)); q.put(M(Ch.VIDEO, 2)); q.put(M(Ch.MEDIA, 3)); q.put(M(Ch.CMD, 4))
        q.put(M(Ch.VIDEO, 5)); q.put(M(Ch.TTS, 6)); q.put(M(Ch.CMD, 7)); q.put(M(Ch.TOUCH, 8))
        assertEquals(listOf(4, 7, 8, 3, 6, 1, 2, 5), drain(q).map { it.id })
        assertEquals(0, q.size)
    }

    @Test fun encryptionMarkerCannotOvertakePendingClearPackets() {
        val q = q()
        q.put(M(Ch.VIDEO, 1)); q.put(M(Ch.MEDIA, 2)); q.put(M(Ch.CMD, 3)); q.put(M(Ch.TOUCH, 4))
        q.putAfterPending(M(Ch.CMD, 5))
        assertEquals(2, q.size(Ch.CMD))
        assertEquals(listOf(3, 4, 2, 1, 5), drain(q).map { it.id })
        assertEquals(0, q.size)
    }

    @Test fun commandSentBeforeVideoStillGoesFirst() {
        // INIT_DONE (CMD) before the first frame: priority only preserves the order
        val q = q()
        q.put(M(Ch.CMD, 1)); q.put(M(Ch.VIDEO, 2))
        assertEquals(listOf(1, 2), drain(q).map { it.id })
    }

    @Test fun countsPerChannelAndTotal() {
        val q = q()
        repeat(3) { q.put(M(Ch.VIDEO, it)) }
        q.put(M(Ch.MEDIA, 9)); q.put(M(Ch.CMD, 10))
        assertEquals(5, q.size)
        assertEquals(3, q.size(Ch.VIDEO))
        assertEquals(1, q.size(Ch.MEDIA))
        assertEquals(0, q.size(Ch.TOUCH))
        assertEquals(0, q.size(99))
        q.take()
        assertEquals(4, q.size)
        assertEquals(0, q.size(Ch.CMD))
    }

    @Test fun removeIfKeepsOthersAndCounts() {
        val q = q()
        q.put(M(Ch.MEDIA, 1)); q.put(M(Ch.VIDEO, 2)); q.put(M(Ch.MEDIA, 3)); q.put(M(Ch.TTS, 4))
        val gone = q.removeIf { it.chan == Ch.MEDIA }
        assertEquals(listOf(1, 3), gone.map { it.id })
        assertEquals(0, q.size(Ch.MEDIA))
        assertEquals(listOf(4, 2), drain(q).map { it.id })
    }

    @Test fun takeWaitsForPut() {
        val q = q()
        val got = CountDownLatch(1)
        var item: M? = null
        val t = Thread { item = q.take(); got.countDown() }.apply { start() }
        assertFalse(got.await(100, TimeUnit.MILLISECONDS))
        q.put(M(Ch.CMD, 42))
        assertTrue(got.await(2, TimeUnit.SECONDS))
        assertEquals(42, item?.id)
        t.join()
    }

    @Test fun pollTimesOutOnEmpty() {
        assertNull(q().poll(20))
    }

    @Test fun takeIsInterruptible() {
        val q = q()
        var interrupted = false
        val t = Thread { try { q.take() } catch (_: InterruptedException) { interrupted = true } }.apply { start() }
        Thread.sleep(50)
        t.interrupt()
        t.join(2000)
        assertTrue(interrupted)
    }

    @Test fun classes() {
        assertEquals(SendQueue.CONTROL, SendQueue.classOf(Ch.CMD))
        assertEquals(SendQueue.CONTROL, SendQueue.classOf(Ch.TOUCH))
        assertEquals(SendQueue.AUDIO, SendQueue.classOf(Ch.MEDIA))
        assertEquals(SendQueue.AUDIO, SendQueue.classOf(Ch.TTS))
        assertEquals(SendQueue.AUDIO, SendQueue.classOf(Ch.VR))
        assertEquals(SendQueue.VIDEO, SendQueue.classOf(Ch.VIDEO))
    }

    @Test fun writeWatchMeasuresStallAndWindowMax() {
        val w = WriteWatch()
        assertEquals(0, w.stallMs(1000))
        w.begin(1000)
        assertEquals(700, w.stallMs(1700))
        w.end(1800)
        assertEquals(0, w.stallMs(1900))
        w.begin(2000); w.end(2050)
        assertEquals(800, w.takeMaxMs(2100))
        assertEquals(0, w.takeMaxMs(2200))        // window reset
        w.begin(3000)
        assertEquals(1500, w.takeMaxMs(4500))     // a hanging write is also visible
        w.end(5000)
        assertEquals(2000, w.takeMaxMs(5100))
    }
}
