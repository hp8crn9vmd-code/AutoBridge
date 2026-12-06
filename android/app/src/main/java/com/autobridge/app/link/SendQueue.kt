package com.autobridge.app.link

import com.autobridge.app.Ch
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The write queue of one stream (USB AOA, debug TCP, dongle) with priorities (stage 4, ADR 0089).
 *
 * There used to be one FIFO for all channels: a command or an audio chunk waited until all video frames before it were gone.
 * Now there are three classes: control (CMD, TOUCH), audio (MEDIA, TTS, VR), video. The writer takes from the highest non-empty one.
 * Within a channel the order is unchanged (FIFO), so INIT -> DATA of one channel and video frames are not reordered.
 * Over Wi-Fi (tcp6) the channels go over independent sockets anyway, so head units already live with messages reordered across channels.
 *
 * A pure class without Android: tested on the JVM.
 */
class SendQueue<T>(private val chanOf: (T) -> Int) {
    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()
    private val classes = Array(CLASSES) { ArrayDeque<T>() }
    private val perChan = IntArray(MAX_CHAN + 1)
    private var total = 0

    fun put(item: T) = lock.withLock {
        classes[classOf(chanOf(item))].addLast(item)
        count(chanOf(item), +1)
        notEmpty.signal()
    }

    /** Put a transition marker behind every currently queued priority class.
     * Caller must gate subsequent ordinary submissions until the marker is written/acknowledged.
     * A single writer also finishes its current packet before taking this marker.
     */
    fun putAfterPending(item: T) = lock.withLock {
        classes[VIDEO].addLast(item)
        count(chanOf(item), +1)
        notEmpty.signal()
    }

    /** The next by priority; waits until one appears. */
    fun take(): T = lock.withLock {
        while (total == 0) notEmpty.await()
        pollLocked()!!
    }

    /** Like [take], but no longer than [timeoutMs]; null - empty. */
    fun poll(timeoutMs: Long): T? = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (total == 0) {
            if (left <= 0) return null
            left = notEmpty.awaitNanos(left)
        }
        pollLocked()
    }

    private fun pollLocked(): T? {
        for (q in classes) {
            val item = q.pollFirst() ?: continue
            count(chanOf(item), -1)
            return item
        }
        return null
    }

    /** Remove the elements for which [pred] holds; returns what was removed, in order. */
    fun removeIf(pred: (T) -> Boolean): List<T> = lock.withLock {
        val out = ArrayList<T>()
        for (q in classes) {
            val it = q.iterator()
            while (it.hasNext()) {
                val item = it.next()
                if (pred(item)) {
                    it.remove()
                    count(chanOf(item), -1)
                    out += item
                }
            }
        }
        out
    }

    val size: Int get() = lock.withLock { total }

    fun size(chan: Int): Int = lock.withLock { if (chan in perChan.indices) perChan[chan] else 0 }

    private fun count(chan: Int, d: Int) {
        total += d
        if (chan in perChan.indices) perChan[chan] += d
    }

    companion object {
        private const val CLASSES = 3
        private const val MAX_CHAN = 6
        const val CONTROL = 0
        const val AUDIO = 1
        const val VIDEO = 2

        /** Channel class: control above audio, audio above video; an unknown channel counts as control. */
        fun classOf(chan: Int): Int = when (chan) {
            Ch.VIDEO -> VIDEO
            Ch.MEDIA, Ch.TTS, Ch.VR -> AUDIO
            else -> CONTROL
        }
    }
}
