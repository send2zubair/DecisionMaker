package com.decisionmaker.app

import android.os.Handler
import android.os.Looper
import android.util.Log
import okhttp3.Call

/**
 * Fetches the three cards for the latest turn.
 * - [speculate] starts a request on EagerEndOfTurn; [requestFor] reuses it if the final
 *   transcript has the same words, otherwise starts a fresh request.
 * - A newer turn cancels anything still in flight.
 * All Listener callbacks arrive on the main thread.
 */
class SuggestionEngine(private val api: ApiClient, private val listener: Listener) {

    interface Listener {
        fun onLoading(loading: Boolean)
        fun onSuggestions(suggestions: Suggestions, timing: Timing)
        fun onError(message: String)
    }

    data class Timing(val endedAt: Long, val serverMs: Long?, val eager: Boolean)

    private val main = Handler(Looper.getMainLooper())

    /** One /suggest call whose result may arrive before anyone is waiting for it. */
    private inner class Pending(turns: List<Turn>) {
        private var result: Result<SuggestResponse>? = null
        private var waiter: ((Result<SuggestResponse>) -> Unit)? = null
        private var cancelled = false
        private val call: Call = api.suggest(turns.takeLast(MAX_TURNS), context) { r ->
            main.post {
                if (cancelled) return@post
                result = r
                waiter?.invoke(r)
            }
        }

        fun whenDone(callback: (Result<SuggestResponse>) -> Unit) {
            val done = result
            if (done != null) callback(done) else waiter = callback
        }

        fun cancel() {
            cancelled = true
            call.cancel()
        }
    }

    private class Speculation(val text: String, val pending: Pending)

    /** Goal and tone for the current session; set before it starts. */
    var context = SessionContext()

    private var speculation: Speculation? = null
    private var active: Pending? = null

    fun speculate(history: List<Turn>) {
        cancelSpeculation()
        val last = history.lastOrNull() ?: return
        speculation = Speculation(last.text, Pending(history))
    }

    fun cancelSpeculation() {
        speculation?.pending?.cancel()
        speculation = null
    }

    fun requestFor(history: List<Turn>, endedAt: Long) {
        val last = history.lastOrNull() ?: return
        val spec = speculation
        speculation = null
        active?.cancel()

        val eager = spec != null && sameWords(spec.text, last.text)
        if (spec != null) {
            if (!eager) spec.pending.cancel()
            Log.d(TAG, "[eager] ${if (eager) "hit" else "miss"}")
        }

        val pending = if (eager) spec!!.pending else Pending(history)
        active = pending
        listener.onLoading(true)
        pending.whenDone { result ->
            if (active !== pending) return@whenDone
            active = null
            listener.onLoading(false)
            result
                .onSuccess { listener.onSuggestions(it.suggestions, Timing(endedAt, it.latencyMs, eager)) }
                .onFailure { listener.onError(it.message ?: "Suggest request failed") }
        }
    }

    /** Cancels everything (new session). */
    fun reset() {
        cancelSpeculation()
        active?.cancel()
        active = null
        listener.onLoading(false)
    }

    companion object {
        private const val TAG = "suggest"
        private const val MIN_WORDS = 3
        private const val MAX_TURNS = 10
        private val NON_WORD = Regex("[^\\p{L}\\p{N}\\s']")
        private val SPACES = Regex("\\s+")

        /** Only the other person's turns with real content get suggestions. */
        fun shouldSuggestFor(turn: Turn): Boolean =
            turn.speaker == Speaker.OTHER && turn.text.split(SPACES).count { it.isNotBlank() } >= MIN_WORDS

        /** Compares transcripts while ignoring case, punctuation and spacing. */
        private fun sameWords(a: String, b: String): Boolean = normalize(a) == normalize(b)

        private fun normalize(text: String) = text.lowercase().replace(NON_WORD, "").replace(SPACES, " ").trim()
    }
}
