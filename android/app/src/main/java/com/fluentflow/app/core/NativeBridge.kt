package com.fluentflow.app.core

import com.fluentflow.app.flow.FlowAction
import com.fluentflow.app.flow.IntentBatch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CleanupOutput(
    val rawText: String,
    val polishedText: String,
    val styleId: String,
    val detectedContext: String,
    val fillersRemoved: Int,
    val stuttersRemoved: Int,
    val selfCorrections: Int,
    val commandsApplied: Int,
    val dictionaryHits: Int,
    val latencyMicros: Long,
    val wordCountRaw: Int,
    val wordCountPolished: Int
)

data class ModelEntry(
    val id: String,
    val displayName: String,
    val category: String,
    val family: String,
    val format: String,
    val sizeMb: Int,
    val minRamGb: Int,
    val recommended: Boolean,
    val description: String,
    val repo: String,
    val downloadUrl: String,
    val filename: String,
    val supportsAudio: Boolean,
    val requiresToken: Boolean
)

data class DictTerm(
    val id: String,
    val spoken: String,
    val replacement: String,
    val caseSensitive: Boolean = false
)

object NativeBridge {
    val isNativeLoaded: Boolean = try {
        System.loadLibrary("fluentflow_core")
        true
    } catch (_: Throwable) {
        false
    }

    private external fun nativeVersion(): String
    private external fun nativeProcessTranscript(
        rawText: String,
        styleId: String,
        fillerLevel: String,
        dictionaryJson: String,
        appPackage: String
    ): String
    private external fun nativeModelCatalog(): String
    private external fun nativeBuildGemmaPrompt(
        styleId: String,
        rawText: String,
        customTermsJson: String
    ): String
    private external fun nativeAnalyzePcm16(samples: ShortArray, thresholdDbfs: Float): String
    private external fun nativeParseIntent(utterance: String): String
    private external fun nativeIsHallucination(text: String, noSpeechProb: Float): Boolean
    private external fun nativeApplyOfflineEdit(selected: String, command: String): String

    fun engineVersion(): String = if (isNativeLoaded) {
        runCatching { nativeVersion() }.getOrDefault("0.2.0-rs")
    } else {
        "0.2.0-jvm"
    }

    fun polish(
        rawText: String,
        styleId: String,
        fillerLevel: String,
        terms: List<DictTerm>,
        appPackage: String = ""
    ): CleanupOutput {
        val dictJson = JSONArray().apply {
            terms.forEach {
                put(
                    JSONObject()
                        .put("spoken", it.spoken)
                        .put("replacement", it.replacement)
                        .put("case_sensitive", it.caseSensitive)
                )
            }
        }.toString()

        if (isNativeLoaded) {
            val payload = runCatching {
                nativeProcessTranscript(rawText, styleId, fillerLevel, dictJson, appPackage)
            }.getOrNull()
            if (!payload.isNullOrBlank()) {
                val obj = JSONObject(payload)
                val polishedRaw = obj.optString("polished_text", rawText)
                val polishedFinal = resolveSnippetTemplates(polishedRaw)
                return CleanupOutput(
                    rawText = obj.optString("raw_text", rawText),
                    polishedText = polishedFinal,
                    styleId = obj.optString("style", styleId),
                    detectedContext = obj.optString("detected_context", styleId),
                    fillersRemoved = obj.optInt("fillers_removed", 0),
                    stuttersRemoved = obj.optInt("stutters_removed", 0),
                    selfCorrections = obj.optInt("self_corrections", 0),
                    commandsApplied = obj.optInt("commands_applied", 0),
                    dictionaryHits = obj.optInt("dictionary_hits", 0),
                    latencyMicros = obj.optLong("latency_us", 0L),
                    wordCountRaw = obj.optInt("word_count_raw", 0),
                    wordCountPolished = obj.optInt("word_count_polished", 0)
                )
            }
        }

        val fallback = rawText.trim()
        val words = if (fallback.isEmpty()) 0 else fallback.split(Regex("\\s+")).size
        return CleanupOutput(
            rawText = fallback,
            polishedText = fallback,
            styleId = styleId,
            detectedContext = styleId,
            fillersRemoved = 0,
            stuttersRemoved = 0,
            selfCorrections = 0,
            commandsApplied = 0,
            dictionaryHits = 0,
            latencyMicros = 0L,
            wordCountRaw = words,
            wordCountPolished = words
        )
    }

    fun models(): List<ModelEntry> {
        val json = if (isNativeLoaded) {
            runCatching { nativeModelCatalog() }.getOrDefault("[]")
        } else {
            "[]"
        }
        val arr = JSONArray(json)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    ModelEntry(
                        id = o.optString("id"),
                        displayName = o.optString("display_name"),
                        category = o.optString("category", "text"),
                        family = o.optString("family"),
                        format = o.optString("format"),
                        sizeMb = o.optInt("size_mb"),
                        minRamGb = o.optInt("min_ram_gb"),
                        recommended = o.optBoolean("recommended"),
                        description = o.optString("description"),
                        repo = o.optString("huggingface_repo"),
                        downloadUrl = o.optString("download_url"),
                        filename = o.optString("filename"),
                        supportsAudio = o.optBoolean("supports_audio"),
                        requiresToken = o.optBoolean("requires_token")
                    )
                )
            }
        }
    }

    fun gemmaPrompt(styleId: String, rawText: String, terms: List<String>): String {
        if (!isNativeLoaded) return rawText
        val arr = JSONArray(terms).toString()
        return runCatching { nativeBuildGemmaPrompt(styleId, rawText, arr) }.getOrDefault(rawText)
    }

    fun measureAmplitude(samples: ShortArray, thresholdDbfs: Float = -38f): Float {
        if (!isNativeLoaded || samples.isEmpty()) return 0f
        return runCatching {
            JSONObject(nativeAnalyzePcm16(samples, thresholdDbfs)).optDouble("level", 0.0).toFloat()
        }.getOrDefault(0f)
    }

    fun resolveSnippetTemplates(text: String): String {
        if (!text.contains("{{")) return text
        val now = Date()
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now)
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        return text
            .replace("{{date}}", dateStr)
            .replace("{{time}}", timeStr)
    }

    fun resolveEffectiveStyle(
        requestedStyle: String,
        appPackage: String,
        perAppStyles: Map<String, String>
    ): String {
        if (appPackage.isNotBlank()) {
            perAppStyles[appPackage]?.let { if (it.isNotBlank()) return it }
            perAppStyles.entries.firstOrNull { (pkg, _) ->
                pkg.isNotBlank() && appPackage.contains(pkg, ignoreCase = true)
            }?.value?.let { if (it.isNotBlank()) return it }
        }
        return requestedStyle
    }

    fun parseIntent(utterance: String): IntentBatch {
        if (!isNativeLoaded || utterance.isBlank()) return IntentBatch(false, emptyList())
        return runCatching {
            val raw = nativeParseIntent(utterance)
            val obj = JSONObject(raw)
            val matched = obj.optBoolean("matched", false)
            val arr = obj.optJSONArray("actions") ?: JSONArray()
            val actions = buildList {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val po = a.optJSONObject("params")
                    val params = buildMap {
                        if (po != null) {
                            po.keys().forEach { k -> put(k, po.optString(k)) }
                        }
                    }
                    add(
                        FlowAction(
                            action = a.optString("action"),
                            params = params,
                            requiresConfirm = a.optBoolean("requires_confirm", false),
                            speak = a.optString("speak", "")
                        )
                    )
                }
            }
            IntentBatch(matched = matched, actions = actions)
        }.getOrElse { IntentBatch(false, emptyList()) }
    }

    /** Exact-match multilingual Whisper subtitle-credit & silence hallucination guard. */
    fun isHallucination(text: String, maxNoSpeechProb: Float? = null): Boolean {
        if (text.isBlank()) return true
        if (isNativeLoaded) {
            return runCatching {
                nativeIsHallucination(text, maxNoSpeechProb ?: -1f)
            }.getOrDefault(false)
        }
        val norm = text.trim().lowercase().trimEnd('.', '!', '?')
        val isStock = norm == "thank you" || norm == "thank you for watching" ||
            norm == "thanks for watching" || norm == "please subscribe"
        return isStock && (maxNoSpeechProb ?: 0f) >= 0.1f
    }

    /** Zero-key offline Edit Mode transforms for quick spoken commands. */
    fun applyOfflineEdit(selected: String, command: String): String? {
        if (selected.isBlank() || command.isBlank()) return null
        if (isNativeLoaded) {
            val out = runCatching { nativeApplyOfflineEdit(selected, command) }.getOrNull()
            if (!out.isNullOrBlank()) return out
        }
        val cmd = command.trim().lowercase()
        return when {
            cmd.contains("uppercase") || cmd.contains("all caps") -> selected.uppercase()
            cmd.contains("lowercase") -> selected.lowercase()
            cmd.contains("single line") || cmd.contains("one line") -> selected.split(Regex("\\s+")).joinToString(" ")
            else -> null
        }
    }
}
