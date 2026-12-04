package com.autobridge.app.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/**
 * Чистая часть Gemini Live API (ADR 0100): сообщения сессии, разбор ответов сервера, инструменты управления
 * AutoBridge и выбор модели. Без Android, кроме org.json.
 */
object LiveProtocol {
    const val HOST = "generativelanguage.googleapis.com"
    const val WS_URL = "wss://$HOST/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val MODELS_URL = "https://$HOST/v1beta/models?pageSize=1000"
    const val IN_RATE = 16_000
    const val OUT_RATE = 24_000

    val SYSTEM_PROMPT = """
        You are the voice assistant of AutoBridge on a car screen. The driver talks to you while driving.
        Answer very briefly, in the driver's language (usually Arabic). Use the tools to control the car screen:
        open, switch and close apps, go home or back, control music. Call list_apps when you are not sure of an app name.
        After a tool call, confirm in a few words. Never read long texts aloud.
    """.trimIndent()

    /** Инструменты: имя -> (описание, параметры: имя -> описание; все строковые, обязательные). */
    val TOOLS: List<Triple<String, String, Map<String, String>>> = listOf(
        Triple("open_app", "Open or switch to an app on the car screen.", mapOf("name" to "App name as the driver said it")),
        Triple("close_app", "Close the app that is open on the car screen and go to the home screen.", emptyMap()),
        Triple("go_home", "Show the home screen of the car.", emptyMap()),
        Triple("go_back", "Press Back inside the open app.", emptyMap()),
        Triple("list_apps", "List the apps that can be opened.", emptyMap()),
        Triple("media", "Control music playback.", mapOf("action" to "One of: play, pause, next, previous")),
    )

    fun setup(model: String, prompt: String = SYSTEM_PROMPT): String {
        val decls = JSONArray()
        for ((name, desc, params) in TOOLS) {
            val d = JSONObject().put("name", name).put("description", desc)
            if (params.isNotEmpty()) {
                val props = JSONObject()
                for ((p, pd) in params) props.put(p, JSONObject().put("type", "STRING").put("description", pd))
                d.put("parameters", JSONObject().put("type", "OBJECT").put("properties", props).put("required", JSONArray(params.keys.toList())))
            }
            decls.put(d)
        }
        val setup = JSONObject()
            .put("model", if (model.startsWith("models/")) model else "models/$model")
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
        return JSONObject().put("setup", setup).toString()
    }

    fun audio(base64Pcm: String): String = JSONObject().put("realtimeInput", JSONObject()
        .put("audio", JSONObject().put("data", base64Pcm).put("mimeType", "audio/pcm;rate=$IN_RATE"))).toString()

    fun toolResponse(id: String, name: String, result: Map<String, Any>): String {
        val resp = JSONObject()
        for ((k, v) in result) resp.put(k, if (v is List<*>) JSONArray(v) else v)
        return JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray()
            .put(JSONObject().put("id", id).put("name", name).put("response", resp)))).toString()
    }

    sealed class Event {
        object SetupComplete : Event()
        class Audio(val base64: String) : Event()
        class UserText(val text: String) : Event()
        class ModelText(val text: String) : Event()
        object TurnComplete : Event()
        object Interrupted : Event()
        class ToolCall(val id: String, val name: String, val args: Map<String, String>) : Event()
        class GoAway(val timeLeft: String) : Event()
        class Error(val message: String) : Event()
    }

    /** Один ответ сервера -> события по порядку. */
    fun parse(json: String): List<Event> {
        val o = runCatching { JSONObject(json) }.getOrElse { return listOf(Event.Error("bad json")) }
        val out = mutableListOf<Event>()
        if (o.has("setupComplete")) out += Event.SetupComplete
        o.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted")) out += Event.Interrupted
            sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { out += Event.UserText(it) }
            sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { out += Event.ModelText(it) }
            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                p.optJSONObject("inlineData")?.let { d ->
                    if (d.optString("mimeType").startsWith("audio/")) out += Event.Audio(d.optString("data"))
                }
            }
            if (sc.optBoolean("turnComplete")) out += Event.TurnComplete
        }
        o.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            for (i in 0 until calls.length()) {
                val c = calls.optJSONObject(i) ?: continue
                val args = mutableMapOf<String, String>()
                c.optJSONObject("args")?.let { a -> for (k in a.keys()) args[k] = a.opt(k)?.toString().orEmpty() }
                out += Event.ToolCall(c.optString("id"), c.optString("name"), args)
            }
        }
        o.optJSONObject("goAway")?.let { out += Event.GoAway(it.optString("timeLeft")) }
        o.optJSONObject("error")?.let { out += Event.Error(it.optString("message", it.toString())) }
        return out
    }

    /** Модель для Live из списка /v1beta/models: умеет bidiGenerateContent; лучше родной голос, потом live, потом flash. */
    fun pickModel(modelsJson: String): String? {
        val arr = runCatching { JSONObject(modelsJson).optJSONArray("models") }.getOrNull() ?: return null
        val live = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { m ->
            val methods = m.optJSONArray("supportedGenerationMethods") ?: return@filter false
            (0 until methods.length()).any { methods.optString(it) == "bidiGenerateContent" }
        }.map { it.optString("name") }
        fun score(n: String) = (if ("native-audio" in n) 100 else 0) + (if ("live" in n) 50 else 0) + (if ("flash" in n) 20 else 0) -
            (if ("preview" in n) 5 else 0) - (if ("exp" in n) 10 else 0) - (if ("thinking" in n) 3 else 0)
        return live.maxByOrNull(::score)
    }

    /** Нормализация названия: регистр, диакритика, арабские огласовки и варианты букв, пробелы. */
    fun norm(s: String): String {
        val d = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return d.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
            .replace(Regex("[^\\p{L}\\p{N}]+"), "")
    }

    /** Лучшее приложение по названию: точное, начало, вхождение в обе стороны; [apps] - подпись to ключ. */
    fun matchApp(query: String, apps: List<Pair<String, String>>): String? {
        val q = norm(query).removePrefix("تطبيق")
        if (q.isEmpty()) return null
        val n = apps.map { norm(it.first) to it.second }.filter { it.first.isNotEmpty() }
        return n.firstOrNull { it.first == q }?.second
            ?: n.firstOrNull { it.first.startsWith(q) || q.startsWith(it.first) }?.second
            ?: n.filter { q in it.first || it.first in q }.minByOrNull { it.first.length }?.second
    }
}
