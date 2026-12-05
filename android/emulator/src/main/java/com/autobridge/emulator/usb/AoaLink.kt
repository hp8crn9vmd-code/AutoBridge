package com.autobridge.emulator.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.autobridge.emulator.proto.LinkIo
import java.io.EOFException
import java.io.IOException

/**
 * The car's side of Android Open Accessory, as CarLife head units do it: ask the phone for AOA (control 51), send the
 * Baidu identity (52), start accessory mode (53); the phone re-enumerates as 18d1:2d00/2d01 and the bulk pair carries
 * the outer-framed CarLife stream.
 */
object Aoa {
    const val GOOGLE = 0x18d1
    val IDENTITY = arrayOf("Baidu", "CarLife", "CarLife HU emulator", "2.0", "", "AutoBridgeEmu01")

    fun isAccessory(d: UsbDevice) = d.vendorId == GOOGLE && (d.productId == 0x2d00 || d.productId == 0x2d01)

    /** Likely a phone: not a hub, keyboard, storage stick... (class 0 or vendor-specific / MTP / PTP). */
    fun looksLikePhone(d: UsbDevice): Boolean {
        if (isAccessory(d)) return true
        if (d.deviceClass == UsbConstants.USB_CLASS_HUB) return false
        for (i in 0 until d.interfaceCount) {
            val c = d.getInterface(i).interfaceClass
            if (c == UsbConstants.USB_CLASS_VENDOR_SPEC || c == UsbConstants.USB_CLASS_STILL_IMAGE) return true
        }
        return d.deviceClass == 0
    }

    /** Switch a phone to accessory mode; returns the AOA protocol version. */
    fun switchToAccessory(conn: UsbDeviceConnection): Int {
        val ver = ByteArray(2)
        if (conn.controlTransfer(0xC0, 51, 0, 0, ver, 2, 2000) != 2) throw IOException("الهاتف لا يدعم AOA")
        val v = (ver[0].toInt() and 0xFF) or ((ver[1].toInt() and 0xFF) shl 8)
        if (v == 0) throw IOException("الهاتف لا يدعم AOA (الإصدار 0)")
        IDENTITY.forEachIndexed { i, s ->
            val b = (s + "\u0000").toByteArray(Charsets.UTF_8)
            if (conn.controlTransfer(0x40, 52, 0, i, b, b.size, 2000) != b.size) throw IOException("فشل إرسال هوية AOA")
        }
        if (conn.controlTransfer(0x40, 53, 0, 0, null, 0, 2000) < 0) throw IOException("فشل بدء وضع الملحق")
        return v
    }

    fun open(usb: UsbManager, d: UsbDevice): AoaLink {
        val conn = usb.openDevice(d) ?: throw IOException("تعذر فتح جهاز USB")
        val iface = d.getInterface(0)
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
            if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep else outEp = ep
        }
        if (inEp == null || outEp == null || !conn.claimInterface(iface, true)) {
            conn.close()
            throw IOException("واجهة الملحق غير متاحة")
        }
        return AoaLink(conn, iface, inEp, outEp)
    }
}

/** Bulk endpoints as a [LinkIo]. Zero-length packets are not a disconnect (they end a transfer of n*512 bytes). */
class AoaLink(
    private val conn: UsbDeviceConnection,
    private val iface: UsbInterface,
    private val inEp: UsbEndpoint,
    private val outEp: UsbEndpoint,
) : LinkIo {
    @Volatile private var closed = false
    /** The phone has sent at least one byte: its app has the accessory open and reads. */
    @Volatile private var heard = false
    private val openedAt = android.os.SystemClock.elapsedRealtime()
    private val writeLock = Any()

    override fun read(buf: ByteArray): Int {
        var empty = 0
        while (!closed) {
            val n = conn.bulkTransfer(inEp, buf, minOf(buf.size, CHUNK), 0)
            if (n < 0) {
                if (closed) return -1
                throw EOFException("انقطع اتصال USB بالهاتف")
            }
            if (n > 0) { heard = true; return n }
            if (++empty > 10_000) throw EOFException("الهاتف لا يرسل بيانات عبر USB")
        }
        return -1
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        synchronized(writeLock) {
            var o = off
            var left = len
            while (left > 0) {
                if (closed) throw IOException("closed")
                val n = conn.bulkTransfer(outEp, b, o, minOf(CHUNK, left), WRITE_TIMEOUT_MS)
                if (n <= 0) {
                    // cold cable: the phone is an accessory before its app opens it (start + permission take seconds).
                    // A real head unit waits; failing at 3 s made five reconnects before the session (audit P2).
                    if (WritePatience.retry(heard, android.os.SystemClock.elapsedRealtime() - openedAt)) {
                        Thread.sleep(WritePatience.PAUSE_MS)
                        continue
                    }
                    throw IOException(if (heard) "فشلت الكتابة إلى USB (الهاتف لا يقرأ)"
                        else "لم يفتح تطبيق الهاتف اتصال CarLife خلال ${WritePatience.FIRST_OPEN_MS / 1000} ث: افتح AutoBridge على الهاتف وتأكد أنه مُفعّل")
                }
                o += n
                left -= n
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            conn.releaseInterface(iface)
        } catch (_: Exception) {
        }
        conn.close()
    }

    companion object {
        const val CHUNK = 16384
        const val WRITE_TIMEOUT_MS = 3000
    }
}

/** When a timed-out write is retried instead of dropping the link (ADR 0120). */
object WritePatience {
    /** How long a phone that has not answered yet may take to open the accessory. */
    const val FIRST_OPEN_MS = 30_000L
    const val PAUSE_MS = 250L

    /** Retry only before the phone's first byte and within [FIRST_OPEN_MS]; afterwards a timeout is a real stall. */
    fun retry(heard: Boolean, sinceOpenMs: Long): Boolean = !heard && sinceOpenMs < FIRST_OPEN_MS
}
