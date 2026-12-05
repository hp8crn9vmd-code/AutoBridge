package com.autobridge.app.aa

import com.autobridge.app.AnnexB

/** A producer may render directly into this surface; its lifetime belongs to the encoder. */
interface SurfaceVideoInput {
    val surface: android.view.Surface
    val width: Int get() = DesktopVideoGeometry.WIDTH
    val height: Int get() = DesktopVideoGeometry.HEIGHT
    val density: Int get() = DesktopVideoGeometry.density
}

/** All callbacks run in order on a worker, never under the bridge monitor. */
interface DesktopSurfaceListener {
    fun onSurfaceAvailable(generation: Long, input: SurfaceVideoInput)

    /** Release the matching virtual display before returning, before its consumer is destroyed. */
    fun onSurfaceClosing(generation: Long)
    fun onFirstFrame(generation: Long) {}
}

/** Where the transcoder delivers its result (implemented by the bridge core). Calls come from MediaCodec threads. */
interface TranscodeOutput {
    /** Encoder SPS+PPS (Annex-B, 4-byte start codes). */
    fun onEncoderConfig(csd: ByteArray)

    /** Encoder frame (Annex-B). */
    fun onEncoderFrame(data: ByteArray, key: Boolean)

    /** Encoder frame with the source PTS; by default PTS is not needed. */
    fun onEncoderFrame(data: ByteArray, key: Boolean, ptsUs: Long) = onEncoderFrame(data, key)

    fun onTranscodeError(msg: String)

    /** The decoder needs a new IDR from AA (frame lost). */
    fun onNeedAaKeyFrame()
}

/**
 * AA H.264 -> decoder (Surface) -> encoder input Surface -> H.264 for CarLife. Implemented on MediaCodec
 * (AaTranscoder); the bridge core works with the interface so the logic can be checked on the JVM.
 */
interface VideoTranscoder {
    /** Non-null only for an encoder accepting raw surface frames instead of compressed AA video. */
    val surfaceInput: SurfaceVideoInput? get() = null

    /**
     * AA CODEC_CONFIG (SPS+PPS). A new SPS -> the decoder is recreated on the next IDR.
     * Does not block, processed on the transcoder thread; "nofeedthread" in tuning - the old synchronous path.
     */
    fun feedConfig(annexB: ByteArray)

    /**
     * An AA frame (access unit). The first frame for the decoder must be an IDR.
     * Does not block, processed on the transcoder thread (queue full -> the frame is lost until an IDR, onNeedAaKeyFrame);
     * "nofeedthread" in tuning - the old synchronous path.
     */
    fun feedFrame(annexB: ByteArray, ptsUs: Long)

    /**
     * Reset the decoder (new AA session): the encoder stays alive. Does not block, runs on the transcoder thread
     * after already accepted frames; "nofeedthread" in tuning - the old synchronous path.
     */
    fun resetDecoder()

    fun requestSyncFrame()

    /** Start the transition from the placeholder frame to the AA picture (zoom dissolve) from the next frame. Without GL - nothing. */
    fun startIntro(banner: android.graphics.Bitmap) {}

    /** Target output rate (0 = unlimited). */
    val targetFps: Int get() = 0

    /** Change the target rate on the fly, without recreating the codec. */
    fun setTargetFps(fps: Int) {}

    /** Current encoder bitrate, bit/s (0 = unknown). */
    val currentBitrate: Int get() = 0

    /** Change the encoder bitrate on the fly (adapting to the HU drain rate), without recreating the codec. Does not throw. */
    fun setBitrate(bps: Int) {}

    /** Statistics line for the window since the previous call (decoder->encoder latency, fps, repeats). */
    fun statsLine(): String

    fun stop()
}

/** Parsing of an Annex-B H.264 stream (pure JVM logic): NALs and access units. */
object H264Stream {
    class AccessUnit(val data: ByteArray, val idr: Boolean)

    /** All NALs of the stream, each with a 4-byte start code. */
    fun nalUnits(stream: ByteArray): List<ByteArray> {
        val d = AnnexB.normalize(stream)
        val starts = ArrayList<Int>()
        var i = 0
        while (i + 3 < d.size) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 0 && d[i + 3].toInt() == 1) {
                starts.add(i)
                i += 4
            } else {
                i++
            }
        }
        val res = ArrayList<ByteArray>()
        for ((k, s) in starts.withIndex()) {
            val e = if (k + 1 < starts.size) starts[k + 1] else d.size
            res.add(d.copyOfRange(s, e))
        }
        return res
    }

    fun nalType(nal: ByteArray): Int = if (nal.size > 4) nal[4].toInt() and 0x1F else -1

    /** SPS and PPS (the first ones) from the config/stream. */
    fun spsPps(stream: ByteArray): Pair<ByteArray?, ByteArray?> {
        val nals = nalUnits(stream)
        return Pair(nals.firstOrNull { nalType(it) == 7 }, nals.firstOrNull { nalType(it) == 8 })
    }

    /**
     * Splits the stream into access units: a new picture starts at a slice with first_mb_in_slice == 0
     * (the top bit of the first byte after the NAL header = 1) or at SPS/PPS/SEI/AUD after slices.
     * Returns (SPS+PPS of the first frame, list of AUs).
     */
    fun split(stream: ByteArray): Pair<ByteArray?, List<AccessUnit>> {
        val nals = nalUnits(stream)
        val aus = ArrayList<AccessUnit>()
        var cur = ArrayList<ByteArray>()
        var curVcl = false
        var curIdr = false
        fun flush() {
            if (cur.isNotEmpty() && curVcl) {
                val size = cur.sumOf { it.size }
                val out = ByteArray(size)
                var p = 0
                for (n in cur) {
                    System.arraycopy(n, 0, out, p, n.size)
                    p += n.size
                }
                aus.add(AccessUnit(out, curIdr))
            }
            cur = ArrayList()
            curVcl = false
            curIdr = false
        }
        for (n in nals) {
            val t = nalType(n)
            when (t) {
                1, 5 -> {
                    val firstSlice = n.size > 5 && (n[5].toInt() and 0x80) != 0
                    if (curVcl && firstSlice) flush()
                    cur.add(n)
                    curVcl = true
                    if (t == 5) curIdr = true
                }
                6, 7, 8, 9 -> {
                    if (curVcl) flush()
                    cur.add(n)
                }
                else -> cur.add(n)
            }
        }
        flush()
        val cfgNals = nals.filter { nalType(it) == 7 || nalType(it) == 8 }
        val sps = cfgNals.firstOrNull { nalType(it) == 7 }
        val pps = cfgNals.firstOrNull { nalType(it) == 8 }
        val cfg = if (sps != null && pps != null) sps + pps else null
        return Pair(cfg, aus)
    }
}
