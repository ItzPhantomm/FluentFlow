package com.fluentflow.app.flow

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.json.JSONArray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight, zero-download, on-device speaker voiceprint extractor & matcher.
 * Computes a 16-dim normalized spectral-band + zero-crossing + envelope embedding
 * so users can enroll multiple samples across accents/tones and verify their voice in <2 ms.
 */
object VoiceprintMatcher {
    private const val SAMPLE_RATE = 16_000
    private const val EMBED_DIM = 16

    /** Records ~1.6s of audio and returns a normalized 16-dim voiceprint vector. */
    @SuppressLint("MissingPermission")
    fun recordSample(durationMs: Int = 1_600): Result<FloatArray> = runCatching {
        val totalSamples = (SAMPLE_RATE * durationMs) / 1000
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3_200)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            error("Unable to open microphone for voice enrollment.")
        }
        val pcm = ShortArray(totalSamples)
        var offset = 0
        try {
            recorder.startRecording()
            while (offset < totalSamples) {
                val read = recorder.read(pcm, offset, (totalSamples - offset).coerceAtMost(1_600))
                if (read > 0) offset += read
            }
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
        val rms = computeRms(pcm)
        if (rms < 0.012f) error("Voice sample too quiet — speak clearly and try again.")
        extractEmbedding(pcm)
    }

    /** Extracts a 16-dim normalized embedding using Goertzel-style frequency bands + ZCR + energy variance. */
    fun extractEmbedding(pcm: ShortArray): FloatArray {
        val vec = FloatArray(EMBED_DIM)
        val frameSize = 512
        val freqs = floatArrayOf(120f, 200f, 300f, 450f, 650f, 900f, 1250f, 1700f, 2300f, 3000f, 3800f, 4800f)
        var frameCount = 0
        var zcrSum = 0f
        var energySum = 0f
        var energySqSum = 0f
        var peakSum = 0f

        var pos = 0
        while (pos + frameSize <= pcm.size) {
            var frameEnergy = 0.0
            var frameZcr = 0
            var framePeak = 0f
            for (i in 0 until frameSize) {
                val s = pcm[pos + i] / 32768f
                frameEnergy += (s * s).toDouble()
                if (abs(s) > framePeak) framePeak = abs(s)
                if (i > 0 && ((pcm[pos + i] >= 0) != (pcm[pos + i - 1] >= 0))) frameZcr++
            }
            val frameRms = sqrt(frameEnergy / frameSize).toFloat()
            if (frameRms > 0.015f) {
                frameCount++
                zcrSum += frameZcr.toFloat() / frameSize
                energySum += frameRms
                energySqSum += frameRms * frameRms
                peakSum += framePeak
                for (b in freqs.indices) {
                    vec[b] += goertzelPower(pcm, pos, frameSize, freqs[b])
                }
            }
            pos += frameSize / 2
        }

        if (frameCount > 0) {
            for (b in freqs.indices) {
                vec[b] = ln(1.0f + (vec[b] / frameCount).coerceAtLeast(0f))
            }
            val meanE = energySum / frameCount
            val stdE = sqrt((energySqSum / frameCount - meanE * meanE).coerceAtLeast(0f))
            vec[12] = zcrSum / frameCount * 10f
            vec[13] = meanE * 5f
            vec[14] = stdE * 5f
            vec[15] = if (meanE > 0f) (peakSum / frameCount) / meanE else 0f
        }

        return l2Normalize(vec)
    }

    /** Returns (matched, maxSimilarity) against all enrolled multi-accent samples. */
    fun verify(candidate: FloatArray, enrolled: List<FloatArray>, threshold: Float): Pair<Boolean, Float> {
        if (enrolled.isEmpty()) return true to 1f
        var best = 0f
        for (sample in enrolled) {
            val sim = cosineSimilarity(candidate, sample)
            if (sim > best) best = sim
        }
        return (best >= threshold) to best
    }

    fun thresholdForStrictness(strictness: String): Float = when (strictness.lowercase()) {
        "strict" -> 0.88f
        "relaxed" -> 0.72f
        else -> 0.80f // balanced
    }

    fun encodeSamples(samples: List<FloatArray>): String {
        val outer = JSONArray()
        samples.forEach { vec ->
            val inner = JSONArray()
            vec.forEach { inner.put(it.toDouble()) }
            outer.put(inner)
        }
        return outer.toString()
    }

    fun decodeSamples(raw: String): List<FloatArray> = runCatching {
        val outer = JSONArray(raw)
        List(outer.length()) { i ->
            val inner = outer.getJSONArray(i)
            FloatArray(inner.length()) { j -> inner.getDouble(j).toFloat() }
        }
    }.getOrDefault(emptyList())

    private fun goertzelPower(pcm: ShortArray, start: Int, len: Int, targetHz: Float): Float {
        val k = ((0.5 + (len * targetHz / SAMPLE_RATE)).toInt()).toDouble()
        val omega = (2.0 * PI * k) / len
        val coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for (i in 0 until len) {
            val w = 0.54 - 0.46 * cos(2.0 * PI * i / (len - 1))
            val x = (pcm[start + i] / 32768.0) * w
            val s = x + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        return (sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2).toFloat().coerceAtLeast(0f)
    }

    private fun computeRms(pcm: ShortArray): Float {
        var sum = 0.0
        for (s in pcm) {
            val v = s / 32768.0
            sum += v * v
        }
        return sqrt(sum / pcm.size.coerceAtLeast(1)).toFloat()
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in 0 until n) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na * nb)
        return if (denom > 1e-6f) (dot / denom).coerceIn(0f, 1f) else 0f
    }

    private fun l2Normalize(v: FloatArray): FloatArray {
        var sum = 0f
        for (x in v) sum += x * x
        val norm = sqrt(sum)
        if (norm < 1e-6f) return v
        return FloatArray(v.size) { v[it] / norm }
    }
}
