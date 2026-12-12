package com.decisionmaker.app

import android.os.Handler
import android.os.Looper
import android.util.Log
import okhttp3.OkHttpClient

/**
 * Live session: mic → [DeepgramLink] (Flux turns + Nova-3 speakers) → labelled transcript.
 * "Me" comes from the saved voice profile if there is one ([SpeakerRoles]); otherwise the
 * first sentence after Start is calibration.
 * Turns and audio live in memory only and are cleared when a new session starts.
 * All Listener callbacks arrive on the main thread.
 */
class LiveSession(
    private val api: ApiClient,
    private val http: OkHttpClient,
    private val profiles: VoiceProfileStore,
    private val prefs: AppPrefs,
    private val listener: Listener,
) {
    enum class Status { IDLE, CONNECTING, CALIBRATING, LISTENING, ERROR }

    interface Listener {
        fun onStatus(status: Status, error: String?)
        fun onTurns(turns: List<Turn>, liveText: String)
        /** Flux thinks the turn is probably over. The turn is not in the history yet. */
        fun onEagerEndOfTurn(turn: Turn, history: List<Turn>)
        /** The speaker kept going after an eager end of turn. */
        fun onTurnResumed()
        /** The turn is final, labelled, and has been added to the history. */
        fun onEndOfTurn(turn: Turn, history: List<Turn>, endedAt: Long)
        /** The user flipped a turn's label. [isLatest] is true for the newest turn. */
        fun onTurnFlipped(turn: Turn, history: List<Turn>, isLatest: Boolean)
        /** Something non-fatal the user should know; null clears it. */
        fun onNotice(message: String?)
    }

    /** A finished Flux turn waiting for Nova-3 to label it. Times are epoch seconds. */
    private class PendingTurn(val text: String, val start: Double, val end: Double, val endedAt: Long)

    private val main = Handler(Looper.getMainLooper())
    private val timeline = SpeakerTimeline()
    private val ring = AudioRing()
    private val roles = SpeakerRoles(ring)
    private val turns = mutableListOf<Turn>()
    private val pending = ArrayDeque<PendingTurn>()
    private var liveText = ""
    private var calibrationStart: Double? = null
    private var calibrationWords = 0
    private val calibrationTurns = mutableListOf<Int>()
    private var link: DeepgramLink? = null
    private var mic: MicStreamer? = null
    /** Bumped on each start so late callbacks from an older session are ignored. */
    private var generation = 0

    var status = Status.IDLE
        private set

    /** When the current session started (for the summary). */
    var startedAt = 0L
        private set

    /** True while listening for a voice that matches the user's profile. */
    val matchingSavedVoice: Boolean
        get() = roles.isMatching && link?.hasSpeakers == true

    /** The finished turns so far (for the summary at Stop). */
    fun transcript(): List<Turn> = turns.toList()

    fun start() {
        if (isActive()) return
        val gen = ++generation
        turns.clear()
        pending.clear()
        timeline.clear()
        ring.clear()
        roles.reset(profiles.load())
        calibrationStart = null
        calibrationWords = 0
        calibrationTurns.clear()
        liveText = ""
        publishTurns()
        setStatus(Status.CONNECTING)
        startedAt = System.currentTimeMillis()
        val newLink = DeepgramLink(api, http, timeline, prefs.language, linkListener(gen))
        link = newLink
        // Capture right away so nothing said while connecting is lost.
        val streamer = MicStreamer { pcm, length ->
            ring.write(pcm, length)
            newLink.onAudio(pcm, length)
        }
        if (!streamer.start()) {
            fail("Could not open the microphone.")
            return
        }
        mic = streamer
        newLink.open()
    }

    fun stop() {
        teardown()
        liveText = ""
        publishTurns()
        setStatus(Status.IDLE)
    }

    fun isActive() = status == Status.CONNECTING || status == Status.CALIBRATING || status == Status.LISTENING

    fun forceEndTurn() {
        link?.forceEndTurn()
    }

    /** Debug only: drops the Deepgram connection to test reconnecting. */
    fun debugDropConnection() {
        link?.debugDrop()
    }

    /** Skips voice calibration; every turn counts as the other person until flipped. */
    fun skipCalibration() {
        if (status != Status.CALIBRATING) return
        setStatus(Status.LISTENING)
        resolvePending()
    }

    /** Dev helper: adds a finished turn without audio (Mock turn button). */
    fun appendTurn(turn: Turn) = addTurn(turn, System.currentTimeMillis())

    /** Flips me ↔ other for one turn, and remembers it for that voice's future turns. */
    fun flipTurn(index: Int) {
        val old = turns.getOrNull(index) ?: return
        val flipped = old.copy(speaker = if (old.speaker == Speaker.ME) Speaker.OTHER else Speaker.ME)
        turns[index] = flipped
        old.speakerId?.let { roles.set(it, flipped.speaker) }
        publishTurns()
        listener.onTurnFlipped(flipped, turns.toList(), index == turns.lastIndex)
    }

    private fun linkListener(gen: Int) = object : DeepgramLink.Listener {
        override fun onStreaming(withSpeakers: Boolean, isReconnect: Boolean) {
            if (gen != generation) return
            Log.d(TAG, "listening ${System.currentTimeMillis() - startedAt} ms after Start")
            if (isReconnect) {
                // Ids from the old Nova-3 stream are gone; turns already labelled keep theirs.
                roles.newEpoch()
                pending.clear()
                listener.onNotice(null)
                if (status == Status.CALIBRATING) calibrationStart = null
                setStatus(status)
                return
            }
            if (!withSpeakers) listener.onNotice("Speaker labels unavailable. Turns count as the other person.")
            // With a voice profile there's nothing to say first: matching happens as people talk.
            val calibrate = withSpeakers && !roles.isMatching
            setStatus(if (calibrate) Status.CALIBRATING else Status.LISTENING)
        }

        override fun onTurn(event: String, transcript: String, start: Double, end: Double) {
            if (gen == generation) handleTurn(event, transcript, start, end)
        }

        override fun onReconnecting(attempt: Int) {
            if (gen != generation) return
            liveText = ""
            publishTurns()
            listener.onNotice("Connection lost. Reconnecting… (try $attempt)")
        }

        override fun onFailed(message: String) {
            if (gen == generation) fail("Connection to Deepgram lost: $message")
        }
    }

    private fun handleTurn(event: String, transcript: String, start: Double, end: Double) {
        val text = transcript.trim()
        when (event) {
            "EndOfTurn" -> {
                liveText = ""
                if (text.isNotEmpty()) {
                    pending.addLast(PendingTurn(text, start, end, System.currentTimeMillis()))
                    resolvePending()
                } else {
                    publishTurns()
                }
                return
            }
            "EagerEndOfTurn" -> if (text.isNotEmpty() && status == Status.LISTENING) {
                // The diarizer lags at voice changes, so the label here is often still the
                // previous speaker's. Speculate as "other"; EndOfTurn drops it if it was "me".
                val turn = Turn(Speaker.OTHER, text, timeline.speakerFor(start, end))
                listener.onEagerEndOfTurn(turn, turns + turn)
            }
            "TurnResumed" -> listener.onTurnResumed()
        }
        liveText = transcript
        publishTurns()
    }

    /**
     * Labels finished turns in order. Waits briefly if Nova-3 has not heard the end of the
     * turn yet; eager speculation is already running, so this rarely adds latency.
     */
    private fun resolvePending() {
        while (true) {
            val next = pending.firstOrNull() ?: return
            val waited = System.currentTimeMillis() - next.endedAt
            if (link?.hasSpeakers == true && !timeline.covers(next.end) && waited < MAX_LABEL_WAIT_MS) {
                val gen = generation
                main.postDelayed({ if (gen == generation) resolvePending() }, LABEL_POLL_MS)
                return
            }
            pending.removeFirst()
            if (waited > 0) Log.d(TAG, "labelled after $waited ms")
            if (status == Status.CALIBRATING) calibrate(next) else addLabelled(next)
        }
    }

    private fun addLabelled(next: PendingTurn) {
        val id = timeline.speakerFor(next.start, next.end)
        if (id != null) {
            val offset = link?.epochStart ?: 0.0
            val matched = roles.learn(id, offset + next.start, offset + next.end)
            if (matched != null) relabel(matched)
        }
        addTurn(Turn(roles.roleOf(id), next.text, id), next.endedAt)
    }

    /** Earlier turns from a newly matched voice become "me". */
    private fun relabel(meId: Int) {
        for (i in turns.indices) {
            if (turns[i].speakerId == meId) turns[i] = turns[i].copy(speaker = Speaker.ME)
        }
        publishTurns()
        setStatus(status) // Refresh the hint.
    }

    /**
     * Calibration turns are the user. Flux may split a sentence into short turns, and the
     * diarizer's first guess on a short clip is unreliable, so collect [MIN_CALIBRATION_WORDS]
     * words and pick the voice that talked most across all of them.
     */
    private fun calibrate(next: PendingTurn) {
        val start = calibrationStart ?: next.start
        calibrationStart = start
        calibrationWords += next.text.split(' ').count { it.isNotBlank() }
        addTurn(Turn(Speaker.ME, next.text), next.endedAt)
        calibrationTurns += turns.lastIndex
        if (calibrationWords < MIN_CALIBRATION_WORDS) return

        val id = timeline.speakerFor(start, next.end)
        if (id == null) {
            listener.onNotice("Didn't catch your voice. Say another sentence.")
            calibrationStart = null
            calibrationWords = 0
            return
        }
        val offset = link?.epochStart ?: 0.0
        roles.learn(id, offset + start, offset + next.end)
        roles.set(id, Speaker.ME)
        calibrationTurns.forEach { turns[it] = turns[it].copy(speakerId = id) }
        Log.d(TAG, "calibrated: speaker $id is me (from $calibrationWords words)")
        listener.onNotice(null)
        setStatus(Status.LISTENING)
        publishTurns()
    }

    private fun addTurn(turn: Turn, endedAt: Long) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "turn: id ${turn.speakerId} → ${turn.speaker} \"${turn.text.split(' ').take(4).joinToString(" ")}…\"")
        }
        turns += turn
        publishTurns()
        listener.onEndOfTurn(turn, turns.toList(), endedAt)
    }

    private fun publishTurns() = listener.onTurns(turns.toList(), liveText)

    private fun teardown() {
        mic?.stop()
        mic = null
        link?.close()
        link = null
        pending.clear()
        ring.clear()
    }

    private fun fail(message: String) {
        teardown()
        liveText = ""
        publishTurns()
        setStatus(Status.ERROR, message)
    }

    private fun setStatus(newStatus: Status, error: String? = null) {
        status = newStatus
        listener.onStatus(newStatus, error)
    }

    private companion object {
        const val TAG = "speakers"
        const val MAX_LABEL_WAIT_MS = 700L
        const val LABEL_POLL_MS = 40L
        const val MIN_CALIBRATION_WORDS = 6
    }
}
