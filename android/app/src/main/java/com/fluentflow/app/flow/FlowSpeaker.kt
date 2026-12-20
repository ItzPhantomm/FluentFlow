package com.fluentflow.app.flow

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Lightweight Android TTS wrapper for Flow's optional spoken replies.
 * Muted by default unless enabled in Flow Settings.
 */
class FlowSpeaker(context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = (status == TextToSpeech.SUCCESS)
            if (ready) {
                runCatching { tts?.language = Locale.getDefault() }
                runCatching { tts?.setSpeechRate(1.06f) }
            }
        }
    }

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        if (!ready || text.isBlank()) {
            onDone?.invoke()
            return
        }
        val uttId = "flow_${System.currentTimeMillis()}"
        if (onDone != null) {
            tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == uttId) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post { onDone() }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == uttId) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post { onDone() }
                    }
                }
            })
        }
        runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)
        }.onFailure { onDone?.invoke() }
    }

    fun stop() {
        runCatching { tts?.stop() }
    }

    fun release() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }
}
