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
 * Voice input in app windows (ADR 0096). With "voice only" typing the keyboard on child displays is off (IME policy HIDE);
 * by default the phone's keyboard is there too (ADR 0128). The driver puts the cursor in a field on the car screen and presses the microphone on the panel: the phone recognizes speech,
 * the text goes to the clipboard and is pasted into the field with the PASTE key, then the previous clip is put back (ADR 0133). Main thread.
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

    fun toggle() {
        if (phase == Phase.LISTENING) stop("повторное нажатие")
        else { startedAt = android.os.SystemClock.elapsedRealtime(); start(onDevice = true) }
    }

    /** For the M voice line: when the microphone was pressed and which recognizer answered. */
    private var startedAt = 0L
    private var engine = "-"

    private fun measure(ok: Boolean, error: Int, chars: Int) {
        com.autobridge.app.metrics.Metrics.summary?.voice(ok, error)
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.VOICE, "result", "ok" to ok, "error" to error.takeIf { !ok }, "chars" to chars, "engine" to engine,
            "ms" to android.os.SystemClock.elapsedRealtime() - startedAt)
    }

    private fun start(onDevice: Boolean) {
        val ctx = LauncherModel.context
        release()
        main.removeCallbacks(hide)
        val local = onDevice && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
        if (!local && !SpeechRecognizer.isRecognitionAvailable(ctx)) { fail("распознавание речи недоступно", -1); return }
        val r = runCatching {
            if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            else SpeechRecognizer.createSpeechRecognizer(ctx)
        }.getOrElse { fail("${it.javaClass.simpleName}: ${it.message}", -1); return }
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { engine = if (local) "device" else "network"; AppLog.i("VOICE слушаю (${if (local) "на телефоне" else "Google"})", false) }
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
                measure(true, 0, said.length)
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

    /** Text to the clipboard and PASTE into the window on screen (an app or the navigator); then the previous clip is put back (ADR 0133). */
    private fun insert(said: String) {
        val ctx = LauncherModel.context
        val slot = if (LauncherModel.area == Area.Navigator) EmbedHost.nav else EmbedHost.app
        val cb = ctx.getSystemService(ClipboardManager::class.java)
        // reading may be refused (no input focus on the phone): then the previous clip is unknown and is not touched
        val previous = runCatching { cb?.primaryClip }.getOrNull()
        val before = when {
            previous != null && previous.itemCount > 0 -> VoiceTypeLogic.Before.CLIP
            runCatching { cb?.hasPrimaryClip() == false }.getOrDefault(false) -> VoiceTypeLogic.Before.EMPTY
            else -> VoiceTypeLogic.Before.UNKNOWN
        }
        val ours = ClipData.newPlainText(CLIP_LABEL, said)
        runCatching { cb?.setPrimaryClip(ours) }.onFailure { fail("буфер: ${it.message}", -1); return }
        // the clipboard is applied asynchronously: paste slightly later
        main.postDelayed({
            val sent = EmbedHost.key(slot, KeyEvent.KEYCODE_PASTE)
            AppLog.i("VOICE вставка ${said.length} симв. в окно ${slot.name}: ${if (sent) "отправлена" else "окна нет"}", false)
            text = said
            phase = if (sent) Phase.DONE else Phase.ERROR
            main.postDelayed(hide, SHOW_MS)
            main.postDelayed({ restore(cb, previous, before, said) }, if (sent) VoiceTypeLogic.RESTORE_MS else 0L)
        }, 150L)
    }

    private fun restore(cb: ClipboardManager?, previous: ClipData?, before: VoiceTypeLogic.Before, said: String) {
        cb ?: return
        val now = runCatching { cb.primaryClip }.getOrNull()
        // unreadable now: our own clip was readable a moment ago, so assume it is still there
        val stillOurs = now == null || (now.description?.label == CLIP_LABEL && now.getItemAt(0)?.text?.toString() == said)
        val action = VoiceTypeLogic.after(before, stillOurs)
        runCatching {
            when (action) {
                VoiceTypeLogic.After.RESTORE -> cb.setPrimaryClip(previous ?: return)
                VoiceTypeLogic.After.CLEAR -> cb.clearPrimaryClip()
                VoiceTypeLogic.After.KEEP -> Unit
            }
        }.onFailure { AppLog.i("VOICE буфер не восстановлен: ${it.javaClass.simpleName}", false); return }
        AppLog.i("VOICE буфер после вставки: $action (было $before)", false)
        com.autobridge.app.metrics.Metrics.ev(com.autobridge.app.metrics.Metrics.VOICE, "clipboard", "action" to action.name, "before" to before.name)
    }

    private fun fail(why: String, code: Int) {
        AppLog.i("VOICE не вышло: $why", false)
        measure(false, code, 0)
        phase = Phase.ERROR
        if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) text = ""
        main.postDelayed(hide, SHOW_MS)
    }

    private fun release() {
        recognizer?.runCatching { destroy() }
        recognizer = null
    }

    private const val SHOW_MS = 2500L
    private const val CLIP_LABEL = "AutoBridge"
}
