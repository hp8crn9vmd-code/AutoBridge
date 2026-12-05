package com.autobridge.app.aa

import com.autobridge.app.AnnexB
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Encoder IDR requests on CarLife queue refusal: no more than once every 1.5 s, the stream resumes with an IDR. */
class OverflowIdrTest {
    private val aaCfg = Golden.hex("00000001 67 42c01f da0140") + Golden.hex("00000001 68 ce3c80")
    private val aaIdr = Golden.hex("00000001 65") + ByteArray(100) { (it + 1).toByte() }
    private val encCfg = Golden.hex("00000001 67 42001f ab 00000001 68 ce06e2")
    private val encIdr = Golden.hex("00000001 65") + ByteArray(200) { (it * 3).toByte() }
    private val encP = Golden.hex("00000001 41") + ByteArray(40) { 0x33 }
    private var now = 0L
    private val link = TranscodeLink()
    private val core = AaBridgeCore({ _, _ -> }, { now }).also {
        it.transcodeEnabled = true
        it.attach(link)
    }
    private val tr get() = link.transcoder!!

    private fun startStream() {
        core.onCodecConfig(aaCfg)
        core.onCarlifeStart()
        core.onEncoderConfig(encCfg)
        core.onFrame(aaIdr, 1)
        core.onEncoderFrame(encIdr, true)
    }

    @Test
    fun overflowRequestsIdrNoMoreThanOncePerInterval() {
        startStream()
        val base = tr.syncs.get()
        link.accept = false
        core.onEncoderFrame(encP, false)                       // refusal on a P: IDR request
        assertEquals(base + 1, tr.syncs.get())
        link.accept = true
        core.onEncoderFrame(encP, false)                       // P before the IDR are dropped without requests
        link.accept = false
        now += 1000
        core.onEncoderFrame(encIdr, true)                      // the IDR was refused too, but the request is not repeated before 1.5 s
        assertEquals(base + 1, tr.syncs.get())
        now += 600
        core.onEncoderFrame(encIdr, true)
        assertEquals(base + 2, tr.syncs.get())
        link.accept = true
        val sent = link.sent.size
        core.onEncoderFrame(encP, false)                       // the stream resumes only with an IDR
        assertEquals(sent, link.sent.size)
        core.onEncoderFrame(encIdr, true)
        assertEquals(sent + 1, link.sent.size)
        assertTrue(AnnexB.nalTypes(link.sent.last()).contains(5))
        core.onEncoderFrame(encP, false)
        assertEquals(sent + 2, link.sent.size)
    }
}
