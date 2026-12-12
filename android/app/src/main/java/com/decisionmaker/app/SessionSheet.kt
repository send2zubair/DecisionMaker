package com.decisionmaker.app

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Dialogs shown before a session: the one-time consent reminder and the goal / tone sheet.
 * The goal is kept in memory only, so it is prefilled again for the next session in the
 * same app run but never saved.
 */
class SessionSheet(private val activity: Activity, private val prefs: AppPrefs) {

    private var lastContext: SessionContext? = null

    /** Shows the consent reminder once ever, then the sheet; [onStart] gets the choices. */
    fun show(onStart: (SessionContext) -> Unit) {
        if (prefs.consentSeen) {
            showSheet(onStart)
            return
        }
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.consent_title)
            .setMessage(R.string.consent_message)
            .setPositiveButton(R.string.consent_ok) { _, _ ->
                prefs.consentSeen = true
                showSheet(onStart)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showSheet(onStart: (SessionContext) -> Unit) {
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_session, null)
        // Same choices as last time in this app run, else the default tone from Settings.
        val previous = lastContext ?: SessionContext(tone = prefs.defaultTone)
        val goal = view.findViewById<EditText>(R.id.goalInput).apply { setText(previous.goal.orEmpty()) }
        var tone = previous.tone
        val chips = view.findViewById<LinearLayout>(R.id.toneChips)
        val chipViews = Tone.entries.associateWith { option ->
            TextView(activity, null, 0, R.style.SecondaryButton).apply {
                text = activity.getString(TONE_LABELS.getValue(option))
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) }
                setPadding(0, 0, 0, 0)
                chips.addView(this)
            }
        }
        fun refreshChips() = chipViews.forEach { (option, chip) ->
            val selected = option == tone
            chip.isSelected = selected
            chip.backgroundTintList = if (selected) ColorStateList.valueOf(activity.getColor(R.color.neutral_surface)) else null
            chip.setTextColor(activity.getColor(if (selected) R.color.text else R.color.text_muted))
            chip.contentDescription = chip.text.toString() + if (selected) ", selected" else ""
        }
        chipViews.forEach { (option, chip) ->
            // Tapping the selected tone again clears it (tone is optional).
            chip.setOnClickListener {
                tone = if (tone == option) null else option
                refreshChips()
            }
        }
        refreshChips()

        val dialog = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_NoActionBar)
            .setView(view)
            .create()
        view.findViewById<View>(R.id.sheetStart).setOnClickListener {
            lastContext = SessionContext(goal.text.toString().trim().ifEmpty { null }, tone)
            dialog.dismiss()
            onStart(lastContext!!)
        }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    private companion object {
        val TONE_LABELS = mapOf(
            Tone.POLITE to R.string.tone_polite,
            Tone.FIRM to R.string.tone_firm,
            Tone.BRIEF to R.string.tone_brief,
            Tone.WARM to R.string.tone_warm,
        )
    }
}
