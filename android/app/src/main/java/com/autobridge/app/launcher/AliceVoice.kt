package com.autobridge.app.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autobridge.app.AppLog
import com.autobridge.app.dex.DesktopAudioState

/**
 * What the hidden Alice is doing - for the bottom-center pill ([AliceVoicePill]). The Yandex window lives on a hidden display, so
 * the state is taken from the audio side, without Yandex:
 * - "I'm listening" - a microphone is open (getActiveRecordingConfigurations: source MIC / VOICE_RECOGNITION; our desktop
 *   capture is REMOTE_SUBMIX/mix and does not count);
 * - "Speaking" - speech is playing (USAGE_MEDIA/ASSISTANT + CONTENT_TYPE_SPEECH, stand 07.11) and capture hears sound;
 * - "Thinking..." - the microphone closed, no speech yet;
 * - "Route in the navigator" - the route went to the tile, for a few seconds.
 * Main thread.
 */
object AliceVoice {
    enum class Phase { HIDDEN, LISTENING, THINKING, SPEAKING, ROUTE }

    var phase by mutableStateOf(Phase.HIDDEN)
        private set

    /** The navigator's left panel (route options, maneuver card), area px: the pill sits at the center of the map. */
    @Volatile var navLeftPx = 0

    private const val TICK_MS = 120L
    private const val NO_MIC_MS = 6_000L      // the microphone never opened - remove
    private const val THINK_MS = 12_000L      // no answer - remove
    private const val SPEECH_TAIL_MS = 1_500L // silence after speech - remove (a new question will open the microphone again)
    private const val LOUD_MS = 600L
    private const val LOUD = 0.02f
    private const val ROUTE_MS = 5_000L

    /**
     * A microphone open longer than this is not a question but Yandex background listening (after an answer with music it holds MIC
     * for minutes, stand 07.11: the pill hung on "I'm listening"). Such a session is no longer counted.
     */
    private const val LISTEN_MAX_MS = 10_000L

    private val h = Handler(Looper.getMainLooper())
    private var audio: AudioManager? = null
    private var running = false
    private var startedAt = 0L
    /** "Voice" pressed, the microphone is not open yet: the pill is not shown until the jingle (the owner 07.11). */
    private var pending = false
    private var micSeen = false
    private var thinkingSince = 0L
    private var lastSpeechAt = 0L
    private var lastLoudAt = 0L
    private var routeUntil = 0L
    /** Microphone sessions that are not a question: opened before the press or hanging longer than [LISTEN_MAX_MS]. */
    private val ignored = HashSet<Int>()
    private val firstSeen = HashMap<Int, Long>()

    private val SPEECH_USAGES = setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_ASSISTANT, AudioAttributes.USAGE_UNKNOWN)
    private val MIC_SOURCES = setOf(MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION,
        MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.DEFAULT)

    /** The pill's assistant is Gemini (Gemini icon and colors), otherwise Alice. */
    var gemini by mutableStateOf(false)
        private set

    /** Voice button: Alice or Gemini ([isGemini]) launched on the hidden display. */
    fun start(ctx: Context, isGemini: Boolean = false) {
        gemini = isGemini
        audio = ctx.applicationContext.getSystemService(AudioManager::class.java)
        startedAt = SystemClock.uptimeMillis()
        micSeen = false
        lastSpeechAt = 0L
        ignored.clear(); firstSeen.clear()
        ignored.addAll(micSessions())
        pending = true
        set(Phase.HIDDEN)
        sendActive(true)
        if (!running) { running = true; h.post(tick) }
    }

    /** The route from Alice went to the navigator. */
    fun route() {
        routeUntil = SystemClock.uptimeMillis() + ROUTE_MS
        set(Phase.ROUTE)
        if (!running) { running = true; h.post(tick) }
    }

    /** The Alice panel is closed (tap on the pill, "Back", timer). */
    fun stop() {
        pending = false
        if (phase != Phase.ROUTE) set(Phase.HIDDEN)
        sendActive(false)
    }

    /**
     * The assistant is busy ("Voice" pressed and waiting for the microphone, listening, thinking, speaking) - true / done: the bridge keeps music
     * paused with audio over BT (ADR 0077). From the press, not from LISTENING: the player loses focus ~50 ms after the microphone,
     * while LISTENING waits 400 ms for a steady microphone - by then the music is already "not playing".
     */
    @Volatile var onActive: ((Boolean) -> Unit)? = null
    private var activeSent = false
    private fun sendActive(on: Boolean) {
        if (on == activeSent) return
        activeSent = on
        onActive?.invoke(on)
    }
    private fun Phase.busy() = this == Phase.LISTENING || this == Phase.THINKING || this == Phase.SPEAKING

    private fun set(p: Phase) {
        if (phase == p) return
        AppLog.i("ASSIST плашка: $phase -> $p", false)
        phase = p
        sendActive(p.busy() || (p == Phase.HIDDEN && pending))
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            if (DesktopAudioState.level > LOUD) lastLoudAt = now
            val mic = micOpen(now)
            when (phase) {
                Phase.HIDDEN -> {
                    if (!pending && !LauncherModel.assistantOpen) { running = false; return }
                    // the microphone blinks for fractions of a second right after the press (stand 07.11): wait for it to hold
                    if (mic && now - micSince >= MIC_STEADY_MS) { pending = false; micSeen = true; set(Phase.LISTENING) }
                    else if (pending && now - startedAt > NO_MIC_MS) { pending = false; sendActive(false) }
                }
                Phase.ROUTE -> if (now > routeUntil) set(Phase.HIDDEN)
                else -> {
                    // speech without sound in the capture (audio not over USB) also counts as speech
                    val speech = speechPlaying() && (!DesktopAudioState.running || now - lastLoudAt < LOUD_MS)
                    when {
                        // Alice started music - the conversation is over, the background microphone is not a question
                        phase == Phase.LISTENING && lastSpeechAt > 0 && musicPlaying() -> {
                            ignored.addAll(micSessions()); set(Phase.HIDDEN)
                        }
                        mic -> { micSeen = true; set(Phase.LISTENING) }
                        speech -> { lastSpeechAt = now; set(Phase.SPEAKING) }
                        phase == Phase.LISTENING && micSeen && expired -> set(Phase.HIDDEN)
                        phase == Phase.LISTENING && micSeen -> { thinkingSince = now; set(Phase.THINKING) }
                        phase == Phase.THINKING && now - thinkingSince > THINK_MS -> set(Phase.HIDDEN)
                        phase == Phase.SPEAKING && now - lastSpeechAt > SPEECH_TAIL_MS -> set(Phase.HIDDEN)
                    }
                }
            }
            expired = false
            // in HIDDEN we keep ticking while the panel is open: Alice may reopen the microphone itself (a follow-up question)
            h.postDelayed(this, TICK_MS)
        }
    }

    /** A session was just dropped by [LISTEN_MAX_MS]: from "I'm listening" - hide, not "Thinking...". */
    private var expired = false
    /** Since when the oldest matching microphone has been open (for [MIC_STEADY_MS]). */
    private var micSince = 0L
    private const val MIC_STEADY_MS = 400L

    private fun micSessions(): Set<Int> = runCatching {
        audio?.activeRecordingConfigurations?.filter { c ->
            c.clientAudioSource in MIC_SOURCES && !(Build.VERSION.SDK_INT >= 29 && c.isClientSilenced)
        }?.map { it.clientAudioSessionId }?.toSet() ?: emptySet()
    }.getOrDefault(emptySet())

    /** A microphone is open for a question: not from [ignored] and not longer than [LISTEN_MAX_MS]. */
    private fun micOpen(now: Long): Boolean {
        val open = micSessions()
        firstSeen.keys.retainAll(open)
        ignored.retainAll(open)
        var any = false
        var oldest = now
        for (s in open) {
            if (s in ignored) continue
            val since = firstSeen.getOrPut(s) { now }
            if (now - since > LISTEN_MAX_MS) {
                AppLog.i("ASSIST плашка: микрофон $s открыт дольше ${LISTEN_MAX_MS / 1000} с - фоновый, не считаем", false)
                ignored.add(s); expired = true; continue
            }
            any = true
            if (since < oldest) oldest = since
        }
        micSince = oldest
        return any
    }

    /** Something other than speech is playing (music, video): USAGE_MEDIA without CONTENT_TYPE_SPEECH. */
    private fun musicPlaying(): Boolean = runCatching {
        audio?.activePlaybackConfigurations?.any { c ->
            val a = c.audioAttributes
            a.usage == AudioAttributes.USAGE_MEDIA && a.contentType != AudioAttributes.CONTENT_TYPE_SPEECH && started(c)
        } ?: false
    }.getOrDefault(false)

    private fun speechPlaying(): Boolean = runCatching {
        audio?.activePlaybackConfigurations?.any { c ->
            val a = c.audioAttributes
            a.contentType == AudioAttributes.CONTENT_TYPE_SPEECH && a.usage in SPEECH_USAGES && started(c)
        } ?: false
    }.getOrDefault(false)

    /** AudioPlaybackConfiguration.getPlayerState() is hidden; the main process has no hidden API checks. On failure - treat as playing. */
    private fun started(c: AudioPlaybackConfiguration): Boolean = runCatching {
        AudioPlaybackConfiguration::class.java.getMethod("getPlayerState").invoke(c) as Int == 2 // PLAYER_STATE_STARTED
    }.getOrDefault(true)
}
