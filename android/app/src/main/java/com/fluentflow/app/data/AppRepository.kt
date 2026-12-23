package com.fluentflow.app.data

import android.content.Context
import com.fluentflow.app.core.DictTerm
import com.fluentflow.app.flow.FlowMemoryItem
import com.fluentflow.app.flow.FlowPrefs
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ClipItem(
    val id: String,
    val raw: String,
    val polished: String,
    val styleId: String,
    val createdAt: Long,
    val pinned: Boolean = false,
    val cleanupOutcome: String = "ok"
)

data class PaperDraft(
    val id: String,
    val title: String,
    val body: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class FlowStats(
    val totalDictations: Int = 0,
    val totalWords: Int = 0,
    val totalFillersRemoved: Int = 0,
    val totalLatencyMicros: Long = 0L
) {
    val avgLatencyMicros: Long get() = if (totalDictations > 0) totalLatencyMicros / totalDictations else 0L
    val minutesSaved: Int get() = (totalWords / 40).coerceAtLeast(0)
}

data class AppPrefs(
    val activeStyle: String = "auto",
    val fillerLevel: String = "balanced",
    val autoCopy: Boolean = true,
    val offlineOnly: Boolean = false,
    val activeModelId: String = "fluentflow-rust-fast",
    val hfToken: String = "",
    val localEndpointUrl: String = "",
    val bubbleEnabled: Boolean = false,
    val autoShowBubbleInInputs: Boolean = true,
    val autoInjectText: Boolean = true,
    val pauseSeconds: Int = 5,
    val speechLanguage: String = "auto",
    val onboardingDone: Boolean = false,
    val githubRepo: String = "",
    val unifiedPipeline: Boolean = false,
    val speechEngine: String = "android",
    val activeWhisperModelId: String = "whisper-base-en-q5",
    val vpsEndpointUrl: String = "",
    val cloudflareWorkerUrl: String = "",
    val apiKey: String = "",
    val groqApiKey: String = "",
    val themeMode: String = "brand",
    val autoFallbackEngine: Boolean = true,
    val perAppStyles: Map<String, String> = defaultPerAppStyles(),
    val lockToOriginalField: Boolean = true,
    val contextAwareCleanup: Boolean = false,
    val editModeEnabled: Boolean = true,
    val preserveExactWording: Boolean = false,
    val transcriptionTimeoutSec: Int = 25,
    val postProcessingTimeoutSec: Int = 25,
    val lastRetainedText: String = "",
    val showWelcomePopup: Boolean = true
)

fun defaultPerAppStyles(): Map<String, String> = mapOf(
    "com.termux" to "code",
    "com.discord" to "concise",
    "com.google.android.gm" to "email"
)

class AppRepository(context: Context) {
    private val store = context.getSharedPreferences("fluentflow_store", Context.MODE_PRIVATE)

    fun loadPrefs(): AppPrefs = AppPrefs(
        activeStyle = store.getString("style", "auto") ?: "auto",
        fillerLevel = store.getString("filler", "balanced") ?: "balanced",
        autoCopy = store.getBoolean("auto_copy", true),
        offlineOnly = store.getBoolean("offline_only", false),
        activeModelId = store.getString("model_id", "fluentflow-rust-fast") ?: "fluentflow-rust-fast",
        hfToken = store.getString("hf_token", "") ?: "",
        localEndpointUrl = store.getString("local_endpoint", "") ?: "",
        bubbleEnabled = store.getBoolean("bubble_enabled", false),
        autoShowBubbleInInputs = store.getBoolean("bubble_auto", true),
        autoInjectText = store.getBoolean("auto_inject", true),
        pauseSeconds = store.getInt("pause_seconds", 5),
        speechLanguage = store.getString("speech_lang", "auto") ?: "auto",
        onboardingDone = store.getBoolean("onboarding_done", false),
        githubRepo = store.getString("github_repo", "") ?: "",
        unifiedPipeline = store.getBoolean("unified_pipeline", false),
        speechEngine = store.getString("speech_engine", "android") ?: "android",
        activeWhisperModelId = store.getString("whisper_model_id", "whisper-base-en-q5") ?: "whisper-base-en-q5",
        vpsEndpointUrl = store.getString("vps_endpoint", "") ?: "",
        cloudflareWorkerUrl = store.getString("cf_worker_url", "") ?: "",
        apiKey = store.getString("app_api_key", "") ?: "",
        groqApiKey = store.getString("groq_api_key", "") ?: "",
        themeMode = store.getString("theme_mode", "brand") ?: "brand",
        autoFallbackEngine = store.getBoolean("auto_fallback_engine", true),
        perAppStyles = loadPerAppStyles(),
        lockToOriginalField = store.getBoolean("lock_original_field", true),
        contextAwareCleanup = store.getBoolean("context_aware_cleanup", false),
        editModeEnabled = store.getBoolean("edit_mode_enabled", true),
        preserveExactWording = store.getBoolean("preserve_exact_wording", false),
        transcriptionTimeoutSec = store.getInt("stt_timeout_sec", 25).coerceIn(10, 120),
        postProcessingTimeoutSec = store.getInt("llm_timeout_sec", 25).coerceIn(10, 120),
        lastRetainedText = store.getString("last_retained_text", "") ?: "",
        showWelcomePopup = store.getBoolean("show_welcome_popup", true)
    )

    private fun loadPerAppStyles(): Map<String, String> {
        val raw = store.getString("per_app_styles", null) ?: return defaultPerAppStyles()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                obj.keys().forEach { k ->
                    val v = obj.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                }
            }
        }.getOrElse { defaultPerAppStyles() }
    }

    private fun encodePerAppStyles(map: Map<String, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) obj.put(k, v)
        }
        return obj.toString()
    }

    fun savePrefs(prefs: AppPrefs) {
        store.edit()
            .putString("style", prefs.activeStyle)
            .putString("filler", prefs.fillerLevel)
            .putBoolean("auto_copy", prefs.autoCopy)
            .putBoolean("offline_only", prefs.offlineOnly)
            .putString("model_id", prefs.activeModelId)
            .putString("hf_token", prefs.hfToken)
            .putString("local_endpoint", prefs.localEndpointUrl)
            .putBoolean("bubble_enabled", prefs.bubbleEnabled)
            .putBoolean("bubble_auto", prefs.autoShowBubbleInInputs)
            .putBoolean("auto_inject", prefs.autoInjectText)
            .putInt("pause_seconds", prefs.pauseSeconds)
            .putString("speech_lang", prefs.speechLanguage)
            .putBoolean("onboarding_done", prefs.onboardingDone)
            .putString("github_repo", prefs.githubRepo)
            .putBoolean("unified_pipeline", prefs.unifiedPipeline)
            .putString("speech_engine", prefs.speechEngine)
            .putString("whisper_model_id", prefs.activeWhisperModelId)
            .putString("vps_endpoint", prefs.vpsEndpointUrl)
            .putString("cf_worker_url", prefs.cloudflareWorkerUrl)
            .putString("app_api_key", prefs.apiKey)
            .putString("groq_api_key", prefs.groqApiKey)
            .putString("theme_mode", prefs.themeMode)
            .putBoolean("auto_fallback_engine", prefs.autoFallbackEngine)
            .putString("per_app_styles", encodePerAppStyles(prefs.perAppStyles))
            .putBoolean("lock_original_field", prefs.lockToOriginalField)
            .putBoolean("context_aware_cleanup", prefs.contextAwareCleanup)
            .putBoolean("edit_mode_enabled", prefs.editModeEnabled)
            .putBoolean("preserve_exact_wording", prefs.preserveExactWording)
            .putInt("stt_timeout_sec", prefs.transcriptionTimeoutSec.coerceIn(10, 120))
            .putInt("llm_timeout_sec", prefs.postProcessingTimeoutSec.coerceIn(10, 120))
            .putString("last_retained_text", prefs.lastRetainedText)
            .putBoolean("show_welcome_popup", prefs.showWelcomePopup)
            .apply()
    }

    fun saveLastRetainedText(text: String) {
        store.edit().putString("last_retained_text", text).apply()
    }

    fun shouldShowEditModeHint(): Boolean = !store.getBoolean("edit_mode_hint_shown", false)

    fun markEditModeHintShown() {
        store.edit().putBoolean("edit_mode_hint_shown", true).apply()
    }

    fun loadPaperDrafts(): List<PaperDraft> {
        val raw = store.getString("paper_drafts", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val o = arr.getJSONObject(idx)
                PaperDraft(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    title = o.optString("title", "Untitled draft"),
                    body = o.optString("body", ""),
                    updatedAt = o.optLong("ts", 0L)
                )
            }
        }.getOrElse { emptyList() }
    }

    fun savePaperDrafts(drafts: List<PaperDraft>) {
        val arr = JSONArray()
        drafts.take(100).forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("title", d.title)
                    .put("body", d.body)
                    .put("ts", d.updatedAt)
            )
        }
        store.edit().putString("paper_drafts", arr.toString()).apply()
    }

    fun loadStats(): FlowStats = FlowStats(
        totalDictations = store.getInt("stat_dictations", 0),
        totalWords = store.getInt("stat_words", 0),
        totalFillersRemoved = store.getInt("stat_fillers", 0),
        totalLatencyMicros = store.getLong("stat_latency_us", 0L)
    )

    fun recordDictationStat(words: Int, fillersRemoved: Int, latencyMicros: Long) {
        val cur = loadStats()
        store.edit()
            .putInt("stat_dictations", cur.totalDictations + 1)
            .putInt("stat_words", cur.totalWords + words.coerceAtLeast(0))
            .putInt("stat_fillers", cur.totalFillersRemoved + fillersRemoved.coerceAtLeast(0))
            .putLong("stat_latency_us", cur.totalLatencyMicros + latencyMicros.coerceAtLeast(0L))
            .apply()
    }

    fun exportBackupJson(includeKeys: Boolean = false): String {
        val p = loadPrefs()
        val prefsObj = JSONObject()
            .put("activeStyle", p.activeStyle)
            .put("fillerLevel", p.fillerLevel)
            .put("autoCopy", p.autoCopy)
            .put("offlineOnly", p.offlineOnly)
            .put("pauseSeconds", p.pauseSeconds)
            .put("speechLanguage", p.speechLanguage)
            .put("speechEngine", p.speechEngine)
            .put("themeMode", p.themeMode)
            .put("autoFallbackEngine", p.autoFallbackEngine)
            .put("perAppStyles", JSONObject(p.perAppStyles))
        if (includeKeys) {
            prefsObj
                .put("vpsEndpointUrl", p.vpsEndpointUrl)
                .put("cloudflareWorkerUrl", p.cloudflareWorkerUrl)
                .put("apiKey", p.apiKey)
                .put("groqApiKey", p.groqApiKey)
        }
        val termsArr = JSONArray().apply {
            loadTerms().forEach { t ->
                put(
                    JSONObject()
                        .put("id", t.id)
                        .put("spoken", t.spoken)
                        .put("replacement", t.replacement)
                        .put("case", t.caseSensitive)
                )
            }
        }
        return JSONObject()
            .put("app", "FluentFlow")
            .put("version", 1)
            .put("prefs", prefsObj)
            .put("terms", termsArr)
            .toString(2)
    }

    fun importBackupJson(rawJson: String): Result<String> = runCatching {
        val root = JSONObject(rawJson)
        val cur = loadPrefs()
        val po = root.optJSONObject("prefs")
        if (po != null) {
            val rulesObj = po.optJSONObject("perAppStyles")
            val rulesMap = if (rulesObj != null) {
                buildMap {
                    rulesObj.keys().forEach { k ->
                        val v = rulesObj.optString(k)
                        if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                    }
                }
            } else cur.perAppStyles
            savePrefs(
                cur.copy(
                    activeStyle = po.optString("activeStyle", cur.activeStyle),
                    fillerLevel = po.optString("fillerLevel", cur.fillerLevel),
                    autoCopy = po.optBoolean("autoCopy", cur.autoCopy),
                    offlineOnly = po.optBoolean("offlineOnly", cur.offlineOnly),
                    pauseSeconds = po.optInt("pauseSeconds", cur.pauseSeconds),
                    speechLanguage = po.optString("speechLanguage", cur.speechLanguage),
                    speechEngine = po.optString("speechEngine", cur.speechEngine),
                    themeMode = po.optString("themeMode", cur.themeMode),
                    autoFallbackEngine = po.optBoolean("autoFallbackEngine", cur.autoFallbackEngine),
                    perAppStyles = rulesMap,
                    vpsEndpointUrl = po.optString("vpsEndpointUrl", cur.vpsEndpointUrl),
                    cloudflareWorkerUrl = po.optString("cloudflareWorkerUrl", cur.cloudflareWorkerUrl),
                    apiKey = po.optString("apiKey", cur.apiKey),
                    groqApiKey = po.optString("groqApiKey", cur.groqApiKey)
                )
            )
        }
        val ta = root.optJSONArray("terms")
        var termCount = 0
        if (ta != null) {
            val imported = List(ta.length()) { idx ->
                val o = ta.getJSONObject(idx)
                DictTerm(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    spoken = o.optString("spoken"),
                    replacement = o.optString("replacement"),
                    caseSensitive = o.optBoolean("case", false)
                )
            }.filter { it.spoken.isNotBlank() && it.replacement.isNotBlank() }
            if (imported.isNotEmpty()) {
                saveTerms(imported)
                termCount = imported.size
            }
        }
        "Restored settings and $termCount dictionary/snippet entries."
    }

    fun loadTerms(): List<DictTerm> {
        val raw = store.getString("terms", null) ?: return seedTerms()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val o = arr.getJSONObject(idx)
                DictTerm(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    spoken = o.optString("spoken"),
                    replacement = o.optString("replacement"),
                    caseSensitive = o.optBoolean("case", false)
                )
            }.filterNot { it.id == "seed-4" || it.spoken.equals("whisper flow", ignoreCase = true) }
        }.getOrElse { seedTerms() }
    }

    fun saveTerms(terms: List<DictTerm>) {
        val arr = JSONArray()
        terms.forEach { t ->
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("spoken", t.spoken)
                    .put("replacement", t.replacement)
                    .put("case", t.caseSensitive)
            )
        }
        store.edit().putString("terms", arr.toString()).apply()
    }

    fun loadHistory(): List<ClipItem> {
        val raw = store.getString("clips", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val o = arr.getJSONObject(idx)
                ClipItem(
                    id = o.optString("id"),
                    raw = o.optString("raw"),
                    polished = o.optString("polished"),
                    styleId = o.optString("style", "clean"),
                    createdAt = o.optLong("ts", 0L),
                    pinned = o.optBoolean("pin", false),
                    cleanupOutcome = o.optString("outcome", "ok")
                )
            }
        }.getOrElse { emptyList() }
    }

    fun loadFlowPrefs(): FlowPrefs = FlowPrefs(
        provider = store.getString("flow_provider", "auto") ?: "auto",
        ttsEnabled = store.getBoolean("flow_tts_enabled", false),
        confirmSensitive = store.getBoolean("flow_confirm_sensitive", true),
        groqApiKeyOverride = store.getString("flow_groq_key", "") ?: "",
        groqModel = store.getString("flow_groq_model", "llama-3.3-70b-versatile") ?: "llama-3.3-70b-versatile",
        geminiApiKey = store.getString("flow_gemini_key", "") ?: "",
        geminiModel = store.getString("flow_gemini_model", "gemini-2.5-flash") ?: "gemini-2.5-flash",
        nvidiaApiKey = store.getString("flow_nvidia_key", "") ?: "",
        nvidiaModel = store.getString("flow_nvidia_model", "meta/llama-3.3-70b-instruct") ?: "meta/llama-3.3-70b-instruct",
        customBaseUrl = store.getString("flow_custom_url", "") ?: "",
        customApiKey = store.getString("flow_custom_key", "") ?: "",
        customModel = store.getString("flow_custom_model", "gpt-4o-mini") ?: "gpt-4o-mini",
        wakeWordEnabled = store.getBoolean("flow_wake_enabled", false),
        wakeKeyword = store.getString("flow_wake_keyword", "Hey Flow") ?: "Hey Flow",
        voiceMatchStrictness = store.getString("flow_voice_strictness", "balanced") ?: "balanced",
        voiceprintCount = loadVoiceprints().size,
        reasoningEffort = store.getString("flow_reasoning_effort", "medium") ?: "medium"
    )

    fun saveFlowPrefs(p: FlowPrefs) {
        store.edit()
            .putString("flow_provider", p.provider)
            .putBoolean("flow_tts_enabled", p.ttsEnabled)
            .putBoolean("flow_confirm_sensitive", p.confirmSensitive)
            .putString("flow_groq_key", p.groqApiKeyOverride)
            .putString("flow_groq_model", p.groqModel)
            .putString("flow_gemini_key", p.geminiApiKey)
            .putString("flow_gemini_model", p.geminiModel)
            .putString("flow_nvidia_key", p.nvidiaApiKey)
            .putString("flow_nvidia_model", p.nvidiaModel)
            .putString("flow_custom_url", p.customBaseUrl)
            .putString("flow_custom_key", p.customApiKey)
            .putString("flow_custom_model", p.customModel)
            .putBoolean("flow_wake_enabled", p.wakeWordEnabled)
            .putString("flow_wake_keyword", p.wakeKeyword)
            .putString("flow_voice_strictness", p.voiceMatchStrictness)
            .putString("flow_reasoning_effort", p.reasoningEffort)
            .apply()
    }

    fun loadVoiceprints(): List<FloatArray> {
        val raw = store.getString("flow_voiceprints", null) ?: return emptyList()
        return com.fluentflow.app.flow.VoiceprintMatcher.decodeSamples(raw)
    }

    fun saveVoiceprints(samples: List<FloatArray>) {
        store.edit()
            .putString("flow_voiceprints", com.fluentflow.app.flow.VoiceprintMatcher.encodeSamples(samples))
            .apply()
    }

    fun loadFlowMemory(): List<FlowMemoryItem> {
        val raw = store.getString("flow_memory", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val o = arr.getJSONObject(idx)
                FlowMemoryItem(
                    key = o.optString("k"),
                    value = o.optString("v"),
                    updatedAt = o.optLong("ts", 0L)
                )
            }.filter { it.key.isNotBlank() && it.value.isNotBlank() }
        }.getOrElse { emptyList() }
    }

    fun saveFlowMemory(items: List<FlowMemoryItem>) {
        val arr = JSONArray()
        items.take(100).forEach { m ->
            arr.put(JSONObject().put("k", m.key).put("v", m.value).put("ts", m.updatedAt))
        }
        store.edit().putString("flow_memory", arr.toString()).apply()
    }

    fun saveHistory(items: List<ClipItem>) {
        val arr = JSONArray()
        items.take(200).forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("raw", c.raw)
                    .put("polished", c.polished)
                    .put("style", c.styleId)
                    .put("ts", c.createdAt)
                    .put("pin", c.pinned)
                    .put("outcome", c.cleanupOutcome)
            )
        }
        store.edit().putString("clips", arr.toString()).apply()
    }

    private fun seedTerms(): List<DictTerm> = listOf(
        DictTerm("seed-1", "fluent flow", "FluentFlow"),
        DictTerm("seed-2", "lite rt", "LiteRT"),
        DictTerm("seed-3", "gemma three", "Gemma 3")
    )
}
