package com.autobridge.app.launcher

/** Чистая часть голосового ввода (ADR 0096): что вставлять и когда пробовать обычное распознавание после локального. */
object VoiceTypeLogic {
    /** SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE / ERROR_SERVER_DISCONNECTED. */
    private val RETRY_ON_NETWORK = setOf(11, 12, 13)

    /** Локальный распознаватель не справился с языком - пробуем обычный (Google app). */
    fun retryWithNetwork(onDevice: Boolean, error: Int): Boolean = onDevice && error in RETRY_ON_NETWORK

    /** Лучший вариант без пробелов по краям; пустой - null (вставлять нечего). */
    fun pick(results: List<String>?): String? = results?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
}
