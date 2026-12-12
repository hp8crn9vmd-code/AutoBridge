package com.autobridge.emulator.proto

import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A byte link to the phone with outer headers (USB accessory bulk endpoints, or a TCP socket in tests). */
interface LinkIo {
    /** Blocking read; -1 = the phone is gone. */
    fun read(buf: ByteArray): Int
    fun write(b: ByteArray, off: Int, len: Int)
    fun close()
}

/**
 * Runs one [HuSession] over a [LinkIo]: a reader thread (outer frames -> session), a writer thread (bounded queue,
 * the car's own messages first, microphone dropped before control when the phone stops reading), and one session
 * thread that serialises everything the session does, plus its 100 ms tick. Pure Kotlin.
 */
class HuEngine(
    val profile: HuProfile,
    private val io: LinkIo,
    events: HuSession.Events,
    private val clock: () -> Long = { System.currentTimeMillis() },
    randomValue: (() -> String)? = null,
    strictAuth: Boolean = true,
) {
    private val stopped = AtomicBoolean(false)
    private val exec = Executors.newSingleThreadScheduledExecutor { Thread(it, "hu-session") }
    private val out = LinkedBlockingDeque<Pair<Int, ByteArray>>()
    private val userEvents = events
    private var reader: Thread? = null
    private var writer: Thread? = null
    @Volatile var endReason: String? = null
        private set

    private val wrapped = object : HuSession.Events by events {
        override fun failed(reason: String) {
            events.failed(reason)
            stop(reason)
        }
    }

    val session: HuSession = if (randomValue != null)
        HuSession(profile, ::enqueue, wrapped, clock, randomValue, strictAuth) else HuSession(profile, ::enqueue, wrapped, clock, strictAuth = strictAuth)

    fun start() {
        writer = Thread(::writeLoop, "hu-writer").also { it.start() }
        reader = Thread(::readLoop, "hu-reader").also { it.start() }
        exec.execute { session.start() }
        exec.scheduleWithFixedDelay({ if (!stopped.get()) session.tick() }, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS)
    }

    /** Run [block] on the session thread (touch, keys, pause, microphone). */
    fun post(block: HuSession.() -> Unit) {
        if (stopped.get()) return
        try {
            exec.execute { if (!stopped.get()) session.block() }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    fun stop(reason: String) {
        if (!stopped.compareAndSet(false, true)) return
        endReason = reason
        try {
            exec.execute { session.end(reason) }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
        exec.shutdown()
        try {
            io.close()
        } catch (_: Exception) {
        }
        writer?.interrupt()
        reader?.interrupt()
        userEvents.state(HuSession.State.ENDED, reason)
    }

    val isStopped: Boolean get() = stopped.get()

    private fun enqueue(chan: Int, inner: ByteArray) {
        if (stopped.get()) return
        if (out.size >= QUEUE_LIMIT) {
            // the phone stopped reading: microphone goes first, control is kept
            if (chan == Ch.VR) return
            out.removeIf { it.first == Ch.VR }
        }
        out.addLast(chan to inner)
    }

    private fun readLoop() {
        val buf = ByteArray(64 * 1024)
        val frames = FrameReader()
        try {
            while (!stopped.get()) {
                val n = io.read(buf)
                if (n < 0) {
                    stop("انقطع الاتصال بالهاتف")
                    return
                }
                if (n == 0) continue
                frames.feed(buf, 0, n) { chan, inner ->
                    try {
                        exec.execute { if (!stopped.get()) session.onInner(chan, inner) }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                    }
                }
            }
        } catch (e: ProtocolError) {
            stop("بيانات تالفة من الهاتف: ${e.message}")
        } catch (e: Exception) {
            if (!stopped.get()) stop("خطأ قراءة: ${e.message}")
        }
    }

    private fun writeLoop() {
        try {
            while (!stopped.get()) {
                val (chan, inner) = out.take()
                // Header and inner in one write (ADR 0146): with two transfers, a transfer the phone loses splits the
                // message and shifts every frame after it. The link still chunks a large message (AoaLink.CHUNK).
                val frame = Frames.outer(chan, inner)
                io.write(frame, 0, frame.size)
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (!stopped.get()) stop("خطأ كتابة: ${e.message}")
        }
    }

    companion object {
        const val TICK_MS = 100L
        const val QUEUE_LIMIT = 256
    }
}
