package com.autobridge.emulator.adb

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/** The phone's ADB interface on USB (class ff/42/01, as `adb` on a computer finds it). */
object AdbUsb {
    fun adbInterface(d: UsbDevice): UsbInterface? = (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull {
        it.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC && it.interfaceSubclass == 0x42 && it.interfaceProtocol == 1
    }

    fun open(usb: UsbManager, d: UsbDevice): AdbIo {
        val iface = adbInterface(d) ?: throw IOException("تصحيح USB غير مفعّل على الهاتف (خيارات المطوّر)")
        val conn = usb.openDevice(d) ?: throw IOException("تعذر فتح الهاتف")
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
            if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep else outEp = ep
        }
        if (inEp == null || outEp == null || !conn.claimInterface(iface, true)) {
            conn.close()
            throw IOException("واجهة ADB على الهاتف مشغولة")
        }
        return UsbAdbIo(conn, iface, inEp, outEp)
    }

    /** One key per tablet, kept in the app's files: the phone remembers it after «Always allow». */
    fun key(ctx: Context): AdbKey {
        val priv = File(ctx.filesDir, "adbkey")
        val pub = File(ctx.filesDir, "adbkey.pub.x509")
        if (priv.isFile && pub.isFile) runCatching {
            val kf = KeyFactory.getInstance("RSA")
            return AdbKey(KeyPair(kf.generatePublic(X509EncodedKeySpec(pub.readBytes())), kf.generatePrivate(PKCS8EncodedKeySpec(priv.readBytes()))))
        }
        val k = AdbKey.generate()
        priv.writeBytes(k.pair.private.encoded)
        pub.writeBytes(k.pair.public.encoded)
        return k
    }
}

private class UsbAdbIo(
    private val conn: UsbDeviceConnection,
    private val iface: UsbInterface,
    private val inEp: UsbEndpoint,
    private val outEp: UsbEndpoint,
) : AdbIo {
    override fun read(buf: ByteArray, timeoutMs: Int): Int {
        val n = conn.bulkTransfer(inEp, buf, buf.size, timeoutMs)
        // bulkTransfer gives -1 for a timeout as well as for a gone device; the session's deadline tells them apart
        return if (n < 0) 0 else n
    }

    override fun write(b: ByteArray) {
        var o = 0
        while (o < b.size) {
            val n = conn.bulkTransfer(outEp, b, o, minOf(b.size - o, 16 * 1024), 3000)
            if (n <= 0) throw IOException("فشلت الكتابة إلى ADB على الهاتف")
            o += n
        }
    }

    override fun close() {
        runCatching { conn.releaseInterface(iface) }
        conn.close()
    }
}
