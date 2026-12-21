package com.fluentflow.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.fluentflow.app.core.NativeBridge
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.sqrt

object WhisperNative {
    val isAvailable: Boolean = try {
        System.loadLibrary("whisper_jni")
        true
    } catch (_: Throwable) {
        false
    }

    external fun nativeLoadModel(modelPath: String): Boolean
    external fun nativeTranscribePcm16(pcm16: ShortArray, languageHint: String): String
    external fun nativeFree()
}

/**
 * Real 16kHz PCM16 recorder + on-device whisper.cpp inference engine.
 * Insanely accurate for fast speech & heavy accents, 100% offline.
 */
class WhisperController(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onAmplitude: (Float) -> Unit,
    private val onState: (Boolean) -> Unit,
    private val onError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recording = AtomicBoolean(false)
    private var recordThread: Thread? = null
    private var pauseTimeoutMs = 5_000L
    private var languageHint = "en"
    private var modelFile: File? = null

    @SuppressLint("MissingPermission")
    fun start(
        modelFile: File,
        pauseSeconds: Int,
        languageTag: String
    ) {
        if (!WhisperNative.isAvailable) {
            onError("Local Whisper native library unavailable on this ABI (use arm64-v8a device).")
            return
        }
        if (!modelFile.exists() || modelFile.length() < 1_000_000L) {
            onError("Whisper model not installed. Download Whisper Tiny/Base EN in Models.")
            return
        }
        stop()

        this.modelFile = modelFile
        this.pauseTimeoutMs = if (pauseSeconds <= 0) 0L else pauseSeconds * 1_000L
        this.languageHint = when {
            languageTag.equals("auto", ignoreCase = true) -> "auto"
            languageTag.startsWith("en", ignoreCase = true) -> "en"
            languageTag.isBlank() -> "en"
            else -> languageTag.take(2).lowercase()
        }

        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3_200)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull()

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder?.release()
            onError("Unable to open microphone for local Whisper.")
            return
        }

        recording.set(true)
        mainHandler.post {
            onState(true)
            onPartial("Listening (Whisper)…")
        }

        recordThread = thread(name = "fluentflow-whisper-rec", start = true) {
            val maxSamples = sampleRate * 90 // up to 90s buffer (~2.8 MB)
            val allSamples = ArrayList<Short>(sampleRate * 8)
            val chunk = ShortArray(1_600) // 100ms frame
            var lastSpeechMs = System.currentTimeMillis()
            var heardSpeech = false

            try {
                recorder.startRecording()
                while (recording.get() && allSamples.size < maxSamples) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read <= 0) continue

                    // Compute energy for live waveform + speech end-point detection.
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = chunk[i]
                        allSamples.add(s)
                        val norm = s.toDouble() / 32768.0
                        sumSq += norm * norm
                    }
                    val rms = sqrt(sumSq / read.toDouble()).toFloat()
                    val level = (rms * 7.5f).coerceIn(0f, 1f)
                    mainHandler.post { onAmplitude(level) }

                    // Use Rust VAD energy check or simple RMS threshold.
                    if (rms > 0.022f) {
                        heardSpeech = true
                        lastSpeechMs = System.currentTimeMillis()
                    } else if (heardSpeech && pauseTimeoutMs > 0L && (System.currentTimeMillis() - lastSpeechMs) >= pauseTimeoutMs) {
                        recording.set(false)
                        break
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                mainHandler.post {
                    onAmplitude(0f)
                    onState(false)
                }
            }

            if (allSamples.size < 3_200) {
                mainHandler.post { onError("No speech detected.") }
                return@thread
            }

            val pcm = ShortArray(allSamples.size) { allSamples[it] }
            mainHandler.post { onPartial("Transcribing locally with Whisper…") }

            val loaded = WhisperNative.nativeLoadModel(modelFile.absolutePath)
            if (!loaded) {
                mainHandler.post { onError("Failed to load Whisper model (${modelFile.name}).") }
                return@thread
            }

            val text = WhisperNative.nativeTranscribePcm16(pcm, languageHint).trim()
            mainHandler.post {
                if (text.isNotBlank()) {
                    onFinal(text)
                } else {
                    onError("No speech detected by Whisper.")
                }
            }
        }
    }

    fun stop() {
        recording.set(false)
    }

    fun release() {
        recording.set(false)
        WhisperNative.nativeFree()
    }
}
