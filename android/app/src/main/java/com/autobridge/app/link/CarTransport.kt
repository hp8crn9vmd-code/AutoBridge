package com.autobridge.app.link

/**
 * CarLife transport properties. For USB the values are exactly those before the abstraction appeared.
 * kind goes to the log as the line «транспорт=…» and to the WL log.
 */
class TransportCaps(
    /** usb-aoa, tcp-debug and usb-tcp (one stream with an outer header), tcp6 (6 Baidu sockets without an outer header). */
    val kind: String,
    /** A stream with the outer header [chan u32][len u32] (USB AOA, debug TCP). */
    val outerHeader: Boolean,
    /** Each channel has its own socket and a writer per channel. */
    val separateSockets: Boolean,
    /** A drop arrives as a system event (USB_ACCESSORY_DETACHED), not only as EOF. */
    val nativeDetach: Boolean,
) {
    /**
     * For the head unit this is a "USB accessory": audio and the desktop behave as over a cable (USB_AOA, debug TCP and the dongle).
     * The phone's physical USB has nothing to do with it: detach via accessoryList, usb-to-air and desktop recovery
     * check USB_AOA specifically.
     */
    val usbLike: Boolean get() = this === USB_AOA || this === TCP_DEBUG || this === USB_TCP

    companion object {
        val USB_AOA = TransportCaps("usb-aoa", outerHeader = true, separateSockets = false, nativeDetach = true)
        val TCP_DEBUG = TransportCaps("tcp-debug", outerHeader = true, separateSockets = false, nativeDetach = false)
        val TCP6 = TransportCaps("tcp6", outerHeader = false, separateSockets = true, nativeDetach = false)
        /** The dongle: a stick in the head unit's USB pushes the accessory stream over one TCP socket to the phone (port 7250). */
        val USB_TCP = TransportCaps("usb-tcp", outerHeader = true, separateSockets = false, nativeDetach = false)
    }
}

/**
 * CarLife transport at the "channel + inner message" level (inner = the 8/12-byte inner header + body).
 * The protocol (CarLifeSession) does not know how the channels lie on the wire: one stream with an outer header or a socket per channel.
 */
interface CarTransport {
    val caps: TransportCaps

    /** For the log and the screen: the accessory description or the head-unit address. */
    val label: String

    /**
     * Start reading and writing. sink calls are serialised (one thread at a time), onWritten too.
     * onClosed is called at most once and only on a drop from the transport side, not after close().
     */
    fun start(
        sink: (chan: Int, inner: ByteArray) -> Unit,
        onWritten: (chan: Int, inner: ByteArray) -> Unit,
        onClosed: (reason: String) -> Unit,
    )

    /**
     * Writing as Baidu does: 8 bytes of the outer header in one write, the whole inner in one write (h242, Mobis CCNC).
     * Only the stream with an outer header needs it; transports without one ignore it.
     */
    fun setWholeWrites(on: Boolean) {}

    /** Non-blocking enqueue of an inner into the channel queue. */
    fun send(chan: Int, inner: ByteArray)

    /** Single-stream transition marker: drain already queued clear packets first.
     * The session must prevent normal writes until the marker is acknowledged.
     */
    fun sendAfterPending(chan: Int, inner: ByteArray) {
        throw UnsupportedOperationException("Ordered content transition not supported")
    }

    /** Close everything, wake the threads. Idempotent, does not call onClosed. */
    fun close()

    /** Bytes received from the head unit (all channels). */
    val rxBytes: Long

    /** Messages in the queue holding channel chan (the stream has one shared queue for all channels). */
    fun queueSize(chan: Int): Int

    /**
     * Drop from the queue the not-yet-written inners of channel chan for which [pred] holds; returns how many were dropped.
     * Does not touch the video counters (audio is not in them). By default cleans nothing.
     */
    fun dropQueued(chan: Int, pred: (ByteArray) -> Boolean): Int = 0

    val queuedVideoBytes: Long
    val queuedVideoFrames: Int

    /** Video drain rate, bytes/s (0 = not measured yet). */
    val drainBytesPerSec: Double

    /** How many ms the current write has been hanging (the worst writer); 0 - nobody is writing. Stage 4, ADR 0089. */
    val writeStallMs: Long get() = 0

    /** The longest write since the last call, ms; the window is reset. */
    fun takeMaxWriteMs(): Long = 0
}
