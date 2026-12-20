package com.fluentflow.app.model

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.fluentflow.app.core.ModelEntry
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class DownloadProgress(
    val modelId: String,
    val bytesRead: Long,
    val totalBytes: Long,
    val done: Boolean = false,
    val error: String? = null
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

class ModelInstaller(private val context: Context) {
    val modelsDir: File = File(context.filesDir, "models").apply { mkdirs() }

    private var llmInstance: LlmInference? = null
    private var loadedModelPath: String? = null

    fun modelFile(entry: ModelEntry): File? {
        if (entry.filename.isBlank()) return null
        return File(modelsDir, entry.filename)
    }

    fun isInstalled(entry: ModelEntry): Boolean {
        if (entry.id == "fluentflow-rust-fast") return true
        val file = modelFile(entry) ?: return false
        return file.exists() && file.length() > 100_000L
    }

    fun installedSizeMb(entry: ModelEntry): Long {
        val file = modelFile(entry) ?: return 0L
        return if (file.exists()) file.length() / (1024L * 1024L) else 0L
    }

    fun delete(entry: ModelEntry): Boolean {
        val file = modelFile(entry) ?: return false
        if (loadedModelPath == file.absolutePath) {
            release()
        }
        return file.delete()
    }

    fun resolveDisplayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "imported-model.task"
    }

    suspend fun importFromUri(uri: Uri, targetName: String? = null): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = (targetName?.ifBlank { null } ?: resolveDisplayName(uri))
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val dest = File(modelsDir, safeName)
            val tmp = File(modelsDir, "$safeName.part")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: error("Cannot read selected file")
            if (tmp.length() < 100_000L) {
                tmp.delete()
                error("Selected file is too small or empty")
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) error("Failed to finalize imported model")
            dest
        }
    }

    /**
     * Checks header magic bytes so corrupted HTML error pages or wrong file formats
     * never trigger MediaPipe's raw `model_data.cc:424 Error building tflite model` crash.
     */
    private fun validateTaskBundle(file: File): String? {
        if (!file.exists()) return "Model file not found on disk."
        if (file.length() < 1_000_000L) return "Model file is incomplete (${file.length() / 1024} KB). Re-download it."
        val header = ByteArray(16)
        val read = runCatching { FileInputStream(file).use { it.read(header) } }.getOrDefault(0)
        if (read < 8) return "Model file is unreadable."

        // HTML error page saved from a gated/failed HTTP download?
        val headText = String(header, 0, read, Charsets.US_ASCII).trimStart()
        if (headText.startsWith("<") || headText.startsWith("{") || headText.startsWith("Access to model")) {
            return "Downloaded file is an error response, not a model. Delete and reinstall it."
        }

        // MediaPipe .task bundles are ZIP archives ("PK\x03\x04") or raw FlatBuffer TFLite ("TFL3" at offset 4).
        val isZip = header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
        val isTflite = read >= 8 && header[4] == 0x54.toByte() && header[5] == 0x46.toByte() &&
            header[6] == 0x4C.toByte() && header[7] == 0x33.toByte()
        if (!isZip && !isTflite) {
            return "Incompatible model format (expected MediaPipe .task bundle). Delete and reinstall a valid .task model."
        }
        return null
    }

    suspend fun download(
        entry: ModelEntry,
        hfToken: String,
        isCancelled: () -> Boolean,
        onProgress: (DownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val dest = modelFile(entry) ?: return@withContext Result.failure(IllegalArgumentException("No download target"))
        val tmp = File(modelsDir, "${entry.filename}.part")
        var conn: HttpURLConnection? = null
        try {
            var currentUrl = entry.downloadUrl
            var redirects = 0
            while (redirects < 6) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "FluentFlow-Android/1.6")
                    if (hfToken.isNotBlank() && currentUrl.contains("huggingface.co")) {
                        setRequestProperty("Authorization", "Bearer ${hfToken.trim()}")
                    }
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val next = conn.getHeaderField("Location") ?: error("Redirect missing Location")
                    conn.disconnect()
                    currentUrl = next
                    redirects++
                    continue
                }
                if (code == 401 || code == 403) {
                    val body = runCatching {
                        conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    }.getOrDefault("")
                    if (body.contains("restricted", ignoreCase = true) || body.contains("authorized list", ignoreCase = true)) {
                        error("License not accepted on HuggingFace. Tap 'Get Access on HuggingFace', accept it, then retry.")
                    } else if (hfToken.isBlank()) {
                        error("Token required (HTTP $code). Add a HuggingFace token or install Qwen 2.5 (no token needed).")
                    } else {
                        error("Access denied (HTTP $code). Verify your HuggingFace token has Read permission and repo access.")
                    }
                }
                if (code !in 200..299) {
                    error("Download failed (HTTP $code)")
                }
                break
            }

            val finalConn = conn ?: error("Connection failed")
            val contentLength = finalConn.contentLengthLong
            val total = contentLength.takeIf { it > 0 } ?: (entry.sizeMb * 1024L * 1024L)
            var downloaded = 0L
            var lastEmit = 0L
            finalConn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) {
                            tmp.delete()
                            throw CancellationException("Download cancelled")
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 180L) {
                            lastEmit = now
                            onProgress(DownloadProgress(entry.id, downloaded, total))
                        }
                    }
                }
            }

            if (contentLength > 0L && downloaded < contentLength) {
                tmp.delete()
                error("Download incomplete (${downloaded / (1024 * 1024)} / ${contentLength / (1024 * 1024)} MB). Please retry.")
            }

            if (entry.category == "text") {
                val invalid = validateTaskBundle(tmp)
                if (invalid != null) {
                    tmp.delete()
                    error(invalid)
                }
            }

            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) error("Could not save model file")
            onProgress(DownloadProgress(entry.id, downloaded, downloaded, done = true))
            Result.success(dest)
        } catch (e: Throwable) {
            tmp.delete()
            onProgress(DownloadProgress(entry.id, 0L, 0L, error = e.message ?: "Download failed"))
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun generateWithInstalledModel(
        entry: ModelEntry,
        prompt: String
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            if (entry.category != "text") {
                error("Select a Text AI (.task) model for rewriting.")
            }
            val file = modelFile(entry) ?: error("Model has no local file")
            val invalid = validateTaskBundle(file)
            if (invalid != null) error(invalid)

            val engine = ensureLoaded(file.absolutePath)
            engine.generateResponse(prompt).trim()
        }.recoverCatching { err ->
            throw IllegalStateException(friendlyEngineError(err.message))
        }
    }

    suspend fun generateWithEndpoint(
        endpointUrl: String,
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL(endpointUrl.trim())
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            val body = JSONObject()
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                .put("temperature", 0.2)
                .put("max_tokens", 256)
                .toString()
            conn.outputStream.use { it.write(body.toByteArray()) }
            val resp = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val obj = JSONObject(resp)
            obj.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        }
    }

    private fun friendlyEngineError(raw: String?): String {
        val msg = raw.orEmpty()
        return when {
            msg.contains("Error building tflite model", ignoreCase = true) ||
                msg.contains("model_data.cc", ignoreCase = true) ->
                "Model bundle incompatible or corrupted. Delete & re-download Qwen 2.5 0.5B or use the built-in Rust engine."
            msg.contains("out of memory", ignoreCase = true) ->
                "Not enough RAM for this model. Try Qwen 2.5 0.5B or Rust Engine."
            msg.isBlank() -> "Unable to run model on this device."
            else -> msg.lineSequence().firstOrNull()?.take(120) ?: "Unable to run model."
        }
    }

    @Synchronized
    private fun ensureLoaded(path: String): LlmInference {
        val current = llmInstance
        if (current != null && loadedModelPath == path) return current
        release()

        val firstAttempt = runCatching {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(path)
                .setMaxTokens(512)
                .setPreferredBackend(LlmInference.Backend.CPU)
                .build()
            LlmInference.createFromOptions(context, options)
        }
        val created = firstAttempt.getOrElse {
            val fallbackOptions = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(path)
                .setMaxTokens(256)
                .build()
            LlmInference.createFromOptions(context, fallbackOptions)
        }
        llmInstance = created
        loadedModelPath = path
        return created
    }

    @Synchronized
    fun release() {
        runCatching { llmInstance?.close() }
        llmInstance = null
        loadedModelPath = null
    }
}
