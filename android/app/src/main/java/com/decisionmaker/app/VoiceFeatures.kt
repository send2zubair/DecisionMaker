package com.decisionmaker.app

import android.util.Log
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Accumulates simple voice features from 16 kHz PCM16 speech: the average of 12 MFCCs
 * (vocal tract "timbre") and the average log pitch. Plain DSP, no model or library.
 * Silent frames are skipped. Not thread-safe; use from one thread.
 */
class VoiceFeatures {

    private val mfccSum = DoubleArray(NUM_MFCC)
    private var pitchSum = 0.0
    private var pitchFrames = 0

    /** Speech frames seen so far (each is 16 ms of audio). */
    var frames = 0
        private set

    fun add(pcm: ShortArray) {
        val frameRms = DoubleArray(maxOf(0, (pcm.size - FRAME) / HOP + 1)) { rms(pcm, it * HOP) }
        if (frameRms.isEmpty()) return
        // Speech = clearly above the quiet floor, but continuous speech has little silence,
        // so also cap the threshold relative to the loud frames.
        val p20 = percentile(frameRms, 0.2)
        val p90 = percentile(frameRms, 0.9)
        val threshold = maxOf(MIN_SPEECH_RMS, minOf(p20 * 3, p90 * 0.3))
        val before = frames
        val pitchBefore = pitchFrames
        for (i in frameRms.indices) {
            if (frameRms[i] < threshold) continue
            val offset = i * HOP
            addMfcc(pcm, offset)
            pitchOf(pcm, offset)?.let {
                pitchSum += log2(it)
                pitchFrames++
            }
            frames++
        }
        if (BuildConfig.DEBUG) {
            Log.d("voice", "rms p20 ${p20.toInt()} p90 ${p90.toInt()} threshold ${threshold.toInt()}: " +
                "${frames - before}/${frameRms.size} speech frames, ${pitchFrames - pitchBefore} voiced")
        }
    }

    /** The averaged features, or null if there is too little voiced speech. */
    fun profile(selfDistance: Double = 0.0): VoiceProfile? {
        if (frames == 0 || pitchFrames < MIN_PITCH_FRAMES) return null
        return VoiceProfile(
            mfcc = DoubleArray(NUM_MFCC) { mfccSum[it] / frames },
            log2Pitch = pitchSum / pitchFrames,
            speechSeconds = frames * HOP / SAMPLE_RATE.toDouble(),
            selfDistance = selfDistance,
        )
    }

    private fun addMfcc(pcm: ShortArray, offset: Int) {
        val re = DoubleArray(FRAME) { pcm[offset + it] * WINDOW[it] }
        val im = DoubleArray(FRAME)
        fft(re, im)
        val logMel = DoubleArray(NUM_MEL) { band ->
            var energy = 0.0
            val weights = MEL_FILTERS[band]
            for (bin in weights.indices) {
                val w = weights[bin]
                if (w > 0) energy += w * (re[bin] * re[bin] + im[bin] * im[bin])
            }
            ln(energy + 1e-9)
        }
        // DCT-II; skip c0 (loudness) so distance from the mic matters less.
        for (k in 1..NUM_MFCC) {
            var sum = 0.0
            for (n in 0 until NUM_MEL) sum += logMel[n] * cos(PI * k * (n + 0.5) / NUM_MEL)
            mfccSum[k - 1] += sum
        }
    }

    /** Autocorrelation pitch for one frame, or null if it isn't clearly voiced. */
    private fun pitchOf(pcm: ShortArray, offset: Int): Double? {
        var energy = 0.0
        for (i in 0 until FRAME) energy += pcm[offset + i].toDouble() * pcm[offset + i]
        if (energy <= 0) return null
        var bestLag = 0
        var best = 0.0
        for (lag in MIN_LAG..MAX_LAG) {
            var sum = 0.0
            for (i in 0 until FRAME - lag) sum += pcm[offset + i].toDouble() * pcm[offset + i + lag]
            if (sum > best) {
                best = sum
                bestLag = lag
            }
        }
        return if (bestLag > 0 && best / energy > VOICING) SAMPLE_RATE.toDouble() / bestLag else null
    }

    private fun rms(pcm: ShortArray, offset: Int): Double {
        var sum = 0.0
        for (i in 0 until FRAME) sum += pcm[offset + i].toDouble() * pcm[offset + i]
        return sqrt(sum / FRAME)
    }

    private fun percentile(values: DoubleArray, p: Double): Double =
        values.sorted()[((values.size - 1) * p).toInt()]

    companion object {
        private const val SAMPLE_RATE = FluxClient.SAMPLE_RATE
        private const val FRAME = 512
        private const val HOP = 256
        private const val NUM_MEL = 26
        const val NUM_MFCC = 12
        private const val MIN_SPEECH_RMS = 60.0
        private const val MIN_PITCH_FRAMES = 20
        private const val VOICING = 0.45
        private const val MIN_LAG = SAMPLE_RATE / 400 // 400 Hz
        private const val MAX_LAG = SAMPLE_RATE / 70 // 70 Hz

        /** Speech frames per second of speech. */
        const val FRAMES_PER_SECOND = SAMPLE_RATE / HOP.toDouble()

        private val WINDOW = DoubleArray(FRAME) { 0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1)) }

        private val MEL_FILTERS: Array<DoubleArray> = run {
            fun mel(hz: Double) = 2595 * kotlin.math.log10(1 + hz / 700)
            fun hz(mel: Double) = 700 * (Math.pow(10.0, mel / 2595) - 1)
            val bins = FRAME / 2 + 1
            val points = DoubleArray(NUM_MEL + 2) { hz(mel(80.0) + it * (mel(7600.0) - mel(80.0)) / (NUM_MEL + 1)) }
            val binOf = points.map { it * FRAME / SAMPLE_RATE }
            Array(NUM_MEL) { m ->
                DoubleArray(bins) { b ->
                    val (lo, mid, hi) = Triple(binOf[m], binOf[m + 1], binOf[m + 2])
                    when {
                        b < lo || b > hi -> 0.0
                        b <= mid -> (b - lo) / (mid - lo)
                        else -> (hi - b) / (hi - mid)
                    }
                }
            }
        }

        /** In-place radix-2 complex FFT. */
        private fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    re[i] = re[j].also { re[j] = re[i] }
                    im[i] = im[j].also { im[j] = im[i] }
                }
            }
            var len = 2
            while (len <= n) {
                val angle = -2 * PI / len
                for (start in 0 until n step len) {
                    for (k in 0 until len / 2) {
                        val wr = cos(angle * k)
                        val wi = sin(angle * k)
                        val a = start + k
                        val b = a + len / 2
                        val tr = re[b] * wr - im[b] * wi
                        val ti = re[b] * wi + im[b] * wr
                        re[b] = re[a] - tr
                        im[b] = im[a] - ti
                        re[a] += tr
                        im[a] += ti
                    }
                }
                len = len shl 1
            }
        }
    }
}
