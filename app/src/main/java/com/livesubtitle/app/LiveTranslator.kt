package com.livesubtitle.app

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Streams 16 kHz mono PCM to Gemini Live and reports transcripts. With a target language the
 * model translates as well; without one it only writes down what is said, which is much quicker.
 * Gemini closes sessions after a while, so this reconnects by itself and keeps
 * the sound from the gap. All state lives on one thread.
 */
class LiveTranslator(
    private val apiKey: String,
    private val source: String?,
    private val target: String?,
    private val listener: Listener,
    private val baseUrl: String = "https://generativelanguage.googleapis.com",
    private val firstRetryMs: Long = 150,
) {
    /** Called on the translator's own thread. */
    interface Listener {
        fun onReady()
        fun onOriginal(text: String)
        /** The latest guess for speech that is still going on; replaces the guess before. */
        fun onInterim(text: String) = Unit
        fun onTurnComplete() = Unit
        fun onTranslated(text: String)
        fun onReconnecting(reason: String, attempt: Int)
        /** [badKey]: no other mode would work with this key either. */
        fun onFatal(message: String, badKey: Boolean)
    }

    private class Variant(val model: String, val hint: Boolean)

    // Tried in order when Gemini rejects the setup itself (model retired, hint unsupported).
    private val variants = (if (target != null) TRANSLATE_MODELS else TRANSCRIBE_MODELS)
        .flatMap { m -> if (source != null) listOf(Variant(m, true), Variant(m, false)) else listOf(Variant(m, false)) }
    private var variant = 0

    private val executor = Executors.newSingleThreadScheduledExecutor()
    private val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
    private val pending = ArrayDeque<ByteArray>()
    private var socket: WebSocket? = null
    private var ready = false
    private var stopped = false
    private var failures = 0

    fun start() = post { connect() }

    fun send(pcm: ByteArray) = post {
        val s = socket
        if (ready && s != null && s.queueSize() < MAX_QUEUED_BYTES) {
            s.send(audioMessage(pcm))
        } else {
            pending.addLast(pcm)
            while (pending.size > MAX_PENDING) pending.removeFirst()
        }
    }

    fun stop() = post {
        stopped = true
        socket?.close(1000, null)
        socket = null
        executor.shutdownNow()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun post(block: () -> Unit) {
        try {
            executor.execute { if (!stopped) block() }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Already stopped.
        }
    }

    private fun connect() {
        ready = false
        val request = Request.Builder()
            .url("$baseUrl/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent")
            .header("x-goog-api-key", apiKey)
            .build()
        socket = http.newWebSocket(request, Events())
    }

    fun setupMessage(model: String, hint: Boolean): String {
        val input = JSONObject()
        if (hint && source != null) input.put("languageCodes", JSONArray().put(source))
        return JSONObject().put("setup", JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put(if (target != null) "AUDIO" else "TEXT"))
                .apply {
                    if (target != null) put("translationConfig", JSONObject()
                        .put("targetLanguageCode", target)
                        .put("echoTargetLanguage", true))
                })
            .put("inputAudioTranscription", input)
            .apply { if (target != null) put("outputAudioTranscription", JSONObject()) }).toString()
    }

    private fun audioMessage(pcm: ByteArray) = JSONObject().put("realtimeInput", JSONObject()
        .put("audio", JSONObject()
            .put("mimeType", "audio/pcm;rate=16000")
            .put("data", Base64.getEncoder().encodeToString(pcm)))).toString()

    private inner class Events : WebSocketListener() {
        // Events of a socket that was already replaced are ignored.
        private fun ifCurrent(ws: WebSocket, block: () -> Unit) = post { if (ws === socket) block() }

        override fun onOpen(webSocket: WebSocket, response: Response) = ifCurrent(webSocket) {
            webSocket.send(variants[variant].let { setupMessage(it.model, it.hint) })
        }

        override fun onMessage(webSocket: WebSocket, text: String) = ifCurrent(webSocket) { handle(webSocket, text) }

        // Gemini sends its JSON in binary frames.
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) =
            ifCurrent(webSocket) { handle(webSocket, bytes.utf8()) }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            ifCurrent(webSocket) { lost(code, reason) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code ?: 0
            val detail = response?.message?.ifEmpty { null } ?: t.message ?: t.javaClass.simpleName
            ifCurrent(webSocket) { lost(code, detail) }
        }
    }

    private fun handle(ws: WebSocket, text: String) {
        val msg = JSONObject(text)
        if (msg.has("setupComplete")) {
            ready = true
            while (pending.isNotEmpty()) ws.send(audioMessage(pending.removeFirst()))
            listener.onReady()
        }
        msg.optJSONObject("serverContent")?.let { content ->
            failures = 0
            content.optJSONObject("inputTranscription")?.optString("text")?.ifEmpty { null }?.let(listener::onOriginal)
            content.optJSONObject("interimInputTranscription")?.optString("text")?.ifEmpty { null }?.let(listener::onInterim)
            content.optJSONObject("outputTranscription")?.optString("text")?.ifEmpty { null }?.let(listener::onTranslated)
            if (content.optBoolean("turnComplete")) listener.onTurnComplete()
        }
        if (msg.has("goAway")) {
            // The server is about to hang up: move to a fresh session now.
            ws.close(1000, null)
            connect()
        }
    }

    private fun lost(code: Int, reason: String) {
        val duringSetup = !ready
        socket = null
        ready = false
        val lower = reason.lowercase()
        when {
            code == 401 || code == 403 || "api key" in lower || "api_key" in lower || "permission" in lower ->
                return fatal("API key কাজ করছে না। key ঠিক আছে কিনা দেখুন। ($code $reason)", badKey = true)
            code == 429 || "quota" in lower || "billing" in lower || "credits" in lower ->
                return fatal("Gemini লিমিট শেষ। পরে চেষ্টা করুন বা বিলিং চালু করুন। ($code $reason)")
            duringSetup && code in REJECTED -> {
                if (variant + 1 >= variants.size) return fatal("Gemini অনুরোধ নেয়নি। ($code $reason)")
                variant++
                connect()
                return
            }
        }
        failures++
        listener.onReconnecting(reason, failures)
        val delay = (firstRetryMs shl (failures - 1).coerceAtMost(4))
        executor.schedule({ if (!stopped && socket == null) connect() }, delay, TimeUnit.MILLISECONDS)
    }

    private fun fatal(message: String, badKey: Boolean = false) {
        listener.onFatal(message, badKey)
        stop()
    }

    private companion object {
        val TRANSLATE_MODELS = listOf("gemini-4-live-translate", "gemini-3.5-live-translate-preview")
        val TRANSCRIBE_MODELS = listOf("gemini-transcribe-live-1", "gemini-3.5-transcribe-live")
        const val MAX_PENDING = 80 // 8 seconds of 100 ms chunks
        const val MAX_QUEUED_BYTES = 400_000L
        val REJECTED = setOf(400, 404, 1003, 1007, 1008)
    }
}
