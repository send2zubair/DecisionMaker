package com.decisionmaker.app

import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Renders turns plus the in-progress line, keeping the newest line in view.
 * Tapping a turn calls [onTurnTap] with its index (to flip me / other).
 */
class TranscriptView(
    private val scroll: ScrollView,
    private val container: LinearLayout,
    private val onTurnTap: (Int) -> Unit,
) {
    private val context = container.context

    /** [emptyText]: what to show when nothing has been said yet. */
    fun render(turns: List<Turn>, liveText: String, emptyText: Int) {
        // Follow new lines only if the user hasn't scrolled up to read earlier ones.
        val atBottom = scroll.scrollY + scroll.height >= container.height - dp(FOLLOW_SLACK_DP)
        container.removeAllViews()
        if (turns.isEmpty() && liveText.isEmpty()) {
            container.addView(textView(context.getString(emptyText), 18f, R.color.text_muted).apply {
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setPadding(0, dp(24), 0, dp(24))
            })
            return
        }
        turns.forEachIndexed { index, turn ->
            val me = turn.speaker == Speaker.ME
            val label = context.getString(if (me) R.string.you else R.string.them)
            val row = addRow(
                label,
                if (me) R.color.speaker_me else R.color.speaker_other,
                turn.text,
                if (me) R.color.text_muted else R.color.text,
            )
            row.isClickable = true
            row.isFocusable = true
            row.contentDescription = "$label: ${turn.text}. ${context.getString(R.string.tap_to_flip)}"
            row.setOnClickListener { onTurnTap(index) }
        }
        if (liveText.isNotEmpty()) addRow("…", R.color.text_muted, liveText, R.color.text_muted)
        if (atBottom) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addRow(speaker: String, speakerColor: Int, text: String, textColor: Int): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (container.childCount > 0) setPadding(0, dp(12), 0, 0)
        }
        row.addView(textView(speaker, 14f, speakerColor).apply { setTypeface(typeface, Typeface.BOLD) })
        row.addView(textView(text, 18f, textColor).apply { setLineSpacing(0f, 1.2f) })
        container.addView(row)
        return row
    }

    private fun textView(value: String, sizeSp: Float, colorRes: Int) = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(context.getColor(colorRes))
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val FOLLOW_SLACK_DP = 48
    }
}
