package com.fluentflow.app.data

import android.content.Context
import com.fluentflow.app.core.DictTerm
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ClipItem(
    val id: String,
    val raw: String,
    val polished: String,
    val styleId: String,
    val createdAt: Long,
    val pinned: Boolean = false
)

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
    val speechEngine: String = "vps",
    val activeWhisperModelId: String = "whisper-base-en-q5",
    val vpsEndpointUrl: String = "https://definitions-money-federation-concentration.trycloudflare.com/api/transcribe",
    val cloudflareWorkerUrl: String = "https://fluentflow-whisper-worker.notforyo5.workers.dev/transcribe",
    val groqApiKey: String = ""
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
        speechEngine = store.getString("speech_engine", "vps") ?: "vps",
        activeWhisperModelId = store.getString("whisper_model_id", "whisper-base-en-q5") ?: "whisper-base-en-q5",
        vpsEndpointUrl = store.getString("vps_endpoint", "https://definitions-money-federation-concentration.trycloudflare.com/api/transcribe")
            ?: "https://definitions-money-federation-concentration.trycloudflare.com/api/transcribe",
        cloudflareWorkerUrl = store.getString("cf_worker_url", "https://fluentflow-whisper-worker.notforyo5.workers.dev/transcribe")
            ?: "https://fluentflow-whisper-worker.notforyo5.workers.dev/transcribe",
        groqApiKey = store.getString("groq_api_key", "") ?: ""
    )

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
            .putString("groq_api_key", prefs.groqApiKey)
            .apply()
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
                    pinned = o.optBoolean("pin", false)
                )
            }
        }.getOrElse { emptyList() }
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
