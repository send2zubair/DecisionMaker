package com.decisionmaker.app

/**
 * Who spoke when, from Nova-3 diarization. Times are seconds since the first audio chunk,
 * the same clock Flux uses because both sockets get identical audio from the start.
 * Written from the Nova socket thread, read from the main thread.
 */
class SpeakerTimeline {

    data class Span(val start: Double, val end: Double, val speaker: Int)

    private val finals = ArrayList<Span>()
    private var interim: List<Span> = emptyList()
    private var heardUntil = Double.NEGATIVE_INFINITY

    @Synchronized
    fun onResult(spans: List<Span>, isFinal: Boolean, windowEnd: Double) {
        if (isFinal) {
            finals += spans
            interim = emptyList()
        } else {
            // Each interim result replaces the previous one for the same, still-open window.
            interim = spans
        }
        heardUntil = maxOf(heardUntil, windowEnd)
    }

    /** True once Nova has processed audio up to [time]. */
    @Synchronized
    fun covers(time: Double): Boolean = heardUntil >= time - COVER_SLACK_S

    /** The diarizer id that spoke most during [start, end], or null if nobody is known. */
    @Synchronized
    fun speakerFor(start: Double, end: Double): Int? {
        val talk = HashMap<Int, Double>()
        for (span in finals.asReversed()) {
            if (span.end < start) break
            addOverlap(talk, span, start, end)
        }
        interim.forEach { addOverlap(talk, it, start, end) }
        return talk.maxByOrNull { it.value }?.key
    }

    @Synchronized
    fun clear() {
        finals.clear()
        interim = emptyList()
        heardUntil = Double.NEGATIVE_INFINITY
    }

    private fun addOverlap(talk: HashMap<Int, Double>, span: Span, start: Double, end: Double) {
        val overlap = minOf(span.end, end) - maxOf(span.start, start)
        if (overlap > 0) talk[span.speaker] = (talk[span.speaker] ?: 0.0) + overlap
    }

    private companion object {
        const val COVER_SLACK_S = 0.05
    }
}
