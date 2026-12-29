package com.livesubtitle.app

import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Runs the real client against a local server that speaks Gemini's Live message format. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveTranslatorTest {
    private val server = MockWebServer()
    private val got = LinkedBlockingQueue<String>() // what the server received
    private val events = LinkedBlockingQueue<String>() // what the app was told
    private var client: LiveTranslator? = null

    @After fun tearDown() { client?.stop(); server.close() }

    private fun session(onText: (WebSocket, JSONObject) -> Unit) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = Unit
        override fun onMessage(webSocket: WebSocket, text: String) { got.add(text); onText(webSocket, JSONObject(text)) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    })

    private fun WebSocket.json(s: String) = send(s.encodeUtf8()) // binary frame, like Gemini

    private fun start(source: String? = "hi", target: String? = "bn") = LiveTranslator("KEY", source, target, object : LiveTranslator.Listener {
        override fun onReady() { events.add("ready") }
        override fun onOriginal(text: String) { events.add("o:$text") }
        override fun onInterim(text: String) { events.add("i:$text") }
        override fun onTurnComplete() { events.add("turn") }
        override fun onTranslated(text: String) { events.add("t:$text") }
        override fun onReconnecting(reason: String, attempt: Int) { events.add("reconnecting") }
        override fun onFatal(message: String, badKey: Boolean) { events.add("fatal:$message") }
    }, server.url("/").toString().trimEnd('/'), 20).also { client = it; it.start() }

    private fun next(q: LinkedBlockingQueue<String>) = q.poll(5, TimeUnit.SECONDS) ?: error("timed out")

    private val normal = session { ws, m ->
        if (m.has("setup")) ws.json("""{"setupComplete":{}}""")
        else ws.json("""{"serverContent":{"inputTranscription":{"text":"नमस्ते"},"outputTranscription":{"text":"হ্যালো"}}}""")
    }

    @Test fun translates() {
        server.enqueue(normal)
        val c = start()
        c.send(byteArrayOf(1, 2)) // before the session is ready: must be kept
        val setup = JSONObject(next(got)).getJSONObject("setup")
        assertEquals("models/gemini-4-live-translate", setup.getString("model"))
        assertEquals("bn", setup.getJSONObject("generationConfig").getJSONObject("translationConfig").getString("targetLanguageCode"))
        assertEquals("hi", setup.getJSONObject("inputAudioTranscription").getJSONArray("languageCodes").getString(0))
        assertEquals("AQI=", JSONObject(next(got)).getJSONObject("realtimeInput").getJSONObject("audio").getString("data"))
        assertEquals(listOf("ready", "o:नमस्ते", "t:হ্যালো"), List(3) { next(events) })
        val request = server.takeRequest()
        assertEquals("KEY", request.getHeader("x-goog-api-key"))
        assertFalse(request.path!!.contains("KEY"))
    }

    @Test fun goAwayMovesToNewSession() {
        server.enqueue(session { ws, _ -> ws.json("""{"setupComplete":{}}"""); ws.json("""{"goAway":{"timeLeft":"5s"}}""") })
        server.enqueue(normal)
        val c = start()
        assertEquals("ready", next(events))
        assertEquals("ready", next(events))
        c.send(byteArrayOf(1, 2))
        assertEquals("o:नमस्ते", next(events))
    }

    @Test fun droppedConnectionReconnects() {
        server.enqueue(session { ws, _ -> ws.json("""{"setupComplete":{}}"""); ws.close(1011, "internal error") })
        server.enqueue(normal)
        start()
        assertEquals(listOf("ready", "reconnecting", "ready"), List(3) { next(events) })
    }

    @Test fun rejectedSetupFallsBack() {
        repeat(2) { server.enqueue(session { ws, _ -> ws.close(1008, "model is not found") }) }
        server.enqueue(normal)
        start()
        assertEquals("ready", next(events))
        val models = List(3) { JSONObject(next(got)).getJSONObject("setup").getString("model") }
        assertEquals("models/gemini-3.5-live-translate-preview", models[2])
    }

    @Test fun transcribesWithGuesses() {
        server.enqueue(session { ws, m ->
            if (m.has("setup")) ws.json("""{"setupComplete":{}}""") else {
                ws.json("""{"serverContent":{"interimInputTranscription":{"text":"तुम कहाँ"}}}""")
                ws.json("""{"serverContent":{"inputTranscription":{"text":"तुम कहाँ हो?"},"turnComplete":true}}""")
            }
        })
        start("hi-IN", null).send(byteArrayOf(1, 2))
        val setup = JSONObject(next(got)).getJSONObject("setup")
        assertEquals("models/gemini-transcribe-live-1", setup.getString("model"))
        assertEquals("""["TEXT"]""", setup.getJSONObject("generationConfig").getJSONArray("responseModalities").toString())
        assertFalse(setup.has("outputAudioTranscription"))
        assertEquals(listOf("ready", "i:तुम कहाँ", "o:तुम कहाँ हो?", "turn"), List(4) { next(events) })
    }

    @Test fun badKeyStops() {
        server.enqueue(session { ws, _ -> ws.close(1007, "API key not valid. Please pass a valid API key.") })
        start()
        assertTrue(next(events).startsWith("fatal:API key"))
    }

    @Test fun quotaStops() {
        server.enqueue(session { ws, _ -> ws.close(1011, "You exceeded your current quota") })
        start()
        assertTrue(next(events).startsWith("fatal:Gemini লিমিট"))
    }
}
