package com.autobridge.app.aa

/**
 * Номера каналов и действий касания из протокола Android Auto. Стек AA удалён (`cf9000b`, ADR 0107/0108), но ядро
 * моста по-прежнему называет ими свои аудиоканалы и действия касания ГУ (совпадают с MotionEvent).
 */
object AapMessages {
    // --- каналы (headunit-revived Channel.kt) ---
    const val CH_CONTROL = 0
    const val CH_SENSOR = 1
    const val CH_VIDEO = 2
    const val CH_INPUT = 3
    const val CH_AUDIO_SPEECH = 4
    const val CH_AUDIO_SYSTEM = 5
    const val CH_AUDIO_MEDIA = 6
    const val CH_MIC = 7
    const val CH_BLUETOOTH = 8
    const val CH_MEDIA_PLAYBACK = 9
    const val CH_NAVIGATION = 10

    private val CHANNEL_NAMES = mapOf(
        0 to "CONTROL", 1 to "SENSOR", 2 to "VIDEO", 3 to "INPUT", 4 to "AUDIO_SPEECH", 5 to "AUDIO_SYSTEM",
        6 to "AUDIO_MEDIA", 7 to "MIC", 8 to "BLUETOOTH", 9 to "MEDIA_PLAYBACK", 10 to "NAVIGATION",
    )

    fun channelName(chan: Int) = CHANNEL_NAMES[chan] ?: "CH$chan"

    // --- касание: действия как у MotionEvent ---
    const val TOUCH_DOWN = 0
    const val TOUCH_UP = 1
    const val TOUCH_MOVE = 2
    const val TOUCH_POINTER_DOWN = 5
    const val TOUCH_POINTER_UP = 6
}
