package com.autobridge.app.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveProtocolTest {
    @Test fun setupHasModelAudioAndTools() {
        val o = JSONObject(LiveProtocol.setup("gemini-live-x")).getJSONObject("setup")
        assertEquals("models/gemini-live-x", o.getString("model"))
        assertEquals("AUDIO", o.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        val decls = o.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(LiveProtocol.TOOLS.size, decls.length())
        val open = decls.getJSONObject(0)
        assertEquals("open_app", open.getString("name"))
        assertEquals("name", open.getJSONObject("parameters").getJSONArray("required").getString(0))
    }

    @Test fun parsesServerMessages() {
        val e = LiveProtocol.parse("""{"serverContent":{"inputTranscription":{"text":"افتح يوتيوب"},
            "modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AAA="}}]},"turnComplete":true}}""")
        assertTrue(e[0] is LiveProtocol.Event.UserText)
        assertTrue(e[1] is LiveProtocol.Event.Audio)
        assertTrue(e[2] === LiveProtocol.Event.TurnComplete)
        val t = LiveProtocol.parse("""{"toolCall":{"functionCalls":[{"id":"1","name":"open_app","args":{"name":"YouTube"}}]}}""")
        val call = t.single() as LiveProtocol.Event.ToolCall
        assertEquals("open_app", call.name)
        assertEquals("YouTube", call.args["name"])
        assertTrue(LiveProtocol.parse("""{"setupComplete":{}}""").single() === LiveProtocol.Event.SetupComplete)
    }

    @Test fun toolResponseCarriesId() {
        val o = JSONObject(LiveProtocol.toolResponse("7", "open_app", mapOf("result" to "opened", "apps" to listOf("a"))))
        val r = o.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("7", r.getString("id"))
        assertEquals("opened", r.getJSONObject("response").getString("result"))
    }

    @Test fun picksALiveModel() {
        val json = """{"models":[
            {"name":"models/gemini-flash-latest","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-live-2.5-flash","supportedGenerationMethods":["bidiGenerateContent"]},
            {"name":"models/gemini-2.5-flash-native-audio-preview","supportedGenerationMethods":["bidiGenerateContent"]}]}"""
        assertEquals("models/gemini-2.5-flash-native-audio-preview", LiveProtocol.pickModel(json))
        assertNull(LiveProtocol.pickModel("""{"models":[{"name":"x","supportedGenerationMethods":["generateContent"]}]}"""))
    }

    @Test fun matchesAppsByName() {
        val apps = listOf("YouTube" to "yt", "YouTube Music" to "ytm", "واتساب" to "wa", "خرائط Google" to "maps")
        assertEquals("yt", LiveProtocol.matchApp("youtube", apps))
        assertEquals("ytm", LiveProtocol.matchApp("YouTube music", apps))
        assertEquals("wa", LiveProtocol.matchApp("الواتساب", apps) ?: LiveProtocol.matchApp("واتساب", apps))
        assertEquals("maps", LiveProtocol.matchApp("خرائط", apps))
        assertNull(LiveProtocol.matchApp("", apps))
    }
}
