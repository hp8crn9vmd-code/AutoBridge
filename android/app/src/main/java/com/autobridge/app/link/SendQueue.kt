package com.autobridge.app.link

import com.autobridge.app.Ch
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Очередь записи одного потока (USB AOA, debug-TCP, свисток) с приоритетами (этап 4, ADR 0089).
 *
 * Раньше была одна FIFO на все каналы: команда или кусок звука ждали, пока уйдут все кадры видео перед ними.
 * Теперь три класса: управление (CMD, TOUCH), звук (MEDIA, TTS, VR), видео. Писатель берёт из старшего непустого.
 * Внутри канала порядок прежний (FIFO), поэтому INIT -> DATA одного канала и кадры видео не переставляются.
 * По Wi-Fi (tcp6) каналы и так идут независимыми сокетами, так что ГУ уже живут с переставленными между каналами сообщениями.
 *
 * Чистый класс без Android: тестируется на JVM.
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

    /** Следующее по приоритету; ждёт, пока не появится. */
    fun take(): T = lock.withLock {
        while (total == 0) notEmpty.await()
        pollLocked()!!
    }

    /** Как [take], но не дольше [timeoutMs]; null - пусто. */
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

    /** Убрать из очереди элементы, для которых [pred] истинен; что убрано - по порядку. */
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

        /** Класс канала: управление выше звука, звук выше видео; неизвестный канал - как управление. */
        fun classOf(chan: Int): Int = when (chan) {
            Ch.VIDEO -> VIDEO
            Ch.MEDIA, Ch.TTS, Ch.VR -> AUDIO
            else -> CONTROL
        }
    }
}
