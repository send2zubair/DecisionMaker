package com.decisionmaker.app

/**
 * The last [SECONDS] of live mic audio, in memory only, so each speaker's voice can be
 * compared with the saved profile. Overwritten continuously; never written to disk.
 * Written from the mic thread, read from the main thread.
 */
class AudioRing {

    private val samples = ShortArray(FluxClient.SAMPLE_RATE * SECONDS)
    /** Total samples written since the session started (time 0, same clock as Flux). */
    private var written = 0L

    @Synchronized
    fun write(pcm: ByteArray, length: Int) {
        var i = 0
        while (i + 1 < length) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort()
            samples[(written % samples.size).toInt()] = sample
            written++
            i += 2
        }
    }

    /** Audio between [start] and [end] seconds, or null if it has already been overwritten. */
    @Synchronized
    fun read(start: Double, end: Double): ShortArray? {
        val from = (start * FluxClient.SAMPLE_RATE).toLong().coerceAtLeast(0)
        val to = minOf((end * FluxClient.SAMPLE_RATE).toLong(), written)
        if (to <= from || from < written - samples.size) return null
        return ShortArray((to - from).toInt()) { samples[((from + it) % samples.size).toInt()] }
    }

    @Synchronized
    fun clear() {
        written = 0
    }

    private companion object {
        const val SECONDS = 60
    }
}
