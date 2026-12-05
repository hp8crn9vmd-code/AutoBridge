package com.autobridge.emulator.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HuSessionTest {
    private var now = 1_000_000L
    private val sent = ArrayList<Message>()
    private val states = ArrayList<HuSession.State>()
    private val failures = ArrayList<String>()
    private val audio = ArrayList<Pair<Int, Float>>()
    private var micOn: Boolean? = null
    private var playing: Pair<String?, String?>? = null
    private var size: Pair<Int, Int>? = null
    private var frames = 0
    private val logs = ArrayList<String>()

    private val events = object : HuSession.Events {
        override fun state(s: HuSession.State, note: String) { states += s }
        override fun failed(reason: String) { failures += reason }
        override fun audio(chan: Int, pcm: ByteArray, gain: Float) { audio += chan to gain }
        override fun mic(on: Boolean) { micOn = on }
        override fun nowPlaying(title: String?, artist: String?) { playing = title to artist }
        override fun videoSize(w: Int, h: Int) { size = w to h }
        override fun video(frame: ByteArray, idr: Boolean) { frames++ }
        override fun log(line: String) { logs += line }
    }

    private lateinit var s: HuSession

    private fun session(p: HuProfile = HuProfile.VEZEL) =
        HuSession(p, { c, i -> sent += Frames.parseInner(c, i)!! }, events, { now }, { "2.0;2026-10-14-12-01-33" })

    @Before fun setUp() { s = session() }

    private fun cmd(type: Int, body: ByteArray = ByteArray(0)) = s.onInner(Ch.CMD, Frames.cmdInner(type, body))
    private fun types() = sent.map { it.type }

    private fun mdInfo() = cmd(Msg.MD_INFO, Pb.join(Pb.str(4, "HUAWEI"), Pb.str(14, "ADY-LX9"), Pb.str(20, "31")))
    private fun authOk() = cmd(Msg.MD_AUTHEN_RESPONSE, Pb.str(1, Auth.expected("HUAWEI", "ADY-LX9", "31", "2026-10-14-12-01-33")))
    private fun initDone(w: Int = 1280, h: Int = 720) = cmd(Msg.VIDEO_ENCODER_INIT_DONE, Pb.join(Pb.int(1, w), Pb.int(2, h), Pb.int(3, 30)))
    private fun idr() = Frames.dataInner(Msg.VIDEO_DATA, byteArrayOf(0, 0, 0, 1, 0x67, 0, 0, 0, 1, 0x65, 1))

    private fun streaming() {
        s.start(); mdInfo(); authOk(); initDone()
    }

    @Test fun handshakeLikeTheCar() {
        s.start()
        assertEquals(listOf(Msg.HU_PROTOCOL_VERSION), types())
        mdInfo()
        assertEquals(listOf(Msg.HU_PROTOCOL_VERSION, Msg.STATISTIC_INFO, Msg.HU_INFO, Msg.HU_AUTHEN_REQUEST, Msg.HU_1804C,
            Msg.VIDEO_ENCODER_INIT, Msg.HU_FEATURE_CONFIG_RESPONSE, Msg.VIDEO_ENCODER_START), types())
        val stat = Pb.parse(sent[1].body)!!
        assertEquals("20832125", stat.str(4))
        val info = Pb.parse(sent[2].body)!!
        assertEquals("Honda", info.str(13))
        assertEquals("Vezel", info.str(14))
        val init = Pb.parse(sent[5].body)!!
        assertEquals(1280, init.int(1)); assertEquals(720, init.int(2))
        assertEquals(HuSession.State.AUTHENTICATING, s.state)
        mdInfo()   // repeated MD_INFO: no second burst
        assertEquals(8, sent.size)
        authOk()
        assertEquals(1, Pb.parse(sent.last { it.type == Msg.HU_AUTHEN_RESULT }.body)!!.int(1))
        assertEquals(HuSession.State.NEGOTIATING, s.state)
        initDone()
        assertEquals(HuSession.State.STREAMING, s.state)
        assertEquals(1280 to 720, size)
        assertEquals(1, types().count { it == Msg.VIDEO_ENCODER_START })
    }

    @Test fun startAfterAuthWhenNotInBurst() {
        s = session(HuProfile.VEZEL.copy(startInBurst = false))
        s.start(); mdInfo()
        assertFalse(types().contains(Msg.VIDEO_ENCODER_START))
        authOk()
        assertFalse(types().contains(Msg.VIDEO_ENCODER_START))
        initDone()
        assertEquals(Msg.VIDEO_ENCODER_START, sent.last().type)
    }

    @Test fun mobisBoard() {
        s = session(HuProfile.MOBIS_CCNC)
        s.start(); mdInfo()
        val info = Pb.parse(sent[2].body)!!
        assertEquals("CCNC", info.str(2))
        assertEquals("20022188", Pb.parse(sent[1].body)!!.str(4))
    }

    @Test fun authFailEnds() {
        s.start(); mdInfo()
        cmd(Msg.MD_AUTHEN_RESPONSE, Pb.str(1, "00"))
        assertEquals(0, Pb.parse(sent.last().body)!!.int(1))
        assertEquals(HuSession.State.ENDED, s.state)
        assertEquals(1, failures.size)
    }

    @Test fun lenientAuthAcceptsAnEchoLikeFt() {
        s = HuSession(HuProfile.VEZEL, { c, i -> sent += Frames.parseInner(c, i)!! }, events, { now }, { "2.0;2026-10-14-12-01-33" },
            strictAuth = false)
        s.start(); mdInfo()
        cmd(Msg.MD_AUTHEN_RESPONSE, Pb.str(1, "2.0;2026-10-14-12-01-33"))
        assertEquals(1, Pb.parse(sent.last { it.type == Msg.HU_AUTHEN_RESULT }.body)!!.int(1))
        assertEquals(false, s.authOk)
        assertTrue(failures.isEmpty())
        initDone()
        assertEquals(HuSession.State.STREAMING, s.state)
    }

    @Test fun featureConfigOnRequestAndNoEncryption() {
        s.start(); mdInfo()
        val before = sent.count { it.type == Msg.HU_FEATURE_CONFIG_RESPONSE }
        cmd(Msg.MD_FEATURE_CONFIG_REQUEST)
        assertEquals(before + 1, sent.count { it.type == Msg.HU_FEATURE_CONFIG_RESPONSE })
        val n = sent.size
        cmd(Msg.MD_RSA_PUBLIC_KEY_REQUEST)
        assertEquals(n, sent.size)
        assertEquals(HuSession.State.AUTHENTICATING, s.state)
    }

    @Test fun badInitDoneEnds() {
        s.start(); mdInfo(); authOk()
        initDone(5000, 720)
        assertEquals(HuSession.State.ENDED, s.state)
    }

    @Test fun noHeartbeatBeforeThePhoneSpeaks() {
        s.start()
        sent.clear()
        repeat(50) { now += 100; s.tick() }
        assertEquals(0, sent.count { it.type == Msg.VIDEO_HEARTBEAT })
    }

    @Test fun heartbeatEverySecond() {
        s.start(); mdInfo()
        sent.clear()
        repeat(25) { now += 100; s.tick() }
        assertEquals(2, sent.count { it.type == Msg.VIDEO_HEARTBEAT && it.chan == Ch.VIDEO })
    }

    @Test fun videoStats() {
        streaming()
        now += 120
        s.onInner(Ch.VIDEO, idr())
        now += 400
        s.onInner(Ch.VIDEO, Frames.dataInner(Msg.VIDEO_DATA, byteArrayOf(0, 0, 1, 0x41, 1)))
        assertEquals(2, frames)
        assertEquals(2L, s.stats.frames)
        assertEquals(1L, s.stats.idrFrames)
        assertEquals(400L, s.stats.maxGapMs)
        assertNotNull(s.stats.firstFrameMs)
    }

    @Test fun pauseResume() {
        streaming()
        s.pause()
        assertEquals(HuSession.State.PAUSED, s.state)
        assertEquals(Msg.VIDEO_ENCODER_PAUSE, sent.last().type)
        s.onInner(Ch.VIDEO, idr())
        assertEquals(1L, s.stats.framesWhilePaused)
        s.resume()
        assertEquals(HuSession.State.STREAMING, s.state)
        assertEquals(Msg.VIDEO_ENCODER_START, sent.last().type)
    }

    @Test fun cns3DropsWithoutHeartbeatWhilePaused() {
        s = session(HuProfile.VW_CNS3)
        streaming(); s.pause()
        repeat(50) { now += 100; s.tick() }
        assertEquals(HuSession.State.PAUSED, s.state)
        // the phone keeps the link alive with VIDEO_HEARTBEAT
        s.onInner(Ch.VIDEO, Frames.dataInner(Msg.VIDEO_HEARTBEAT))
        repeat(50) { now += 100; s.tick() }
        assertEquals(HuSession.State.PAUSED, s.state)
        repeat(10) { now += 100; s.tick() }
        assertEquals(HuSession.State.ENDED, s.state)
        assertEquals(1, failures.size)
    }

    @Test fun vezelStaysPaused() {
        streaming(); s.pause()
        repeat(200) { now += 100; s.tick() }
        assertEquals(HuSession.State.PAUSED, s.state)
    }

    @Test fun keysTouchAndVoice() {
        streaming()
        sent.clear()
        s.touch(0, 5000, -3)
        val t = Pb.parse(sent.last().body)!!
        assertEquals(Ch.TOUCH, sent.last().chan)
        assertEquals(1279, t.int(2)); assertEquals(0, t.int(3))
        s.hardKey(HardKey.HOME)
        assertEquals(Msg.TOUCH_CAR_HARD_KEY_CODE, sent.last().type)
        s.voiceKey()
        val v = Pb.parse(sent.last().body)!!
        assertEquals(Msg.MODULE_CONTROL, sent.last().type)
        assertEquals(4, v.int(1)); assertEquals(1, v.int(2))
    }

    @Test fun keysIgnoredBeforeMdInfo() {
        s.start()
        sent.clear()
        s.hardKey(HardKey.HOME)
        assertTrue(sent.isEmpty())
    }

    @Test fun micOnlyWhilePhoneAsks() {
        streaming()
        assertFalse(s.micData(ByteArray(640)))
        cmd(Msg.MIC_RECORD_RECOG_START)
        assertEquals(true, micOn)
        assertTrue(s.micData(ByteArray(640)))
        val m = sent.last()
        assertEquals(Ch.VR, m.chan); assertEquals(Msg.VR_MIC_DATA, m.type); assertEquals(640, m.body.size)
        cmd(Msg.MIC_RECORD_END)
        assertEquals(false, micOn)
        assertFalse(s.micData(ByteArray(640)))
        assertEquals(640L, s.stats.micBytes)
    }

    @Test fun duckingUnderSpeech() {
        streaming()
        s.onInner(Ch.MEDIA, Frames.dataInner(Msg.MEDIA_DATA, ByteArray(4)))
        s.onInner(Ch.TTS, Frames.dataInner(Msg.TTS_DATA, ByteArray(4)))
        s.onInner(Ch.MEDIA, Frames.dataInner(Msg.MEDIA_DATA, ByteArray(4)))
        s.onInner(Ch.VR, Frames.dataInner(Msg.VR_DATA, ByteArray(4)))
        s.onInner(Ch.MEDIA, Frames.dataInner(Msg.MEDIA_DATA, ByteArray(4)))
        s.onInner(Ch.VR, Frames.dataInner(Msg.VR_STOP))
        s.onInner(Ch.TTS, Frames.dataInner(Msg.TTS_STOP))
        now += 1000
        s.onInner(Ch.MEDIA, Frames.dataInner(Msg.MEDIA_DATA, ByteArray(4)))
        val media = audio.filter { it.first == Ch.MEDIA }.map { it.second }
        assertEquals(listOf(1f, HuSession.DUCK_GAIN, 0f, 1f), media)
    }

    @Test fun mediaInfoAndExit() {
        streaming()
        cmd(Msg.MEDIA_INFO, Pb.join(Pb.str(2, "Song"), Pb.str(3, "Artist")))
        assertEquals("Song" to "Artist", playing)
        cmd(Msg.MD_EXIT)
        assertEquals(HuSession.State.ENDED, s.state)
        assertTrue(failures.isEmpty())
    }

    @Test fun statsWindow() {
        val st = Stats()
        st.startSent(0)
        for (i in 0..90) st.video(1000, i % 30 == 0, 1000L + i * 33)
        val t = 1000L + 90 * 33
        assertEquals(30.0, st.fps(t), 1.5)
        assertTrue(st.kbps(t) in 200..300)
        assertEquals(1000L, st.firstFrameMs)
        assertEquals(0.0, st.fps(t + 10_000), 0.0)
    }

    @Test fun subscribesAfterAuthLikeTheCar() {
        s = session(HuProfile.MAZDA_CX5)
        s.start(); mdInfo(); authOk()
        val sub = sent.last { it.type == Msg.CARLIFE_DATA_SUBSCRIBE }
        assertEquals(listOf(0, 2), Pb.parse(sub.body)!!.all(2).map { Pb.parse(it as ByteArray)!!.int(1) })
        // the phone supports navigation and music: START for both
        cmd(Msg.CARLIFE_DATA_SUBSCRIBE_DONE, Pb.join(Pb.int(1, 2), Pb.bytes(2, Pb.join(Pb.int(1, 0), Pb.int(2, 1))),
            Pb.bytes(2, Pb.join(Pb.int(1, 2), Pb.int(2, 1)))))
        assertEquals(listOf(0, 2), s.subscribed)
        assertEquals(Msg.CARLIFE_DATA_SUBSCRIBE_START, sent.last().type)
    }

    @Test fun vezelSubscribesToNavigationOnly() {
        s.start(); mdInfo(); authOk()
        val sub = sent.last { it.type == Msg.CARLIFE_DATA_SUBSCRIBE }
        assertEquals(listOf(0), Pb.parse(sub.body)!!.all(2).map { Pb.parse(it as ByteArray)!!.int(1) })
        cmd(Msg.CARLIFE_DATA_SUBSCRIBE_DONE, Pb.join(Pb.int(1, 1), Pb.bytes(2, Pb.join(Pb.int(1, 0), Pb.int(2, 0)))))
        assertTrue(s.subscribed.isEmpty())
        assertFalse(types().contains(Msg.CARLIFE_DATA_SUBSCRIBE_START))
    }

    @Test fun moduleStatusTracked() {
        streaming()
        val list = Pb.join(Pb.int(1, 2), Pb.bytes(2, Pb.join(Pb.int(1, 2), Pb.int(2, 0))), Pb.bytes(2, Pb.join(Pb.int(1, 4), Pb.int(2, 0))))
        cmd(Msg.MODULE_STATUS, list)
        cmd(Msg.MODULE_STATUS, Pb.join(Pb.int(1, 1), Pb.bytes(2, Pb.join(Pb.int(1, 4), Pb.int(2, 1)))))
        assertEquals(mapOf(2 to 0, 4 to 1), s.modules.toMap())
        assertTrue(Pb.render(list).contains("f2={f1=2 f2=0}"))
    }

    @Test fun resumeDoesNotOverwriteFirstFrame() {
        streaming()
        now += 170
        s.onInner(Ch.VIDEO, idr())
        val first = s.stats.firstFrameMs
        s.pause()
        now += 2000
        s.resume()
        now += 80
        s.onInner(Ch.VIDEO, idr())
        assertEquals(first, s.stats.firstFrameMs)
        assertEquals(80L, s.stats.resumeMs)
    }

    @Test fun aSilentPhoneIsLoggedOnceAndTheSessionWaits() {
        streaming()
        now += HuSession.PHONE_SILENCE_LOG_MS
        s.tick(); s.tick()
        assertEquals(1, logs.count { "no data from the phone" in it })
        assertEquals(HuSession.State.STREAMING, s.state)
        assertTrue(failures.isEmpty())
        s.onInner(Ch.VIDEO, idr())
        assertTrue(logs.any { "phone talks again" in it })
    }
}
