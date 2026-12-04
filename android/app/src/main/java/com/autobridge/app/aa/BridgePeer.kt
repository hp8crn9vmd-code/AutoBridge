package com.autobridge.app.aa

/*
 * Общие типы моста: куда идёт видео источника и что мост требует от источника (рабочий стол).
 * Раньше лежали в AapSession.kt (сессия Android Auto, удалена в AutoBridge).
 */

/** Куда падает видео от AA: чистый Annex-B без заголовков AAP. */
interface AaVideoSink {
    /** CODEC_CONFIG: SPS+PPS. */
    fun onCodecConfig(annexB: ByteArray)

    /** DATA: один кадр (8-байтный timestamp AAP снят), ptsUs из этого timestamp. */
    fun onFrame(annexB: ByteArray, ptsUs: Long)

    /** Телефон просит VIDEO_FOCUS NATIVE (плитка «Выйти» в AA). Ответ AA отправляет вызывающий позже (AaPeer.sendVideoFocusNative). */
    fun onAaNativeFocusRequest() {}
}

/** Палец AA-тача: pointer_id и координаты кадра AA. */
data class TouchPoint(val id: Int, val x: Int, val y: Int)

interface AaPeer {
    /** Тач со всеми активными пальцами; action_index - позиция в [points] пальца, вызвавшего POINTER_DOWN/UP. */
    fun sendTouch(action: Int, actionIndex: Int, points: List<TouchPoint>)

    /** Один палец с id 0. */
    fun sendTouch(action: Int, x: Int, y: Int) = sendTouch(action, 0, listOf(TouchPoint(0, x, y)))

    fun requestKeyFrame()

    /** Нажатие кнопки (Android KeyEvent keycode): down, затем up. По умолчанию игнорируется. */
    fun sendKey(keycode: Int) {}

    /** Поворот шайбы на delta щелчков (> 0 по часовой). По умолчанию игнорируется. */
    fun sendRotary(delta: Int) {}

    /** PCM16 mono 16 кГц микрофона -> телефону, пока открыта микрофонная сессия AA. По умолчанию игнорируется. */
    fun sendMicPcm(pcm: ByteArray, capturedAtUs: Long) {}

    /** VideoFocusNotification NATIVE (unsolicited = false): ГУ ушёл с проекции. По умолчанию игнорируется. */
    fun sendVideoFocusNative() {}

    /** Ночной режим AA (сенсор NIGHT): запоминается и уходит, как только телефон запустил сенсор. По умолчанию игнорируется. */
    fun sendNightMode(night: Boolean) {}
}
