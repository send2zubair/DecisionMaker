package com.decisionmaker.app

import android.content.Context
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Owns the live session for the whole app process, so it survives the screen being closed
 * or recreated while [ListeningService] keeps the process alive. Screens observe [state].
 * Everything runs on the main thread.
 */
class SessionController(private val context: Context) : LiveSession.Listener, SuggestionEngine.Listener {

    data class State(
        val status: LiveSession.Status = LiveSession.Status.IDLE,
        val error: String? = null,
        val turns: List<Turn> = emptyList(),
        val liveText: String = "",
        val suggestions: Suggestions? = null,
        val loading: Boolean = false,
        val matchingSavedVoice: Boolean = false,
    )

    interface Observer {
        fun onState(state: State)
        /** New cards just arrived (for haptics and the latency log). */
        fun onCardsArrived(timing: SuggestionEngine.Timing)
    }

    private val http = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private val api = ApiClient(http)
    val prefs = AppPrefs(context)
    private val session = LiveSession(api, http, VoiceProfileStore(context), prefs, this)
    private val engine = SuggestionEngine(api, this)

    var state = State()
        private set

    var observer: Observer? = null
        set(value) {
            field = value
            value?.onState(state)
        }

    val isActive: Boolean get() = session.isActive()

    /** Call while the app is in the foreground and holds RECORD_AUDIO. */
    fun start(sessionContext: SessionContext) {
        engine.reset()
        engine.context = sessionContext
        update { copy(suggestions = null, error = null) }
        // Keeps the mic and network allowed while the screen is locked.
        ListeningService.start(context)
        session.start()
    }

    /** Stops listening and returns what was said, for the summary. */
    fun stop(): Pair<List<Turn>, Long> {
        session.stop()
        engine.reset()
        return session.transcript() to session.startedAt
    }

    fun forceEndTurn() = session.forceEndTurn()
    fun skipCalibration() = session.skipCalibration()
    fun flipTurn(index: Int) = session.flipTurn(index)
    fun appendTurn(turn: Turn) = session.appendTurn(turn)
    fun debugDropConnection() = session.debugDropConnection()

    /** Shows a message from the screen (e.g. a missing permission) as the error banner. */
    fun showError(message: String) = update { copy(status = LiveSession.Status.ERROR, error = message) }

    // LiveSession.Listener

    override fun onStatus(status: LiveSession.Status, error: String?) {
        if (!session.isActive()) ListeningService.stop(context)
        update { copy(status = status, error = error ?: this.error.takeIf { status != LiveSession.Status.IDLE }) }
    }

    override fun onTurns(turns: List<Turn>, liveText: String) = update { copy(turns = turns, liveText = liveText) }

    override fun onEagerEndOfTurn(turn: Turn, history: List<Turn>) {
        if (SuggestionEngine.shouldSuggestFor(turn)) engine.speculate(history)
    }

    override fun onTurnResumed() = engine.cancelSpeculation()

    override fun onEndOfTurn(turn: Turn, history: List<Turn>, endedAt: Long) {
        if (SuggestionEngine.shouldSuggestFor(turn)) engine.requestFor(history, endedAt) else engine.cancelSpeculation()
    }

    override fun onTurnFlipped(turn: Turn, history: List<Turn>, isLatest: Boolean) {
        // Relabelling the newest turn as the other person should produce cards for it.
        if (isLatest && SuggestionEngine.shouldSuggestFor(turn)) engine.requestFor(history, System.currentTimeMillis())
    }

    override fun onNotice(message: String?) = update { copy(error = message) }

    // SuggestionEngine.Listener

    override fun onLoading(loading: Boolean) = update { copy(loading = loading) }

    override fun onSuggestions(suggestions: Suggestions, timing: SuggestionEngine.Timing) {
        update { copy(suggestions = suggestions, error = null) }
        observer?.onCardsArrived(timing)
    }

    override fun onError(message: String) = update { copy(error = message) }

    private fun update(change: State.() -> State) {
        state = state.change().copy(matchingSavedVoice = session.matchingSavedVoice)
        observer?.onState(state)
    }
}
