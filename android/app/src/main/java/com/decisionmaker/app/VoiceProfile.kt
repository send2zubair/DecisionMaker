package com.decisionmaker.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The user's voice as a few numbers (average MFCCs and pitch), built from a recording in
 * Settings. No audio is kept: only this profile is saved.
 * [selfDistance] is the distance between the two halves of the recording, a yardstick for
 * how close "the same voice" is.
 */
class VoiceProfile(
    val mfcc: DoubleArray,
    val log2Pitch: Double,
    val speechSeconds: Double,
    val selfDistance: Double,
) {
    /** Bigger is more different. Pitch counts in octaves, weighted to match MFCC scale. */
    fun distanceTo(other: VoiceProfile): Double {
        var sum = 0.0
        for (i in mfcc.indices) sum += (mfcc[i] - other.mfcc[i]).let { it * it }
        return sqrt(sum / mfcc.size) + PITCH_WEIGHT * abs(log2Pitch - other.log2Pitch)
    }

    fun toJson(): String = JSONObject()
        .put("mfcc", JSONArray(mfcc.toList()))
        .put("log2Pitch", log2Pitch)
        .put("speechSeconds", speechSeconds)
        .put("selfDistance", selfDistance)
        .toString()

    companion object {
        private const val PITCH_WEIGHT = 8.0

        fun fromJson(text: String): VoiceProfile {
            val obj = JSONObject(text)
            val mfcc = obj.getJSONArray("mfcc")
            return VoiceProfile(
                mfcc = DoubleArray(mfcc.length()) { mfcc.getDouble(it) },
                log2Pitch = obj.getDouble("log2Pitch"),
                speechSeconds = obj.getDouble("speechSeconds"),
                selfDistance = obj.getDouble("selfDistance"),
            )
        }

        /** Builds a profile from a whole recording, or null if there's too little speech. */
        fun fromRecording(pcm: ShortArray): VoiceProfile? {
            val half = pcm.size / 2
            val first = VoiceFeatures().apply { add(pcm.copyOfRange(0, half)) }.profile()
            val second = VoiceFeatures().apply { add(pcm.copyOfRange(half, pcm.size)) }.profile()
            val self = if (first != null && second != null) first.distanceTo(second) else 0.0
            val whole = VoiceFeatures().apply { add(pcm) }
            return whole.profile(self)
        }
    }
}

/** Saves the profile in app-private no-backup storage. */
class VoiceProfileStore(private val context: Context) {

    // Lazy: Activities create this before their Context is ready.
    private val file by lazy { File(context.noBackupFilesDir, "voice_profile.json") }

    fun load(): VoiceProfile? = runCatching { VoiceProfile.fromJson(file.readText()) }.getOrNull()

    fun save(profile: VoiceProfile) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(profile.toJson())
        tmp.renameTo(file)
    }

    fun delete() {
        file.delete()
    }
}
