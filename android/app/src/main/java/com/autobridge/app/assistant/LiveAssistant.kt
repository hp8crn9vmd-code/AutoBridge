package com.autobridge.app.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autobridge.app.AppLog
import com.autobridge.app.launcher.AppRef
import com.autobridge.app.launcher.Area
import com.autobridge.app.launcher.LauncherActions
import com.autobridge.app.launcher.LauncherModel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Голосовой помощник на Gemini Live API (ADR 0100): AutoBridge сам держит сессию с Google, без приложения Gemini.
 * Микрофон телефона -> Live API, голос ответа -> динамики машины (USAGE_ASSISTANT попадает в звук рабочего стола),
 * вызовы инструментов -> [LauncherActions]. Полудуплекс: пока помощник говорит, микрофон не отправляется (иначе
 * он слышит себя из динамиков машины). Ключ API хранится только на телефоне ([LiveKey]) и не пишется в лог.
 */
object LiveAssistant {
    enum class Phase { IDLE, CONNECTING, LISTENING, SPEAKING, ERROR }

    var phase by mutableStateOf(Phase.IDLE)
        private set
    /** Что услышано от водителя и что ответил помощник (последние фразы). */
    var heard by mutableStateOf("")
        private set
    var said by mutableStateOf("")
        private set

    private val main = Handler(Looper.getMainLooper())
    private val http by lazy { OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build() }
    private val audioOut = Executors.newSingleThreadExecutor { Thread(it, "live-out") }

    @Volatile private var ws: WebSocket? = null
    @Volatile private var session = 0
    @Volatile private var micOn = false
    @Volatile private var playEndAt = 0L
    @Volatile private var lastActivity = 0L
    private var track: AudioTrack? = null

    fun available(ctx: Context): Boolean = LiveKey.get(ctx) != null

    /** Кнопка помощника / кнопка голоса на руле: старт или стоп. Главный поток. */
    fun toggle() {
        if (phase == Phase.IDLE || phase == Phase.ERROR) start() else stop("повторное нажатие")
    }

    private fun start() {
        val ctx = LauncherModel.context.applicationContext
        val key = LiveKey.get(ctx) ?: run { fail("لا يوجد مفتاح Gemini API", "нет ключа"); return }
        val id = ++session
        phase = Phase.CONNECTING
        heard = ""; said = ""
        Thread({
            val model = LiveKey.model(ctx) ?: resolveModel(key)?.also { LiveKey.setModel(ctx, it) }
            if (id != session) return@Thread
            if (model == null) { main.post { fail("تعذّر العثور على نموذج Live لهذا المفتاح", "модели Live нет") }; return@Thread }
            AppLog.i("LIVE подключаюсь, модель $model", false)
            val req = Request.Builder().url(LiveProtocol.WS_URL).header("x-goog-api-key", key).build()
            ws = http.newWebSocket(req, Listener(id, model))
        }, "live-start").start()
    }

    fun stop(why: String) {
        session++
        AppLog.i("LIVE остановлен: $why", false)
        micOn = false
        ws?.close(1000, null); ws = null
        audioOut.execute { track?.runCatching { pause(); flush(); release() }; track = null }
        playEndAt = 0
        if (phase != Phase.ERROR) phase = Phase.IDLE
    }

    private fun fail(ui: String, log: String) {
        AppLog.i("LIVE ошибка: $log", false)
        session++
        micOn = false
        ws?.cancel(); ws = null
        said = ui
        phase = Phase.ERROR
        main.postDelayed({ if (phase == Phase.ERROR) { phase = Phase.IDLE; said = "" } }, 5_000)
    }

    /** Модель из списка моделей ключа: первая Live-модель по [LiveProtocol.pickModel]. */
    private fun resolveModel(key: String): String? = runCatching {
        http.newCall(Request.Builder().url(LiveProtocol.MODELS_URL).header("x-goog-api-key", key).build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) { AppLog.i("LIVE список моделей: HTTP ${r.code}", false); null }
            else LiveProtocol.pickModel(body).also { AppLog.i("LIVE модель выбрана: $it", false) }
        }
    }.getOrElse { AppLog.i("LIVE список моделей: ${it.javaClass.simpleName}: ${it.message}", false); null }

    private class Listener(private val id: Int, private val model: String) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (id != session) { webSocket.close(1000, null); return }
            webSocket.send(LiveProtocol.setup(model))
        }
        override fun onMessage(webSocket: WebSocket, text: String) = handle(text)
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            if (id == session) main.post {
                if (code == 1000 || code == 1001) stop("сервер закрыл: $code") else {
                    // устаревшая модель в кэше: в следующий раз выбрать заново
                    LiveKey.setModel(LauncherModel.context, null)
                    fail("انقطع Gemini: $reason".take(120), "закрыто $code $reason")
                }
            }
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (id != session) return
            val code = response?.code
            main.post {
                if (code == 400 || code == 404) LiveKey.setModel(LauncherModel.context, null)
                fail(when (code) { 401, 403 -> "المفتاح مرفوض"; null -> "لا يوجد اتصال بالإنترنت"; else -> "خطأ $code" },
                    "${t.javaClass.simpleName}: ${t.message} http=$code")
            }
        }

        private fun handle(json: String) {
            if (id != session) return
            for (e in LiveProtocol.parse(json)) when (e) {
                LiveProtocol.Event.SetupComplete -> main.post { if (id == session) { phase = Phase.LISTENING; startMic(id) } }
                is LiveProtocol.Event.Audio -> play(e.base64)
                is LiveProtocol.Event.UserText -> main.post { heard = (heard + e.text).takeLast(160); touch() }
                is LiveProtocol.Event.ModelText -> main.post { said = (said + e.text).takeLast(160); touch() }
                LiveProtocol.Event.Interrupted -> audioOut.execute { track?.runCatching { pause(); flush(); play() }; playEndAt = 0 }
                LiveProtocol.Event.TurnComplete -> main.post { heard = ""; touch() }
                is LiveProtocol.Event.ToolCall -> main.post {
                    if (id != session) return@post
                    touch()
                    val result = runTool(e.name, e.args)
                    AppLog.i("LIVE инструмент ${e.name}${e.args} -> ${result["result"]}", false)
                    ws?.send(LiveProtocol.toolResponse(e.id, e.name, result))
                }
                is LiveProtocol.Event.GoAway -> main.post { stop("goAway ${e.timeLeft}") }
                is LiveProtocol.Event.Error -> main.post { fail("خطأ من Gemini", e.message) }
            }
        }
    }

    private fun touch() { lastActivity = SystemClock.uptimeMillis() }

    /** Голос ответа: PCM 24 кГц моно, в очередь своего потока; [playEndAt] - когда он доиграет. */
    private fun play(base64: String) {
        val pcm = Base64.decode(base64, Base64.DEFAULT)
        val ms = pcm.size * 1000L / (LiveProtocol.OUT_RATE * 2)
        val now = SystemClock.uptimeMillis()
        playEndAt = maxOf(playEndAt, now) + ms
        touch()
        main.post { if (phase == Phase.LISTENING) phase = Phase.SPEAKING }
        audioOut.execute {
            val t = track ?: AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(LiveProtocol.OUT_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(LiveProtocol.OUT_RATE, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT), LiveProtocol.OUT_RATE))
                .setTransferMode(AudioTrack.MODE_STREAM).build().also { it.play(); track = it }
            t.write(pcm, 0, pcm.size)
        }
    }

    /** Микрофон телефона 16 кГц, кусками по 100 мс; пока помощник говорит (и 400 мс после) - не отправляем. */
    @SuppressLint("MissingPermission")
    private fun startMic(id: Int) {
        micOn = true
        touch()
        Thread({
            val rate = LiveProtocol.IN_RATE
            val chunk = rate / 10 * 2
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), chunk * 4))
            }.getOrNull()
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                rec?.release()
                main.post { fail("لا يوجد إذن الميكروفون", "AudioRecord не создан") }
                return@Thread
            }
            AppLog.i("LIVE слушаю", false)
            rec.startRecording()
            val buf = ByteArray(chunk)
            try {
                while (micOn && id == session) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    val now = SystemClock.uptimeMillis()
                    val speaking = now < playEndAt + ECHO_TAIL_MS
                    if (!speaking) {
                        ws?.send(LiveProtocol.audio(Base64.encodeToString(buf, 0, n, Base64.NO_WRAP)))
                        if (phase == Phase.SPEAKING) main.post { if (phase == Phase.SPEAKING) phase = Phase.LISTENING }
                    }
                    if (!speaking && now - lastActivity > IDLE_MS) { main.post { if (id == session) stop("тишина") }; break }
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }, "live-mic").start()
    }

    /** Инструменты из [LiveProtocol.TOOLS]: главный поток. */
    private fun runTool(name: String, args: Map<String, String>): Map<String, Any> {
        val model = LauncherModel
        fun apps() = model.catalog.map { it.label to "${it.packageName}/${it.className}" }
        return when (name) {
            "open_app" -> {
                val key = LiveProtocol.matchApp(args["name"].orEmpty(), apps())
                val ref = key?.let { AppRef.parse(it) }
                if (ref == null) mapOf("result" to "not found", "apps" to model.visibleApps.mapNotNull { model.label(it) })
                else { LauncherActions.openApp(ref); mapOf("result" to "opened", "app" to (model.label(ref) ?: ref.pkg)) }
            }
            "close_app", "go_home" -> { LauncherActions.home(); mapOf("result" to "home") }
            "go_back" -> {
                if (model.area is Area.App || model.area == Area.Navigator) { LauncherActions.embeddedBack(); mapOf("result" to "back") }
                else mapOf("result" to "already home")
            }
            "list_apps" -> mapOf("result" to "ok", "favorites" to model.visibleApps.mapNotNull { model.label(it) },
                "installed" to model.catalog.map { it.label }.distinct().take(150))
            "media" -> {
                val code = when (args["action"]?.lowercase()) {
                    "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
                    "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                    "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                    "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    else -> null
                }
                if (code == null) mapOf("result" to "unknown action")
                else {
                    val am = model.context.getSystemService(AudioManager::class.java)
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                    mapOf("result" to "done")
                }
            }
            else -> mapOf("result" to "unknown tool")
        }
    }

    private const val ECHO_TAIL_MS = 400L
    /** Без речи столько - сессия закрывается (Live API тарифицируется за время). */
    private const val IDLE_MS = 20_000L
}

/** Ключ Gemini API и выбранная модель: только в prefs телефона, не в логе и не в репозитории. */
object LiveKey {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("live_assistant", Context.MODE_PRIVATE)
    fun get(ctx: Context): String? = prefs(ctx).getString("api_key", null)?.trim()?.takeIf { it.isNotEmpty() }
    fun set(ctx: Context, key: String?) {
        prefs(ctx).edit().putString("api_key", key?.trim()?.takeIf { it.isNotEmpty() }).remove("model").apply()
    }
    fun model(ctx: Context): String? = prefs(ctx).getString("model", null)
    fun setModel(ctx: Context, m: String?) { prefs(ctx).edit().putString("model", m).apply() }
}
