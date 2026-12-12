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
 * Deepgram Flux streaming client. See CLAUDE.md "External API notes".
 * Listener callbacks run on OkHttp's background thread.
 */
class FluxClient(private val http: OkHttpClient, private val language: Language, private val listener: Listener) {

    interface Listener {
        fun onOpen()
        /** [start]/[end]: seconds since the first audio chunk, from the turn's words. */
        fun onTurn(event: String, transcript: String, start: Double, end: Double)
        /** The connection failed or closed without us asking. */
        fun onLost(message: String)
    }

    @Volatile private var socket: WebSocket? = null
    @Volatile private var closedByUs = false
    @Volatile private var lastProblem: String? = null

    fun connect(token: String) {
        val request = Request.Builder()
            .url(URL_BASE + "&model=" + language.fluxModel)
            .header("Authorization", "Bearer $token")
            .build()
        socket = http.newWebSocket(request, socketListener)
    }

    /** Raw 16 kHz mono linear16 PCM. Safe to call from the mic thread. */
    fun sendAudio(pcm: ByteArray, length: Int) {
        socket?.send(pcm.toByteString(0, length))
    }

    /** Ends the current turn now ("Suggest now"). */
    fun forceEndTurn() {
        socket?.send("""{"type":"ForceEndTurn"}""")
    }

    /** Debug only: kills the socket as if the network dropped. */
    fun debugCancel() {
        socket?.cancel()
    }

    /** Asks Flux to flush the last turn, then closes. */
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
            when (message.optString("type")) {
                "TurnInfo" -> {
                    val transcript = message.optString("transcript")
                    if (BuildConfig.DEBUG && !loggedRawTurn && transcript.isNotEmpty()) {
                        loggedRawTurn = true
                        Log.d(TAG, "raw turn message: $text")
                    }
                    val words = message.optJSONArray("words")
                    val count = words?.length() ?: 0
                    val start = if (count > 0) words!!.getJSONObject(0).optDouble("start") else message.optDouble("audio_window_start", 0.0)
                    val end = if (count > 0) words!!.getJSONObject(count - 1).optDouble("end") else message.optDouble("audio_window_end", 0.0)
                    listener.onTurn(message.optString("event"), transcript, start, end)
                }
                // Deepgram closes the socket right after an Error; report it when it closes.
                "Error" -> {
                    lastProblem = "Deepgram ${message.optString("code")}: ${message.optString("description")}"
                    Log.w(TAG, text)
                }
                "Warning" -> Log.d(TAG, "warning: ${message.optString("code")} ${message.optString("description")}")
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            Log.d(TAG, "closed $code $reason ${lastProblem.orEmpty()}")
            if (!closedByUs) {
                listener.onLost("Connection to Deepgram lost (code $code): ${lastProblem ?: reason.ifEmpty { "no reason given" }}")
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.w(TAG, "failure ${response?.code} ${response?.header("dg-error")}", t)
            if (closedByUs) return
            val detail = response?.header("dg-error") ?: lastProblem ?: t.message ?: t.javaClass.simpleName
            val status = response?.let { " (HTTP ${it.code})" }.orEmpty()
            listener.onLost("Connection to Deepgram failed$status: $detail")
        }
    }

    companion object {
        private const val TAG = "flux"
        private const val CLOSE_GRACE_MS = 1500L
        const val SAMPLE_RATE = 16000

        // Flux rejects `diarize_model` and `diarize` (HTTP 400, checked 2026-12-11).
        // eager_eot_threshold makes Flux send EagerEndOfTurn so /suggest can start early.
        private const val URL_BASE = "wss://api.deepgram.com/v2/listen" +
            "?encoding=linear16&sample_rate=$SAMPLE_RATE" +
            "&eot_threshold=0.7&eager_eot_threshold=0.5"

        @Volatile private var loggedRawTurn = false
    }
}
