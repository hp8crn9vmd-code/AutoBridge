package com.autobridge.app.launcher

/** The pure part of voice input (ADR 0096): what to insert and when to try regular recognition after the on-device one. */
object VoiceTypeLogic {
    /** SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE / ERROR_SERVER_DISCONNECTED. */
    private val RETRY_ON_NETWORK = setOf(11, 12, 13)

    /** The on-device recognizer could not handle the language - try the regular one (Google app). */
    fun retryWithNetwork(onDevice: Boolean, error: Int): Boolean = onDevice && error in RETRY_ON_NETWORK

    /** The best result trimmed of edge spaces; empty - null (nothing to insert). */
    fun pick(results: List<String>?): String? = results?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
}
