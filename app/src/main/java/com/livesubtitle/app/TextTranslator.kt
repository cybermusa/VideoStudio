package com.livesubtitle.app

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class TextRequest(val line: String, val before: List<String>, val draft: String)

sealed interface TextResult {
    data class Ok(val text: String) : TextResult
    /** Too many requests for this key. */
    data object Limited : TextResult
    /** Worth trying again. */
    data object Failed : TextResult
    /** Gemini will not accept this at all. */
    data object Rejected : TextResult
}

/** Translates one short line with Gemini's quickest text model. */
class TextTranslator(
    private val apiKey: String,
    private val sourceName: String?,
    private val targetName: String,
    private val baseUrl: String = "https://generativelanguage.googleapis.com",
) {
    private val http = OkHttpClient.Builder().callTimeout(6, TimeUnit.SECONDS).build()
    @Volatile private var model = 0

    private val instruction = "You write live movie subtitles. Translate the value of \"line\" " +
        (if (sourceName != null) "from $sourceName " else "") + "into natural spoken $targetName. " +
        "The line is speech heard so far and may stop mid-sentence: translate only what is there and never finish or explain it. " +
        "\"before\" holds the previous subtitles, for context only. " +
        "\"draft\" is your translation of a shorter version of the same line: keep its wording where it is still right. " +
        "Reply with the $targetName translation only, on one line, without quotes."

    /** [done] is called once, on a network thread. */
    fun translate(request: TextRequest, done: (TextResult) -> Unit) {
        val used = model
        val call = Request.Builder()
            .url("$baseUrl/v1beta/models/${MODELS[used]}:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body(request).toRequestBody(JSON))
            .build()
        http.newCall(call).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = done(TextResult.Failed)

            override fun onResponse(call: Call, response: Response) {
                val text = try {
                    response.use { it.body!!.string() }
                } catch (_: IOException) {
                    return done(TextResult.Failed)
                }
                when {
                    response.isSuccessful -> done(parse(text))
                    response.code == 429 -> done(TextResult.Limited)
                    response.code >= 500 -> done(TextResult.Failed)
                    used + 1 < MODELS.size -> {
                        model = used + 1
                        translate(request, done)
                    }
                    else -> done(TextResult.Rejected)
                }
            }
        })
    }

    private fun body(r: TextRequest) = JSONObject()
        .put("systemInstruction", content(instruction))
        .put("contents", JSONArray().put(content(JSONObject()
            .put("before", JSONArray(r.before)).put("draft", r.draft).put("line", r.line).toString()).put("role", "user")))
        // Film dialogue is often rough; without this whole lines would go missing.
        .put("safetySettings", JSONArray(HARMS.map { JSONObject().put("category", it).put("threshold", "BLOCK_NONE") }))
        .toString()

    private fun content(text: String) = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun parse(json: String): TextResult {
        val parts = try {
            JSONObject(json).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        } catch (_: org.json.JSONException) {
            null
        } ?: return TextResult.Failed
        val text = (0 until parts.length()).mapNotNull { parts.optJSONObject(it) }
            .filterNot { it.optBoolean("thought") }.joinToString("") { it.optString("text") }
            .replace(Regex("\\s+"), " ").trim()
        return if (text.isEmpty()) TextResult.Failed else TextResult.Ok(text)
    }

    fun stop() {
        http.dispatcher.cancelAll()
        http.dispatcher.executorService.shutdown()
    }

    companion object {
        val MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
        private val JSON = "application/json".toMediaType()
        private val HARMS = listOf("HARASSMENT", "HATE_SPEECH", "SEXUALLY_EXPLICIT", "DANGEROUS_CONTENT").map { "HARM_CATEGORY_$it" }
    }
}
