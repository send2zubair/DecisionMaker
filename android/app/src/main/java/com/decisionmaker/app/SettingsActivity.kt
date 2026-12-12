package com.decisionmaker.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.app.AlertDialog
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import java.io.ByteArrayOutputStream

/**
 * Settings: record the voice script to build a voice profile, or delete it.
 * The recording lives in memory only and is discarded once the profile is computed.
 */
class SettingsActivity : Activity() {

    private lateinit var store: VoiceProfileStore
    private lateinit var status: TextView
    private lateinit var recordButton: TextView
    private lateinit var deleteButton: View
    private val main = Handler(Looper.getMainLooper())

    private var mic: MicStreamer? = null
    private var buffer: ByteArrayOutputStream? = null
    private var startedAt = 0L
    private val tick = object : Runnable {
        override fun run() {
            val seconds = elapsedSeconds()
            status.text = getString(R.string.voice_recording, seconds)
            if (seconds >= MAX_SECONDS) finishRecording() else main.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        store = VoiceProfileStore(this)
        val content = findViewById<View>(R.id.content)
        val base = content.paddingTop
        content.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(view.paddingLeft, base + bars.top, view.paddingRight, base + bars.bottom)
            insets
        }
        status = findViewById(R.id.voiceStatus)
        recordButton = findViewById<TextView>(R.id.recordButton).apply { setOnClickListener { toggleRecording(it) } }
        deleteButton = findViewById<View>(R.id.deleteButton).apply {
            setOnClickListener {
                store.delete()
                showIdle(getString(R.string.voice_deleted))
            }
        }
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }
        showIdle(null)
        setUpPreferences()
    }

    /** Language, default tone and saved transcripts. */
    private fun setUpPreferences() {
        val prefs = AppPrefs(this)
        radioGroup(
            R.id.languageGroup,
            listOf(Language.ENGLISH to R.string.language_english, Language.MULTILINGUAL to R.string.language_multi),
            prefs.language,
        ) { prefs.language = it }
        radioGroup(
            R.id.toneGroup,
            listOf(null to R.string.tone_none, Tone.POLITE to R.string.tone_polite, Tone.FIRM to R.string.tone_firm,
                Tone.BRIEF to R.string.tone_brief, Tone.WARM to R.string.tone_warm),
            prefs.defaultTone,
        ) { prefs.defaultTone = it }

        val transcripts = TranscriptStore(this)
        val status = findViewById<TextView>(R.id.transcriptsStatus)
        val delete = findViewById<View>(R.id.transcriptsDelete)
        fun refresh() {
            val count = transcripts.count()
            status.text = getString(R.string.transcripts_count, count)
            delete.visibility = if (count > 0) View.VISIBLE else View.GONE
        }
        delete.setOnClickListener {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage(R.string.transcripts_delete_confirm)
                .setPositiveButton(R.string.transcripts_delete) { _, _ ->
                    transcripts.deleteAll()
                    refresh()
                    status.setText(R.string.transcripts_deleted)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        refresh()
    }

    private fun <T> radioGroup(groupId: Int, options: List<Pair<T, Int>>, current: T, onPick: (T) -> Unit) {
        val group = findViewById<RadioGroup>(groupId)
        options.forEach { (value, label) ->
            group.addView(RadioButton(this).apply {
                id = View.generateViewId()
                setText(label)
                setTextColor(getColor(R.color.text))
                textSize = 17f
                buttonTintList = ColorStateList.valueOf(getColor(R.color.agree))
                isChecked = value == current
                setOnClickListener { onPick(value) }
            })
        }
    }

    override fun onPause() {
        // Never keep recording in the background; a partial take is discarded.
        cancelRecording()
        super.onPause()
    }

    private fun toggleRecording(button: View) {
        button.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (mic != null) {
            finishRecording()
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startRecording()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startRecording() else status.setText(R.string.mic_needed)
    }

    private fun startRecording() {
        val out = ByteArrayOutputStream(BYTES_PER_SECOND * MAX_SECONDS)
        val streamer = MicStreamer { pcm, length -> synchronized(out) { out.write(pcm, 0, length) } }
        if (!streamer.start()) {
            status.text = getString(R.string.mic_needed)
            return
        }
        buffer = out
        mic = streamer
        startedAt = System.currentTimeMillis()
        recordButton.setText(R.string.voice_stop)
        recordButton.backgroundTintList = ColorStateList.valueOf(getColor(R.color.disagree))
        deleteButton.visibility = View.GONE
        main.post(tick)
    }

    private fun finishRecording() {
        val out = buffer ?: return
        stopMic()
        val bytes = synchronized(out) { out.toByteArray() }
        val pcm = ShortArray(bytes.size / 2) { ((bytes[2 * it + 1].toInt() shl 8) or (bytes[2 * it].toInt() and 0xFF)).toShort() }
        val profile = VoiceProfile.fromRecording(pcm)
        if (profile == null || profile.speechSeconds < MIN_SPEECH_SECONDS) {
            showIdle(getString(R.string.voice_too_short, MIN_SPEECH_SECONDS.toInt()))
            return
        }
        store.save(profile)
        showIdle(null)
    }

    private fun cancelRecording() {
        if (mic == null) return
        stopMic()
        showIdle(null)
    }

    private fun stopMic() {
        main.removeCallbacks(tick)
        mic?.stop()
        mic = null
        buffer = null
    }

    private fun showIdle(message: String?) {
        val saved = store.load()
        status.text = message ?: if (saved != null) {
            getString(R.string.voice_saved, saved.speechSeconds.toInt())
        } else {
            getString(R.string.voice_none)
        }
        recordButton.setText(if (saved != null) R.string.voice_rerecord else R.string.voice_record)
        recordButton.backgroundTintList = ColorStateList.valueOf(getColor(R.color.agree))
        deleteButton.visibility = if (saved != null) View.VISIBLE else View.GONE
    }

    private fun elapsedSeconds() = ((System.currentTimeMillis() - startedAt) / 1000).toInt()

    private companion object {
        const val REQUEST_MIC = 2
        const val BYTES_PER_SECOND = FluxClient.SAMPLE_RATE * 2
        const val MAX_SECONDS = 25
        const val MIN_SPEECH_SECONDS = 5.0
    }
}
