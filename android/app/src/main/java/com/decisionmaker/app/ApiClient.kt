package com.decisionmaker.app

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

/**
 * Talks to our Cloudflare Worker. The real Deepgram and Anthropic keys never reach the app.
 * Callbacks run on OkHttp's background threads.
 */
class ApiClient(private val http: OkHttpClient) {

    private val baseUrl = BuildConfig.API_URL.trimEnd('/')
    private val json = "application/json".toMediaType()

    /** Gets a short-lived Deepgram token. */
    fun fetchToken(callback: (Result<String>) -> Unit) {
        post("/token", "{}") { result ->
            callback(result.mapCatching { JSONObject(it).getString("access_token") })
        }
    }

    /** Asks for agree / disagree / neutral replies. Cancel the returned call to abort. */
    fun suggest(turns: List<Turn>, context: SessionContext, callback: (Result<SuggestResponse>) -> Unit): Call {
        val body = JSONObject().put("turns", JSONArray().apply {
            turns.forEach { put(JSONObject().put("speaker", it.speaker.wire).put("text", it.text)) }
        })
        context.goal?.takeIf { it.isNotBlank() }?.let { body.put("goal", it) }
        context.tone?.let { body.put("tone", it.wire) }
        return post("/suggest", body.toString()) { result ->
            callback(result.mapCatching { parseSuggestResponse(JSONObject(it)) })
        }
    }

    private fun parseSuggestResponse(obj: JSONObject) = SuggestResponse(
        suggestions = Suggestions(
            agree = obj.getString("agree"),
            disagree = obj.getString("disagree"),
            neutral = obj.getString("neutral"),
        ),
        latencyMs = if (obj.has("latency_ms")) obj.getLong("latency_ms") else null,
    )

    private fun post(path: String, body: String, callback: (Result<String>) -> Unit): Call {
        val request = Request.Builder()
            .url(baseUrl + path)
            .header("x-app-secret", BuildConfig.APP_SECRET)
            .post(body.toRequestBody(json))
            .build()
        val call = http.newCall(request)
        if (baseUrl.isEmpty()) {
            callback(Result.failure(IOException("Missing API_URL. Fill in android/secrets.properties and rebuild.")))
            return call
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = callback(Result.failure(e))

            override fun onResponse(call: Call, response: Response) = response.use {
                if (!it.isSuccessful) {
                    callback(Result.failure(IOException("Request to $path failed (${it.code})")))
                } else {
                    callback(Result.success(it.body?.string().orEmpty()))
                }
            }
        })
        return call
    }
}
