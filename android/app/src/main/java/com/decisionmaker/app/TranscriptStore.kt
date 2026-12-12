package com.decisionmaker.app

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Transcripts the user chose to save at Stop. Plain text in app-private storage on this
 * phone only: never backed up (allowBackup=false) and never uploaded.
 */
class TranscriptStore(private val context: Context) {

    private val dir by lazy { File(context.filesDir, "transcripts").apply { mkdirs() } }

    fun save(turns: List<Turn>, startedAt: Long): File {
        val date = Date(startedAt)
        val name = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(date) + ".txt"
        val header = "DecisionMaker conversation, " +
            SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(date)
        val body = turns.joinToString("\n") { "${if (it.speaker == Speaker.ME) "You" else "Them"}: ${it.text}" }
        return File(dir, name).apply { writeText("$header\n\n$body\n") }
    }

    fun count(): Int = dir.listFiles()?.size ?: 0

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }
}
