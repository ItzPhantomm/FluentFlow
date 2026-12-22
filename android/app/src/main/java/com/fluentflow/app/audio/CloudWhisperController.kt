package com.fluentflow.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.sqrt

enum class RemoteSttProvider {
    VPS,
    CLOUDFLARE,
    GROQ
}

data class EndpointTestResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String
)

/**
 * Records 16kHz mono PCM16 audio in memory, encodes as WAV, sends to VPS (zero-retention),
 * Cloudflare Workers AI, or Groq Whisper Large-v3 Turbo, and discards audio immediately.
 */
class CloudWhisperController(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onAmplitude: (Float) -> Unit,
    private val onState: (Boolean) -> Unit,
    private val onError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recording = AtomicBoolean(false)
    private var workerThread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(
        provider: RemoteSttProvider,
        endpointUrl: String,
        apiKey: String,
        pauseSeconds: Int,
        languageTag: String
    ) {
        if (endpointUrl.isBlank() && provider != RemoteSttProvider.GROQ) {
            onError("Set the ${provider.name} endpoint URL in Models & System.")
            return
        }
        if (provider == RemoteSttProvider.GROQ && apiKey.isBlank()) {
            onError("Enter your Groq API key in Models & System.")
            return
        }
        stop()

        val pauseTimeoutMs = if (pauseSeconds <= 0) 0L else pauseSeconds * 1_000L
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
            onError("Unable to open microphone.")
            return
        }

        recording.set(true)
        val label = when (provider) {
            RemoteSttProvider.VPS -> "VPS Whisper"
            RemoteSttProvider.CLOUDFLARE -> "Cloudflare AI"
            RemoteSttProvider.GROQ -> "Groq Whisper"
        }
        mainHandler.post {
            onState(true)
            onPartial("Listening ($label)…")
        }

        workerThread = thread(name = "fluentflow-cloud-stt", start = true) {
            val maxSamples = sampleRate * 90
            val pcmOut = ByteArrayOutputStream(sampleRate * 8)
            val chunk = ShortArray(1_600)
            var totalSamples = 0
            var heardSpeech = false
            var lastSpeechMs = System.currentTimeMillis()

            try {
                recorder.startRecording()
                while (recording.get() && totalSamples < maxSamples) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read <= 0) continue

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = chunk[i]
                        pcmOut.write(s.toInt() and 0xFF)
                        pcmOut.write((s.toInt() shr 8) and 0xFF)
                        val norm = s.toDouble() / 32768.0
                        sumSq += norm * norm
                    }
                    totalSamples += read
                    val rms = sqrt(sumSq / read.toDouble()).toFloat()
                    mainHandler.post { onAmplitude((rms * 7.5f).coerceIn(0f, 1f)) }

                    if (rms > 0.020f) {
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

            if (totalSamples < 3_200) {
                mainHandler.post { onError("No speech detected.") }
                return@thread
            }

            val wavBytes = wrapPcm16AsWav(pcmOut.toByteArray(), sampleRate, 1)
            mainHandler.post { onPartial("Transcribing via $label…") }

            val lang = when {
                languageTag.equals("auto", ignoreCase = true) || languageTag.isBlank() -> "en"
                else -> languageTag.take(2).lowercase()
            }

            val result = runCatching {
                when (provider) {
                    RemoteSttProvider.VPS -> postRawWav(normalizeTranscribeUrl(endpointUrl, "/api/transcribe"), wavBytes, lang, apiKey.trim())
                    RemoteSttProvider.CLOUDFLARE -> postRawWav(normalizeTranscribeUrl(endpointUrl, "/transcribe"), wavBytes, lang, apiKey.trim())
                    RemoteSttProvider.GROQ -> postGroqWhisper(apiKey.trim(), wavBytes, lang)
                }
            }

            mainHandler.post {
                result.onSuccess { text ->
                    if (text.isNotBlank()) onFinal(text)
                    else onError("No speech detected.")
                }.onFailure { err ->
                    onError(err.message ?: "$label failed.")
                }
            }
        }
    }

    fun stop() {
        recording.set(false)
    }

    private fun normalizeTranscribeUrl(raw: String, suffix: String): String {
        val u = raw.trim().trimEnd('/')
        return when {
            u.endsWith("/api/transcribe") || u.endsWith("/transcribe") -> u
            else -> "$u$suffix"
        }
    }

    private fun parseTranscriptionJson(body: String): String {
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return body.trim()
        val text = obj.optString("text", "").trim()
        if (text.isEmpty()) return ""
        val segments = obj.optJSONArray("segments")
        var minNoSpeech: Float? = null
        if (segments != null && segments.length() > 0) {
            var allHaveNoSpeech = true
            var lowest = 1f
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONObject(i)
                if (seg == null || !seg.has("no_speech_prob")) {
                    allHaveNoSpeech = false
                    break
                }
                val p = seg.optDouble("no_speech_prob", -1.0).toFloat()
                if (p < 0f) {
                    allHaveNoSpeech = false
                    break
                }
                if (p < lowest) lowest = p
            }
            if (allHaveNoSpeech) minNoSpeech = lowest
        }
        return if (com.fluentflow.app.core.NativeBridge.isHallucination(text, minNoSpeech)) "" else text
    }

    private fun postRawWav(urlStr: String, wavBytes: ByteArray, lang: String, appKey: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "audio/wav")
            setRequestProperty("Content-Length", wavBytes.size.toString())
            setRequestProperty("X-Language", lang)
            if (appKey.isNotBlank()) {
                setRequestProperty("X-App-Key", appKey)
            }
        }
        conn.outputStream.use { it.write(wavBytes) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            val errMsg = runCatching { JSONObject(body).optString("error") }.getOrNull()
            error(errMsg?.ifBlank { null } ?: "HTTP $code")
        }
        return parseTranscriptionJson(body)
    }

    private fun postGroqWhisper(apiKey: String, wavBytes: ByteArray, lang: String): String {
        val boundary = "----FluentFlow${UUID.randomUUID().toString().replace("-", "")}"
        val conn = (URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 35_000
            doOutput = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        DataOutputStream(conn.outputStream).use { out ->
            fun field(name: String, value: String) {
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                out.writeBytes("$value\r\n")
            }
            field("model", "whisper-large-v3-turbo")
            field("response_format", "verbose_json")
            if (lang.isNotBlank()) field("language", lang)

            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n")
            out.writeBytes("Content-Type: audio/wav\r\n\r\n")
            out.write(wavBytes)
            out.writeBytes("\r\n--$boundary--\r\n")
            out.flush()
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            val errMsg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
            error(errMsg?.ifBlank { null } ?: "Groq HTTP $code")
        }
        return parseTranscriptionJson(body)
    }

    private fun wrapPcm16AsWav(pcm: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        val byteRate = sampleRate * channels * 2
        val totalDataLen = pcm.size + 36
        val out = ByteArrayOutputStream(pcm.size + 44)
        DataOutputStream(out).use { d ->
            fun writeLeInt(v: Int) {
                d.write(v and 0xFF)
                d.write((v shr 8) and 0xFF)
                d.write((v shr 16) and 0xFF)
                d.write((v shr 24) and 0xFF)
            }
            fun writeLeShort(v: Int) {
                d.write(v and 0xFF)
                d.write((v shr 8) and 0xFF)
            }
            d.writeBytes("RIFF")
            writeLeInt(totalDataLen)
            d.writeBytes("WAVEfmt ")
            writeLeInt(16)
            writeLeShort(1) // PCM
            writeLeShort(channels)
            writeLeInt(sampleRate)
            writeLeInt(byteRate)
            writeLeShort(channels * 2)
            writeLeShort(16)
            d.writeBytes("data")
            writeLeInt(pcm.size)
            d.write(pcm)
        }
        return out.toByteArray()
    }

    companion object {
        private const val USER_AGENT = "FluentFlow/3.1 (Android)"

        fun testEndpoint(
            provider: RemoteSttProvider,
            endpointUrl: String,
            apiKey: String,
            onResult: (EndpointTestResult) -> Unit
        ) {
            val main = Handler(Looper.getMainLooper())
            val trimmedUrl = endpointUrl.trim().trimEnd('/')
            val trimmedKey = apiKey.trim()

            if (provider != RemoteSttProvider.GROQ && trimmedUrl.isBlank()) {
                main.post { onResult(EndpointTestResult(false, 0L, "Enter an endpoint URL first.")) }
                return
            }
            if (provider == RemoteSttProvider.GROQ && trimmedKey.isBlank()) {
                main.post { onResult(EndpointTestResult(false, 0L, "Enter your Groq API key first.")) }
                return
            }

            thread(name = "fluentflow-endpoint-test", start = true) {
                val startNs = System.nanoTime()
                val res = runCatching {
                    val targetUrl = when (provider) {
                        RemoteSttProvider.VPS -> {
                            when {
                                trimmedUrl.endsWith("/api/transcribe") -> trimmedUrl.removeSuffix("/api/transcribe") + "/api/health"
                                trimmedUrl.endsWith("/transcribe") -> trimmedUrl.removeSuffix("/transcribe") + "/health"
                                else -> "$trimmedUrl/api/health"
                            }
                        }
                        RemoteSttProvider.CLOUDFLARE -> {
                            when {
                                trimmedUrl.endsWith("/transcribe") -> trimmedUrl.removeSuffix("/transcribe") + "/health"
                                else -> "$trimmedUrl/health"
                            }
                        }
                        RemoteSttProvider.GROQ -> "https://api.groq.com/openai/v1/models"
                    }

                    val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8_000
                        readTimeout = 8_000
                        setRequestProperty("User-Agent", USER_AGENT)
                        setRequestProperty("Accept", "application/json")
                        if (provider == RemoteSttProvider.GROQ) {
                            setRequestProperty("Authorization", "Bearer $trimmedKey")
                        } else if (trimmedKey.isNotBlank()) {
                            setRequestProperty("X-App-Key", trimmedKey)
                        }
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    conn.disconnect()
                    val latencyMs = (System.nanoTime() - startNs) / 1_000_000L

                    if (code !in 200..299) {
                        val hint = when (code) {
                            401, 403 -> "Unauthorized — check API key"
                            404 -> "Not found — check URL path"
                            else -> "HTTP $code"
                        }
                        EndpointTestResult(false, latencyMs, hint)
                    } else {
                        val engine = runCatching { JSONObject(body).optString("engine") }.getOrNull().orEmpty()
                        val authReq = runCatching { JSONObject(body).optBoolean("auth", false) }.getOrDefault(false)
                        val keyNote = if (authReq && trimmedKey.isBlank() && provider != RemoteSttProvider.GROQ) {
                            " (auth required: paste X-App-Key)"
                        } else ""
                        val label = when {
                            provider == RemoteSttProvider.GROQ -> "Groq ready"
                            engine.isNotBlank() -> engine
                            else -> "Online"
                        }
                        EndpointTestResult(
                            ok = !(authReq && trimmedKey.isBlank() && provider != RemoteSttProvider.GROQ),
                            latencyMs = latencyMs,
                            message = "$label · ${latencyMs} ms$keyNote"
                        )
                    }
                }.getOrElse { err ->
                    val latencyMs = (System.nanoTime() - startNs) / 1_000_000L
                    EndpointTestResult(false, latencyMs, err.message ?: "Connection failed")
                }
                main.post { onResult(res) }
            }
        }
    }
}
