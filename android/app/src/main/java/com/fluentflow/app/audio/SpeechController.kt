package com.fluentflow.app.audio

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class SpeechController(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onAmplitude: (Float) -> Unit,
    private val onState: (Boolean) -> Unit,
    private val onError: (String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var sessionActive = false
    private val sessionSeq = AtomicInteger(0)
    private var activeSessionId = -1
    private var offlinePreferred = false
    private var pauseTimeoutMs = 5_000L // 0 = manual stop only
    private var speechLanguageTag = "auto"
    private var biasWords: List<String> = emptyList()
    private var lastConfirmedSpeechMs = 0L
    private val accumulated = StringBuilder()
    private var currentPartial = ""

    private val restartRunnable = Runnable {
        if (sessionActive && activeSessionId == sessionSeq.get()) {
            beginSegment(activeSessionId)
        }
    }

    private val timeoutRunnable = Runnable {
        if (sessionActive && activeSessionId == sessionSeq.get()) {
            finishSession(activeSessionId)
        }
    }

    fun start(
        offlinePreferred: Boolean,
        pauseSeconds: Int = 5,
        languageTag: String = "auto",
        customTerms: List<String> = emptyList()
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("No speech recognition service available on this device.")
            return
        }
        cancelInternal()
        val id = sessionSeq.incrementAndGet()
        this.activeSessionId = id
        this.offlinePreferred = offlinePreferred
        this.pauseTimeoutMs = if (pauseSeconds <= 0) 0L else pauseSeconds * 1_000L
        this.speechLanguageTag = languageTag.trim()
        this.biasWords = customTerms
            .map { it.trim() }
            .filter { it.length in 2..40 }
            .distinct()
            .take(50)
        this.accumulated.clear()
        this.currentPartial = ""
        this.lastConfirmedSpeechMs = System.currentTimeMillis()
        this.sessionActive = true
        onState(true)
        armPauseTimer()
        beginSegment(id)
    }

    fun stop() {
        if (!sessionActive) return
        finishSession(activeSessionId)
    }

    private fun finishSession(id: Int) {
        if (!sessionActive || id != activeSessionId) return
        val combined = buildCombined(currentPartial)
        cancelInternal()
        if (combined.isNotBlank()) {
            onFinal(combined)
        } else {
            onError("No speech detected.")
        }
    }

    private fun cancelInternal() {
        sessionActive = false
        sessionSeq.incrementAndGet()
        activeSessionId = -1
        handler.removeCallbacks(restartRunnable)
        handler.removeCallbacks(timeoutRunnable)
        destroyRecognizer()
        currentPartial = ""
        onAmplitude(0f)
        onState(false)
    }

    private fun armPauseTimer() {
        handler.removeCallbacks(timeoutRunnable)
        if (pauseTimeoutMs > 0L && sessionActive) {
            handler.postDelayed(timeoutRunnable, pauseTimeoutMs)
        }
    }

    private fun destroyRecognizer() {
        recognizer?.run {
            runCatching { setRecognitionListener(null) }
            runCatching { stopListening() }
            runCatching { cancel() }
            runCatching { destroy() }
        }
        recognizer = null
    }

    private fun mergeWithoutOverlap(base: String, addition: String): String {
        val b = base.trim()
        val a = addition.trim()
        if (b.isEmpty()) return a
        if (a.isEmpty()) return b

        val bWords = b.split(Regex("\\s+"))
        val aWords = a.split(Regex("\\s+"))
        val maxOverlap = minOf(4, bWords.size, aWords.size)
        for (k in maxOverlap downTo 1) {
            val suffix = bWords.takeLast(k).map { it.lowercase() }
            val prefix = aWords.take(k).map { it.lowercase() }
            if (suffix == prefix) {
                val tail = aWords.drop(k).joinToString(" ")
                return if (tail.isEmpty()) b else "$b $tail"
            }
        }
        return "$b $a"
    }

    private fun buildCombined(tail: String): String {
        return mergeWithoutOverlap(accumulated.toString(), tail)
    }

    private fun commitText(segment: String) {
        val merged = mergeWithoutOverlap(accumulated.toString(), segment)
        accumulated.clear()
        accumulated.append(merged)
    }

    private fun commitPartial() {
        val tail = currentPartial.trim()
        if (tail.isNotEmpty()) {
            commitText(tail)
            currentPartial = ""
        }
    }

    private fun scheduleNextSegment(id: Int) {
        if (!sessionActive || id != activeSessionId) return
        val elapsed = System.currentTimeMillis() - lastConfirmedSpeechMs
        if (pauseTimeoutMs > 0L && elapsed >= pauseTimeoutMs) {
            finishSession(id)
            return
        }
        handler.removeCallbacks(restartRunnable)
        handler.postDelayed(restartRunnable, 120L)
    }

    /**
     * Picks the best hypothesis using confidence score + custom dictionary hit bonus.
     */
    private fun pickBestResult(results: Bundle?): String {
        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return ""
        if (matches.isEmpty()) return ""
        val scores = results.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
        var bestIdx = 0
        var bestTotal = Float.NEGATIVE_INFINITY
        for (i in matches.indices) {
            val candidate = matches[i].orEmpty().trim()
            if (candidate.isEmpty()) continue
            val baseScore = if (scores != null && i < scores.size && scores[i] >= 0f) {
                scores[i]
            } else {
                // Slightly prefer higher-ranked results when recognizer omits scores.
                0.7f - (i * 0.05f)
            }
            val lower = candidate.lowercase()
            val vocabBonus = if (biasWords.isNotEmpty()) {
                val hits = biasWords.count { term -> lower.contains(term.lowercase()) }
                hits * 0.08f
            } else 0f
            val total = baseScore + vocabBonus
            if (total > bestTotal) {
                bestTotal = total
                bestIdx = i
            }
        }
        return matches[bestIdx].orEmpty().trim()
    }

    private fun beginSegment(id: Int) {
        if (!sessionActive || id != activeSessionId) return
        destroyRecognizer()
        val engine = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = engine
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (sessionActive && id == activeSessionId) onState(true)
            }

            override fun onBeginningOfSpeech() {
                if (!sessionActive || id != activeSessionId) return
                onState(true)
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!sessionActive || id != activeSessionId) return
                // Pure visual meter ONLY — never resets pause timer.
                val norm = ((rmsdB + 2f) / 10f).coerceIn(0f, 1f)
                onAmplitude(norm)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (!sessionActive || id != activeSessionId) return
                onAmplitude(0.12f)
            }

            override fun onError(error: Int) {
                if (!sessionActive || id != activeSessionId) return
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        commitPartial()
                        scheduleNextSegment(id)
                    }
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        if (offlinePreferred) {
                            offlinePreferred = false
                            scheduleNextSegment(id)
                        } else {
                            val combined = buildCombined(currentPartial)
                            cancelInternal()
                            if (combined.isNotBlank()) onFinal(combined)
                            onError("Speech network error")
                        }
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        cancelInternal()
                        onError("Microphone permission needed")
                    }
                    else -> {
                        val combined = buildCombined(currentPartial)
                        cancelInternal()
                        if (combined.isNotBlank()) onFinal(combined)
                        else onError("Speech service stopped ($error)")
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                if (!sessionActive || id != activeSessionId) return
                val text = pickBestResult(results)
                if (text.isNotBlank()) {
                    commitText(text)
                    currentPartial = ""
                    lastConfirmedSpeechMs = System.currentTimeMillis()
                    armPauseTimer()
                    onPartial(accumulated.toString())
                }
                scheduleNextSegment(id)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!sessionActive || id != activeSessionId) return
                val text = pickBestResult(partialResults)
                if (text.isNotBlank()) {
                    currentPartial = text
                    lastConfirmedSpeechMs = System.currentTimeMillis()
                    armPauseTimer()
                    onPartial(buildCombined(text))
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val langTag = speechLanguageTag.trim()
        val autoDetectAccent = langTag.equals("auto", ignoreCase = true)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CONFIDENCE_SCORES, true)
            if (autoDetectAccent) {
                if (Build.VERSION.SDK_INT >= 34) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                        arrayListOf("en-IN", "en-US", "en-GB", "en-AU", "en-PH", "en-NG")
                    )
                }
            } else {
                val lang = langTag.ifBlank { Locale.getDefault().toLanguageTag() }
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
            }
            // Feed custom dictionary terms directly into Android 13+ speech recognizer for better accent/word accuracy.
            if (Build.VERSION.SDK_INT >= 33 && biasWords.isNotEmpty()) {
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_BIASING_STRINGS,
                    ArrayList(biasWords)
                )
            }
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offlinePreferred)
            // Longer silence windows stop fast speech from getting chopped mid-sentence.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2_500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
        }
        runCatching { engine.startListening(intent) }.onFailure {
            cancelInternal()
            onError(it.message ?: "Unable to start microphone")
        }
    }
}
