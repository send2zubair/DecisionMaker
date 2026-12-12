package com.decisionmaker.app

import android.os.Handler
import android.os.Looper
import android.util.Log
import okhttp3.OkHttpClient

/**
 * Both Deepgram sockets (Flux for turns, Nova-3 for speakers) plus the mic audio fan-out.
 *
 * Audio is held in memory until both sockets are open, then the same backlog and live chunks
 * go to both, so their clocks match. Each connection is an "epoch" whose clock starts at 0;
 * [epochStart] says where that is in the session's audio (seconds since Start).
 * If a socket drops, both are reopened with a fresh token, up to [MAX_ATTEMPTS] times.
 * Listener callbacks arrive on the main thread.
 */
class DeepgramLink(
    private val api: ApiClient,
    private val http: OkHttpClient,
    private val timeline: SpeakerTimeline,
    private val language: Language,
    private val listener: Listener,
) {
    interface Listener {
        /** Audio is flowing. [withSpeakers] is false if Nova-3 could not be opened. */
        fun onStreaming(withSpeakers: Boolean, isReconnect: Boolean)
        fun onTurn(event: String, transcript: String, start: Double, end: Double)
        fun onReconnecting(attempt: Int)
        /** Gave up; the session should end with [message]. */
        fun onFailed(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val backlog = ArrayDeque<ByteArray>()
    private var backlogBytes = 0
    private var receivedBytes = 0L
    @Volatile private var streaming = false
    @Volatile private var flux: FluxClient? = null
    @Volatile private var speakers: SpeakerClient? = null
    private var fluxOpen = false
    private var speakersSettled = false
    private var epoch = 0
    private var attempts = 0
    private var closed = false
    private var openedAt = 0L

    /** Session seconds at which the current epoch's clock is 0. */
    @Volatile var epochStart = 0.0
        private set

    val hasSpeakers: Boolean get() = speakers != null

    fun open() {
        closed = false
        openedAt = System.currentTimeMillis()
        connectWithFreshToken(isReconnect = false)
    }

    /** From the mic thread: forward live audio, or hold it while (re)connecting. */
    fun onAudio(pcm: ByteArray, length: Int) {
        synchronized(lock) {
            receivedBytes += length
            if (streaming) {
                flux?.sendAudio(pcm, length)
                speakers?.sendAudio(pcm, length)
                return
            }
            backlog.addLast(pcm.copyOf(length))
            backlogBytes += length
            // Keep only the newest audio; move the epoch start forward to match.
            while (backlogBytes > MAX_BACKLOG_BYTES) {
                val dropped = backlog.removeFirst()
                backlogBytes -= dropped.size
                epochStart += dropped.size / BYTES_PER_SECOND
            }
        }
    }

    fun forceEndTurn() {
        flux?.forceEndTurn()
    }

    fun close() {
        closed = true
        epoch++
        closeSockets()
        synchronized(lock) {
            streaming = false
            backlog.clear()
            backlogBytes = 0
            receivedBytes = 0
            epochStart = 0.0
        }
    }

    /** Debug only: simulates a dropped connection to exercise reconnecting. */
    fun debugDrop() {
        flux?.debugCancel()
    }

    private fun connectWithFreshToken(isReconnect: Boolean) {
        val myEpoch = ++epoch
        api.fetchToken { result ->
            main.post {
                if (myEpoch != epoch || closed) return@post
                result
                    .onSuccess { connect(it, myEpoch, isReconnect) }
                    .onFailure { lost(myEpoch, it.message ?: "Token request failed") }
            }
        }
    }

    private fun connect(token: String, myEpoch: Int, isReconnect: Boolean) {
        fluxOpen = false
        speakersSettled = false
        timeline.clear()
        val fluxClient = FluxClient(http, language, object : FluxClient.Listener {
            override fun onOpen() = onMain(myEpoch) { fluxOpen = true; startStreamingWhenReady(isReconnect) }
            override fun onTurn(event: String, transcript: String, start: Double, end: Double) =
                onMain(myEpoch) { listener.onTurn(event, transcript, start, end) }
            override fun onLost(message: String) = onMain(myEpoch) { lost(myEpoch, message) }
        })
        val speakerClient = SpeakerClient(http, timeline, language, object : SpeakerClient.Listener {
            override fun onOpen() = onMain(myEpoch) { speakersSettled = true; startStreamingWhenReady(isReconnect) }
            override fun onLost(message: String) = onMain(myEpoch) {
                if (streaming) {
                    lost(myEpoch, message)
                } else {
                    // Nova-3 wouldn't open: carry on without speaker labels this time.
                    Log.w(TAG, "speakers unavailable: $message")
                    speakers = null
                    speakersSettled = true
                    startStreamingWhenReady(isReconnect)
                }
            }
        })
        flux = fluxClient
        speakers = speakerClient
        fluxClient.connect(token)
        speakerClient.connect(token)
    }

    private fun startStreamingWhenReady(isReconnect: Boolean) {
        if (!fluxOpen || !speakersSettled || streaming) return
        val held: Double
        synchronized(lock) {
            held = backlogBytes / BYTES_PER_SECOND
            for (chunk in backlog) {
                flux?.sendAudio(chunk, chunk.size)
                speakers?.sendAudio(chunk, chunk.size)
            }
            backlog.clear()
            backlogBytes = 0
            streaming = true
        }
        attempts = 0
        Log.d(TAG, "streaming ${System.currentTimeMillis() - openedAt} ms after open, ${"%.1f".format(held)} s held" +
            if (isReconnect) " (reconnected, epoch starts at ${"%.1f".format(epochStart)} s)" else "")
        listener.onStreaming(speakers != null, isReconnect)
    }

    /** A socket dropped or failed: reopen both, or give up after [MAX_ATTEMPTS]. */
    private fun lost(myEpoch: Int, message: String) {
        if (myEpoch != epoch || closed) return
        Log.w(TAG, "lost: $message")
        epoch++ // Ignore anything else from these sockets.
        closeSockets()
        synchronized(lock) {
            if (streaming) {
                streaming = false
                epochStart = receivedBytes / BYTES_PER_SECOND
            }
        }
        if (attempts >= MAX_ATTEMPTS) {
            listener.onFailed(message)
            return
        }
        attempts++
        listener.onReconnecting(attempts)
        val delay = RETRY_BASE_MS shl (attempts - 1)
        val myRetry = epoch
        openedAt = System.currentTimeMillis() + delay
        main.postDelayed({ if (myRetry == epoch && !closed) connectWithFreshToken(isReconnect = true) }, delay)
    }

    private fun closeSockets() {
        flux?.close()
        flux = null
        speakers?.close()
        speakers = null
    }

    private fun onMain(myEpoch: Int, block: () -> Unit) {
        main.post { if (myEpoch == epoch && !closed) block() }
    }

    private companion object {
        const val TAG = "link"
        const val BYTES_PER_SECOND = FluxClient.SAMPLE_RATE * 2.0
        const val MAX_BACKLOG_BYTES = FluxClient.SAMPLE_RATE * 2 * 30
        const val MAX_ATTEMPTS = 3
        const val RETRY_BASE_MS = 1000L
    }
}
