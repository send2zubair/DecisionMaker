package com.decisionmaker.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.TextView

/** One colour-coded reply card (from view_card.xml). Tapping copies its text. */
class SuggestionCard(private val root: View, labelRes: Int, accentColor: Int, surfaceColor: Int) {

    private val label: TextView = root.findViewById(R.id.label)
    private val text: TextView = root.findViewById(R.id.text)
    private val copied: View = root.findViewById(R.id.copied)
    private val context: Context = root.context
    private var current: String? = null
    private val hideCopied = Runnable { copied.visibility = View.GONE }

    init {
        label.setText(labelRes)
        label.setTextColor(context.getColor(accentColor))
        root.findViewById<View>(R.id.accent).setBackgroundColor(context.getColor(accentColor))
        root.backgroundTintList = ColorStateList.valueOf(context.getColor(surfaceColor))
        root.clipToOutline = true
        root.setOnClickListener { copyText() }
        show(null)
    }

    fun show(value: String?) {
        current = value
        text.text = value ?: "…"
        text.setTextColor(context.getColor(if (value == null) R.color.text_muted else R.color.text))
        root.isEnabled = value != null
        root.removeCallbacks(hideCopied)
        copied.visibility = View.GONE
        root.contentDescription = "${label.text}: ${value ?: "no suggestion yet"}. Tap to copy."
    }

    private fun copyText() {
        val value = current ?: return
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("reply", value))
        root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        copied.visibility = View.VISIBLE
        root.removeCallbacks(hideCopied)
        root.postDelayed(hideCopied, COPIED_MS)
    }

    private companion object {
        const val COPIED_MS = 1500L
    }
}
