package com.autobridge.app.aa

/**
 * Audio not through AutoBridge (Bluetooth): the HU does not see a voice channel and does not stop music (ADR 0077). The bridge pauses
 * the phone's player while the assistant speaks (AA: AA microphone, the reply is a MAY_DUCK prompt, the player came back
 * mid-reply; desktop: Alice/Gemini) and, in VR prompt mode, the navigator. Music is resumed when the speech
 * ends. No Android and no threads: time comes from outside, calls are under the core lock.
 */
class AssistantMusicHold(
    private val tailMs: Long = TAIL_MS,
    private val noSpeechMs: Long = NO_SPEECH_MS,
    private val maxMs: Long = MAX_MS,
) {
    /** We set the pause and music must be resumed. */
    var held = false
        private set
    private var micOpen = false
    private var speaking = false
    private var spoke = false          // speech already happened after the last microphone
    private var heldSince = 0L
    private var quietSince = 0L        // the microphone closed or the speech ended

    /** The assistant started listening (AA microphone, the desktop "Voice" button). true = pause the player. */
    fun micOpened(btAudio: Boolean, playing: Boolean, now: Long): Boolean {
        micOpen = true
        spoke = false                  // a new question: waiting for the answer to it
        if (held || !btAudio || !playing) return false
        held = true
        heldSince = now
        return true
    }

    /** A navigator prompt in VR mode (the HU stops music on it): true = pause until the end of the phrase. */
    fun navStarted(btAudio: Boolean, playing: Boolean, now: Long): Boolean {
        if (held || !btAudio || !playing) return false
        held = true
        heldSince = now
        micOpen = false
        speaking = true
        spoke = true
        return true
    }

    fun micClosed(now: Long) {
        if (!micOpen) return
        micOpen = false
        quietSince = now
    }

    /** Whether speech is playing on the phone (prompt / assistant, CONTENT_TYPE_SPEECH). */
    fun speech(active: Boolean, now: Long) {
        if (active) {
            speaking = true
            spoke = true
        } else if (speaking) {
            speaking = false
            quietSince = now
        }
    }

    /**
     * The player started playing while we hold the pause: "play music" to the assistant or a user play. Release without touching the player.
     * true = we were holding (for the log). Focus returning past our pause cannot be told apart here - if it happens, it shows in the log.
     */
    fun playerStarted(): Boolean {
        if (!held) return false
        held = false
        return true
    }

    /** null - not holding; 0 - time to resume music (hold released); otherwise in how many ms to ask again. */
    fun resumeInMs(now: Long): Long? {
        if (!held) return null
        val deadline = heldSince + maxMs
        val at = if (micOpen || speaking) deadline
            else minOf(quietSince + if (spoke) tailMs else noSpeechMs, deadline)
        if (at > now) return at - now
        held = false
        return 0
    }

    companion object {
        /** Silence after speech: AA splits a phrase into pieces, the next question opens the microphone within ~0.5 s. */
        const val TAIL_MS = 1_500L
        /** The microphone closed and there is no speech (the assistant silently opened an app): resume. */
        const val NO_SPEECH_MS = 8_000L
        /** Hold ceiling: the microphone hung or the speech does not end. */
        const val MAX_MS = 60_000L
    }
}
