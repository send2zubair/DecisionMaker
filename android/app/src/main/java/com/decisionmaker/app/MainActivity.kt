package com.decisionmaker.app

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.decisionmaker.app.LiveSession.Status

/** The Session screen. It only shows [SessionController]'s state and forwards taps. */
class MainActivity : Activity(), SessionController.Observer {

    private val controller by lazy { (application as DecisionMakerApp).controller }

    private lateinit var transcript: TranscriptView
    private lateinit var cards: List<SuggestionCard>
    private lateinit var hint: TextView
    private lateinit var errorText: TextView
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var startStop: TextView
    private lateinit var suggestNow: TextView
    private lateinit var settingsButton: View
    private var pulse: ObjectAnimator? = null
    private var pulsing = false
    private var shownSuggestions: Suggestions? = null
    private var mockIndex = 0
    private val sheet by lazy { SessionSheet(this, controller.prefs) }
    private var pendingContext = SessionContext()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applySystemBarInsets(findViewById(R.id.root))

        transcript = TranscriptView(findViewById(R.id.transcriptScroll), findViewById(R.id.transcript)) { index ->
            controller.flipTurn(index)
        }
        cards = listOf(
            SuggestionCard(findViewById(R.id.cardAgree), R.string.agree, R.color.agree, R.color.agree_surface),
            SuggestionCard(findViewById(R.id.cardDisagree), R.string.disagree, R.color.disagree, R.color.disagree_surface),
            SuggestionCard(findViewById(R.id.cardNeutral), R.string.neutral, R.color.neutral, R.color.neutral_surface),
        )
        hint = findViewById(R.id.hint)
        errorText = findViewById<TextView>(R.id.errorText).apply {
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.disagree_surface))
        }
        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById<TextView>(R.id.statusText).apply {
            if (BuildConfig.DEBUG) {
                // Debug only: long-press to simulate a dropped connection.
                setOnLongClickListener { controller.debugDropConnection(); true }
            }
        }
        startStop = findViewById<TextView>(R.id.startStopButton).apply { setOnClickListener { toggleListening(it) } }
        suggestNow = findViewById<TextView>(R.id.suggestNowButton).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                // While calibrating this button reads "Skip".
                if (controller.state.status == Status.CALIBRATING) controller.skipCalibration() else controller.forceEndTurn()
            }
        }
        settingsButton = findViewById<View>(R.id.settingsButton).apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        findViewById<View>(R.id.mockTurnButton).apply {
            visibility = if (BuildConfig.DEBUG) View.VISIBLE else View.GONE
            setOnClickListener {
                controller.appendTurn(MOCK_TURNS[mockIndex % MOCK_TURNS.size])
                mockIndex++
            }
        }
    }

    override fun onStart() {
        super.onStart()
        controller.observer = this
    }

    override fun onStop() {
        // The session keeps running; this screen just stops drawing it.
        if (controller.observer === this) controller.observer = null
        super.onStop()
    }

    private fun toggleListening(button: View) {
        button.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (controller.isActive) {
            val (turns, startedAt) = controller.stop()
            if (turns.isNotEmpty()) showSummary(turns, startedAt)
        } else {
            sheet.show { context ->
                pendingContext = context
                startWithPermission()
            }
        }
    }

    private fun startWithPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            controller.start(pendingContext)
        } else {
            // Notifications are optional: without them the listening service still runs.
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), REQUEST_MIC)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            controller.start(pendingContext)
        } else {
            controller.showError(getString(R.string.mic_needed))
        }
    }

    /** At Stop: save the transcript on this phone, or discard it. */
    private fun showSummary(turns: List<Turn>, startedAt: Long) {
        val minutes = ((System.currentTimeMillis() - startedAt) / 60_000).toInt()
        val theirs = turns.count { it.speaker == Speaker.OTHER }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.summary_title)
            .setMessage(getString(R.string.summary_message, turns.size, theirs, maxOf(minutes, 1)))
            .setPositiveButton(R.string.summary_save) { _, _ ->
                TranscriptStore(this).save(turns, startedAt)
                Toast.makeText(this, R.string.summary_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.summary_discard, null)
            .show()
    }

    // SessionController.Observer

    override fun onState(state: SessionController.State) {
        val status = state.status
        val micOn = status == Status.LISTENING || status == Status.CALIBRATING
        // The mic is already on while connecting (audio is held until Deepgram is ready).
        val active = micOn || status == Status.CONNECTING

        startStop.setText(
            when (status) {
                Status.CONNECTING -> R.string.connecting
                Status.LISTENING, Status.CALIBRATING -> R.string.stop
                else -> R.string.start
            },
        )
        startStop.backgroundTintList = ColorStateList.valueOf(getColor(if (active) R.color.disagree else R.color.agree))
        startStop.alpha = if (status == Status.CONNECTING) 0.7f else 1f
        suggestNow.visibility = if (micOn) View.VISIBLE else View.GONE
        suggestNow.setText(if (status == Status.CALIBRATING) R.string.skip else R.string.suggest_now)
        // Settings can't change mid-session.
        settingsButton.visibility = if (active) View.GONE else View.VISIBLE
        showListening(active, status == Status.CALIBRATING)

        errorText.text = state.error
        errorText.visibility = if (state.error == null) View.GONE else View.VISIBLE

        val empty = when (status) {
            Status.CALIBRATING -> R.string.calibrate_prompt
            Status.LISTENING -> if (state.matchingSavedVoice) R.string.matching_voice else R.string.listening_ellipsis
            else -> R.string.tap_start
        }
        transcript.render(state.turns, state.liveText, empty)

        if (state.suggestions !== shownSuggestions) {
            shownSuggestions = state.suggestions
            cards[0].show(state.suggestions?.agree)
            cards[1].show(state.suggestions?.disagree)
            cards[2].show(state.suggestions?.neutral)
        }
        hint.visibility = if (state.loading || state.suggestions == null) View.VISIBLE else View.GONE
        hint.setText(if (state.loading) R.string.thinking else R.string.hint_waiting)
    }

    override fun onCardsArrived(timing: SuggestionEngine.Timing) {
        startStop.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        // Log once the new cards have been laid out (Latency target: under 1.5 s).
        startStop.post {
            val total = System.currentTimeMillis() - timing.endedAt
            val source = if (timing.eager) "eager" else "fresh"
            Log.d("latency", "end of turn → cards $total ms ($source, model ${timing.serverMs ?: "?"} ms)")
        }
    }

    /** Always-visible status: a pulsing red dot while the mic is on (spec requirement). */
    private fun showListening(listening: Boolean, calibrating: Boolean) {
        statusText.setText(
            when {
                calibrating -> R.string.calibrating
                listening -> R.string.listening
                else -> R.string.not_listening
            },
        )
        statusText.setTextColor(getColor(if (listening) R.color.text else R.color.text_muted))
        statusDot.backgroundTintList = ColorStateList.valueOf(getColor(if (listening) R.color.disagree else R.color.border))
        if (listening == pulsing) return
        pulsing = listening
        pulse?.cancel()
        statusDot.alpha = 1f
        if (listening) {
            pulse = ObjectAnimator.ofFloat(statusDot, View.ALPHA, 1f, 0.25f).apply {
                duration = 700
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }
    }

    /** targetSdk 35+ draws edge to edge, so pad the content clear of the system bars. */
    private fun applySystemBarInsets(root: LinearLayout) {
        val base = listOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(base[0] + bars.left, base[1] + bars.top, base[2] + bars.right, base[3] + bars.bottom)
            insets
        }
    }

    private companion object {
        const val REQUEST_MIC = 1

        /** Dev-only sample turns. Each one goes through the real /suggest call. */
        val MOCK_TURNS = listOf(
            Turn(Speaker.OTHER, "I'd also like payments added before Friday's demo."),
            Turn(Speaker.OTHER, "We need the final report by the end of the week."),
            Turn(Speaker.OTHER, "I think we should hire a contractor instead of training someone internally."),
        )
    }
}
