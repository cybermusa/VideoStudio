package com.livesubtitle.app

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Asks Gemini for its model list: free, and only answered for a valid key. */
class KeyCheck(private val baseUrl: String = "https://generativelanguage.googleapis.com") {
    enum class Result { GOOD, BAD, UNKNOWN }

    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    /** [done] is called once, on a network thread. */
    fun run(key: String, done: (Result) -> Unit) {
        val request = try {
            Request.Builder().url("$baseUrl/v1beta/models?pageSize=1").header("x-goog-api-key", key).build()
        } catch (_: IllegalArgumentException) {
            return done(Result.BAD) // characters that cannot be part of a key
        }
        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = done(Result.UNKNOWN)
            override fun onResponse(call: Call, response: Response) = response.use {
                done(when (it.code) {
                    200 -> Result.GOOD
                    400, 401, 403 -> Result.BAD
                    else -> Result.UNKNOWN
                })
            }
        })
    }
}
