package com.autobridge.app

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Logging to three places: logcat (tag AutoBridge), the file headswap-<timestamp>.log in getExternalFilesDir(null)
 * and a ring of recent lines for the screen. Details (hexdump) go only to logcat and the file.
 */
object AppLog {
    const val TAG = "AutoBridge"
    private const val RING = 200

    private val ring = ArrayDeque<String>()
    private val tsFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var out: FileOutputStream? = null
    var file: File? = null
        private set

    @Synchronized
    fun init(ctx: Context) {
        if (out != null) return
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val f = File(dir, "headswap-$stamp.log")
        try {
            out = FileOutputStream(f, true)
            file = f
        } catch (e: Exception) {
            Log.e(TAG, "не открыть файл лога $f", e)
        }
        i("лог: ${f.absolutePath}")
        CrashLog.install(ctx)
        com.autobridge.app.report.ReportUpload.init(ctx)
    }

    /** A line for all sinks (the screen too, if ui=true). */
    @Synchronized
    fun i(raw: String, ui: Boolean = true) {
        val line = LogDigits.ascii(raw)
        Log.i(TAG, line)
        write(line)
        if (ui) {
            ring.addLast(tsFmt.format(Date()) + " " + line)
            while (ring.size > RING) ring.removeFirst()
        }
    }

    /** Details: logcat and the file only. */
    @Synchronized
    fun detail(raw: String) {
        val text = LogDigits.ascii(raw)
        for (l in text.split('\n')) Log.d(TAG, l)
        write(text)
    }

    @Synchronized
    fun e(raw: String, t: Throwable? = null) {
        val line = LogDigits.ascii(raw)
        Log.e(TAG, line, t)
        val full = LogDigits.ascii(if (t != null) "$line: ${t.javaClass.simpleName}: ${t.message}" else line)
        write("ERROR $full")
        ring.addLast(tsFmt.format(Date()) + " ERROR " + full)
        while (ring.size > RING) ring.removeFirst()
    }

    @Synchronized
    fun lastLines(): List<String> = ring.toList()

    /** Clear the on-screen lines (the log file is left alone). */
    @Synchronized
    fun clearRing() = ring.clear()

    private fun write(text: String) {
        val o = out ?: return
        try {
            o.write((tsFmt.format(Date()) + " " + text + "\n").toByteArray(Charsets.UTF_8))
            o.flush()
        } catch (_: Exception) {
        }
    }

    /** Logging one message: the header + a hexdump of the first 256 inner bytes and the decoded protobuf. */
    fun msg(dir: String, chan: Int, outerLen: Int, type: Int, len: Int, decoded: String?, inner: ByteArray, ui: Boolean = true, note: String = "") {
        // BT OOB messages carry passKey/hash/randomizer, and the log goes to the user in a zip
        if (type == Msg.HU_BT_OOB_INFO || type == Msg.MD_BT_OOB_INFO) {
            i("$dir ${Ch.name(chan)} ${Msg.hex(type)} ${Msg.name(type)} len=$len <скрыто>", ui)
            return
        }
        val head = "$dir ${Ch.name(chan)} ${Msg.hex(type)} ${Msg.name(type)} len=$len" +
            (if (decoded != null) " $decoded" else "") + note
        i(head, ui)
        detail("    outer: chan=$chan len=$outerLen\n" + Hex.dump(inner, 256).prependIndent("    "))
    }
}
