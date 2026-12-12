package com.decisionmaker.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

/**
 * Reads 16 kHz mono 16-bit PCM from the mic on its own thread and hands each chunk on.
 * Audio is never written anywhere: each buffer is sent and then reused.
 */
class MicStreamer(private val onChunk: (ByteArray, Int) -> Unit) {

    @Volatile private var running = false
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    /** Returns false if the mic could not be opened. Caller must hold RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(FluxClient.SAMPLE_RATE, CHANNEL, ENCODING)
        if (minBuffer <= 0) return false
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            FluxClient.SAMPLE_RATE,
            CHANNEL,
            ENCODING,
            maxOf(minBuffer, CHUNK_BYTES * 4),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }
        record = recorder
        running = true
        recorder.startRecording()
        thread = Thread({ readLoop(recorder) }, "mic").apply { start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        record?.run {
            runCatching { stop() }
            release()
        }
        record = null
    }

    private fun readLoop(recorder: AudioRecord) {
        val buffer = ByteArray(CHUNK_BYTES)
        while (running) {
            val read = recorder.read(buffer, 0, buffer.size)
            if (read > 0) {
                onChunk(buffer, read)
            } else if (read < 0) {
                Log.w("mic", "AudioRecord.read error $read")
                break
            }
        }
    }

    private companion object {
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        /** 80 ms of audio, the chunk size Flux works best with. */
        const val CHUNK_BYTES = FluxClient.SAMPLE_RATE / 1000 * 80 * 2
    }
}
