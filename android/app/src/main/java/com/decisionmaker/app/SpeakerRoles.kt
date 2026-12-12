package com.decisionmaker.app

import android.util.Log

/**
 * Which diarizer voice is "me". Ids come from Nova-3 and reset on every reconnect, so voice
 * features are kept per id: after a reconnect, "me" is matched again using the user's
 * in-session voice (or the saved profile).
 */
class SpeakerRoles(private val ring: AudioRing) {

    private val roles = HashMap<Int, Speaker>()
    private val voices = HashMap<Int, VoiceFeatures>()
    private var saved: VoiceProfile? = null
    /** The profile being matched right now; null once "me" is known (or there is nothing to match). */
    private var matching: VoiceProfile? = null

    val isMatching: Boolean get() = matching != null

    fun reset(savedProfile: VoiceProfile?) {
        roles.clear()
        voices.clear()
        saved = savedProfile
        matching = savedProfile
    }

    fun roleOf(id: Int?): Speaker = id?.let { roles[it] } ?: Speaker.OTHER

    /** Calibration or a tap decided this; stop automatic matching. */
    fun set(id: Int, speaker: Speaker) {
        roles[id] = speaker
        matching = null
    }

    /**
     * Adds a turn's audio (session seconds) to that voice. Returns the id newly matched as
     * "me", if this turn settled it.
     */
    fun learn(id: Int, start: Double, end: Double): Int? {
        val audio = ring.read(start, end) ?: return null
        voices.getOrPut(id) { VoiceFeatures() }.add(audio)
        return match()
    }

    /** New Nova-3 connection: old ids mean nothing now. Match again from the user's voice. */
    fun newEpoch() {
        val meId = roles.entries.firstOrNull { it.value == Speaker.ME }?.key
        val heard = meId?.let { voices[it]?.profile(saved?.selfDistance ?: DEFAULT_SELF_DISTANCE) }
        roles.clear()
        voices.clear()
        matching = heard ?: saved
        Log.d(TAG, "new epoch: matching ${if (heard != null) "in-session voice" else if (saved != null) "saved profile" else "nothing"}")
    }

    /**
     * "Me" is the voice clearly closest to the profile once two voices are heard, or a lone
     * voice about as close as the recording is to itself.
     */
    private fun match(): Int? {
        val profile = matching ?: return null
        val distances = voices.mapNotNull { (id, features) ->
            if (features.frames < MIN_MATCH_FRAMES) return@mapNotNull null
            features.profile()?.let { id to it.distanceTo(profile) }
        }.sortedBy { it.second }
        if (distances.isEmpty()) return null
        Log.d(TAG, "profile distances " + distances.joinToString { (id, d) -> "$id=${"%.2f".format(d)}" } +
            " (self ${"%.2f".format(profile.selfDistance)})")

        val (bestId, best) = distances[0]
        val clearWinner = distances.size >= 2 && best < distances[1].second * MATCH_MARGIN
        val loneMatch = distances.size == 1 &&
            voices.getValue(bestId).frames >= MIN_LONE_FRAMES &&
            best < maxOf(profile.selfDistance * LONE_SELF_FACTOR, LONE_MIN_DISTANCE)
        if (!clearWinner && !loneMatch) return null

        set(bestId, Speaker.ME)
        Log.d(TAG, "voice matched: speaker $bestId is me")
        return bestId
    }

    private companion object {
        const val TAG = "speakers"
        val MIN_MATCH_FRAMES = (1.5 * VoiceFeatures.FRAMES_PER_SECOND).toInt()
        val MIN_LONE_FRAMES = (3 * VoiceFeatures.FRAMES_PER_SECOND).toInt()
        const val MATCH_MARGIN = 0.75
        // Live conversation sounds further from the read-aloud recording than the recording's
        // halves do from each other (seen: self 3.0, same voice live 9.0, other voices 11.8+).
        const val LONE_SELF_FACTOR = 3.5
        const val LONE_MIN_DISTANCE = 1.0
        const val DEFAULT_SELF_DISTANCE = 3.0
    }
}
