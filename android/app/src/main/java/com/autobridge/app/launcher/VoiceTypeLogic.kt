package com.autobridge.app.launcher

/** The pure part of voice input (ADR 0096): what to insert and when to try regular recognition after the on-device one. */
object VoiceTypeLogic {
    /** SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE / ERROR_SERVER_DISCONNECTED. */
    private val RETRY_ON_NETWORK = setOf(11, 12, 13)

    /** The on-device recognizer could not handle the language - try the regular one (Google app). */
    fun retryWithNetwork(onDevice: Boolean, error: Int): Boolean = onDevice && error in RETRY_ON_NETWORK

    /** The best result trimmed of edge spaces; empty - null (nothing to insert). */
    fun pick(results: List<String>?): String? = results?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /** What the clipboard held before voice input: a clip, nothing, or unknown (Android did not let us read it). ADR 0133. */
    enum class Before { CLIP, EMPTY, UNKNOWN }
    enum class After { RESTORE, CLEAR, KEEP }

    /** Time for the app in the window to read the clipboard on PASTE before the previous clip comes back. */
    const val RESTORE_MS = 1500L

    /**
     * After the paste: put back what was there ([After.RESTORE]), empty it again ([After.CLEAR]) or leave it ([After.KEEP]).
     * [stillOurs] - the clipboard still holds the dictated text (false - the user copied something since: theirs wins).
     * An unknown previous clip is never cleared: clearing would lose the user's own text.
     */
    fun after(before: Before, stillOurs: Boolean): After = when {
        !stillOurs -> After.KEEP
        before == Before.CLIP -> After.RESTORE
        before == Before.EMPTY -> After.CLEAR
        else -> After.KEEP
    }
}
