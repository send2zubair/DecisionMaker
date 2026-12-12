package com.decisionmaker.app

import android.os.Handler
import android.os.Looper
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

/**
 * Deepgram Nova-3 streaming with diarization, used only to label who spoke.
 * Flux has no speaker labels (checked 2026-12-12), so turn detection stays on Flux.
 * Fills [timeline]; listener callbacks run on OkHttp's background thread.
 */
class SpeakerClient(
    private val http: OkHttpClient,
    private val timeline: SpeakerTimeline,
    private val language: Language,
    private val listener: Listener,
) {
    interface Listener {
        fun onOpen()
        fun onLost(message: String)
    }

    @Volatile private var socket: WebSocket? = null
    @Volatile private var closedByUs = false

    fun connect(token: String) {
        val request = Request.Builder()
            .url(URL_BASE + "&language=" + language.novaLanguage)
            .header("Authorization", "Bearer $token")
            .build()
        socket = http.newWebSocket(request, socketListener)
    }

    fun sendAudio(pcm: ByteArray, length: Int) {
        socket?.send(pcm.toByteString(0, length))
    }

    fun close() {
        closedByUs = true
        val ws = socket ?: return
        ws.send("""{"type":"CloseStream"}""")
        Handler(Looper.getMainLooper()).postDelayed({ ws.close(1000, null) }, CLOSE_GRACE_MS)
    }

    private val socketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = runCatching { JSONObject(text) }.getOrNull() ?: return
            if (message.optString("type") != "Results") return
            val words = message.optJSONObject("channel")
                ?.optJSONArray("alternatives")?.optJSONObject(0)
                ?.optJSONArray("words") ?: return
            val spans = (0 until words.length()).mapNotNull { i ->
                val word = words.getJSONObject(i)
                if (!word.has("speaker")) return@mapNotNull null
                SpeakerTimeline.Span(word.getDouble("start"), word.getDouble("end"), word.getInt("speaker"))
            }
            val windowEnd = message.optDouble("start", 0.0) + message.optDouble("duration", 0.0)
            timeline.onResult(spans, message.optBoolean("is_final"), windowEnd)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!closedByUs) listener.onLost("Speaker labels stopped (code $code). Turns count as the other person.")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.w(TAG, "failure ${response?.code} ${response?.header("dg-error")}", t)
            if (!closedByUs) listener.onLost("Speaker labels unavailable. Turns count as the other person.")
        }
    }

    private companion object {
        const val TAG = "speakers"
        const val CLOSE_GRACE_MS = 1500L

        // interim_results gives labels before the turn is final, so we rarely wait.
        const val URL_BASE = "wss://api.deepgram.com/v1/listen" +
            "?model=nova-3&encoding=linear16&sample_rate=${FluxClient.SAMPLE_RATE}" +
            "&diarize=true&interim_results=true&punctuate=false"
    }
}
