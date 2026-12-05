package com.autobridge.app.launcher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autobridge.app.AppLog
import java.util.Locale

/**
 * Voice input instead of the keyboard in app windows (ADR 0096). The keyboard on child displays is off
 * (IME policy HIDE); the driver puts the cursor in a field on the car screen and presses the microphone on the panel: the phone recognizes speech,
 * the text goes to the clipboard and is pasted into the field with the PASTE key. Main thread.
 */
object VoiceType {
    enum class Phase { IDLE, LISTENING, DONE, ERROR }

    var phase by mutableStateOf(Phase.IDLE)
        private set
    /** What was heard (partially, while speaking) or the last insert. */
    var text by mutableStateOf("")
        private set

    private var recognizer: SpeechRecognizer? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val hide = Runnable { if (phase == Phase.DONE || phase == Phase.ERROR) { phase = Phase.IDLE; text = "" } }

    fun toggle() { if (phase == Phase.LISTENING) stop("повторное нажатие") else start(onDevice = true) }

    private fun start(onDevice: Boolean) {
        val ctx = LauncherModel.context
        release()
        main.removeCallbacks(hide)
        val local = onDevice && android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
        if (!local && !SpeechRecognizer.isRecognitionAvailable(ctx)) { fail("распознавание речи недоступно", -1); return }
        val r = runCatching {
            if (local && android.os.Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            else SpeechRecognizer.createSpeechRecognizer(ctx)
        }.getOrElse { fail("${it.javaClass.simpleName}: ${it.message}", -1); return }
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { AppLog.i("VOICE слушаю (${if (local) "на телефоне" else "Google"})", false) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partial: Bundle?) {
                VoiceTypeLogic.pick(partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION))?.let { text = it }
            }
            override fun onResults(results: Bundle?) {
                val said = VoiceTypeLogic.pick(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION))
                release()
                if (said == null) { fail("пусто", SpeechRecognizer.ERROR_NO_MATCH); return }
                insert(said)
            }
            override fun onError(error: Int) {
                release()
                if (VoiceTypeLogic.retryWithNetwork(local, error)) {
                    AppLog.i("VOICE локально не вышло (ошибка $error), пробую Google", false)
                    start(onDevice = false); return
                }
                fail("ошибка распознавания $error", error)
            }
        })
        val lang = Locale.getDefault().toLanguageTag()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        text = ""
        phase = Phase.LISTENING
        runCatching { r.startListening(intent) }.onFailure { release(); fail("${it.javaClass.simpleName}: ${it.message}", -1) }
    }

    fun stop(why: String) {
        AppLog.i("VOICE остановлено: $why", false)
        recognizer?.runCatching { stopListening() }
        if (phase == Phase.LISTENING && text.isEmpty()) { release(); phase = Phase.IDLE }
    }

    /** Text to the clipboard and PASTE into the window on screen (an app or the navigator). */
    private fun insert(said: String) {
        val ctx = LauncherModel.context
        val slot = if (LauncherModel.area == Area.Navigator) EmbedHost.nav else EmbedHost.app
        runCatching {
            ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("AutoBridge", said))
        }.onFailure { fail("буфер: ${it.message}", -1); return }
        // the clipboard is applied asynchronously: paste slightly later
        main.postDelayed({
            val sent = EmbedHost.key(slot, KeyEvent.KEYCODE_PASTE)
            AppLog.i("VOICE вставка ${said.length} симв. в окно ${slot.name}: ${if (sent) "отправлена" else "окна нет"}", false)
            text = said
            phase = if (sent) Phase.DONE else Phase.ERROR
            main.postDelayed(hide, SHOW_MS)
        }, 150L)
    }

    private fun fail(why: String, code: Int) {
        AppLog.i("VOICE не вышло: $why", false)
        phase = Phase.ERROR
        if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) text = ""
        main.postDelayed(hide, SHOW_MS)
    }

    private fun release() {
        recognizer?.runCatching { destroy() }
        recognizer = null
    }

    private const val SHOW_MS = 2500L
}
