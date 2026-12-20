package com.fluentflow.app.flow

import android.content.Context
import com.fluentflow.app.core.ModelEntry
import com.fluentflow.app.data.AppPrefs
import com.fluentflow.app.model.ModelInstaller
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tier-2 AI tool-calling brain for Flow.
 * Supports: Groq, Google Gemini API, NVIDIA NIM, Custom OpenAI-compatible, and Local MediaPipe (.task).
 */
class FlowBrain(
    private val context: Context,
    private val installer: ModelInstaller
) {
    private val systemPrompt = """
        You are Flow, a fast, sharp, concise Android AI assistant inside FluentFlow (Jarvis-style, no fluff).
        Always respond ONLY with valid JSON matching this schema (no markdown fences):
        {"reply":"short helpful answer","actions":[{"action":"...","params":{},"requires_confirm":false,"speak":"..."}]}

        Available actions (omit actions array or leave empty if just answering a question):
        - open_app: {"target":"app name"}
        - flashlight: {"state":"on|off|toggle"}
        - set_timer: {"seconds":"300","label":"Timer"}
        - set_alarm: {"hour":"7","minute":"30","label":"Alarm"}
        - volume: {"mode":"up|down|mute|unmute|set","percent":"50"}
        - media: {"command":"play|pause|next|previous"}
        - device_action: {"kind":"home|back|recents|screenshot|lock|notifications"}
        - settings_panel: {"panel":"wifi|bluetooth|display|battery|assistant"}
        - navigate: {"destination":"place"}
        - web_search: {"engine":"google|youtube","query":"search text"}
        - call: {"target":"number or name"} (always requires_confirm:true)
        - sms: {"target":"number or name","message":"text"} (always requires_confirm:true)
        - copy_text: {"text":"exact command or snippet to copy"}
        - save_note: {"text":"note content"}
        - memory_save: {"key":"short key","value":"value"}
        - memory_get: {"key":"short key"}

        Keep "reply" crisp, practical, and direct.
    """.trimIndent()

    fun ask(
        userText: String,
        flowPrefs: FlowPrefs,
        appPrefs: AppPrefs,
        installedModels: List<ModelEntry>,
        memories: List<FlowMemoryItem>,
        screenContext: String = "",
        history: List<FlowMessage> = emptyList()
    ): Result<FlowBrainResponse> = runCatching {
        val memBlock = if (memories.isEmpty()) "" else "\nLocal memory:\n" + memories.take(15).joinToString("\n") { "- ${it.key}: ${it.value}" }
        val screenBlock = if (screenContext.isBlank()) "" else "\nCurrent screen text (user opted in):\n${screenContext.take(1800)}"
        val fullUser = "$userText$memBlock$screenBlock"
        val recentTurns = history
            .filter { it.role == "user" || it.role == "assistant" }
            .takeLast(6)
            .map { it.role to it.text.take(600) }

        val groqKey = flowPrefs.groqApiKeyOverride.ifBlank { appPrefs.groqApiKey }.trim()
        val geminiKey = flowPrefs.geminiApiKey.trim()
        val nvidiaKey = flowPrefs.nvidiaApiKey.trim()
        val customUrl = flowPrefs.customBaseUrl.trim()
        val localModel = installedModels.firstOrNull {
            it.category == "text" && installer.isInstalled(it)
        }

        val order = when (flowPrefs.provider) {
            "groq" -> listOf("groq", "local")
            "gemini" -> listOf("gemini", "local")
            "nvidia" -> listOf("nvidia", "local")
            "custom" -> listOf("custom", "local")
            "local" -> listOf("local")
            else -> listOf("groq", "gemini", "nvidia", "custom", "local")
        }

        var lastError: Throwable? = null
        var attemptedAny = false
        for (p in order) {
            try {
                when (p) {
                    "groq" -> if (groqKey.isNotBlank()) {
                        attemptedAny = true
                        val modelId = flowPrefs.groqModel.trim().ifBlank { "llama-3.3-70b-versatile" }
                        val raw = postOpenAiChat(
                            url = "https://api.groq.com/openai/v1/chat/completions",
                            apiKey = groqKey,
                            model = modelId,
                            userContent = fullUser,
                            recentTurns = recentTurns
                        )
                        return@runCatching parseStructured(raw, "Groq · ${modelId.substringAfter('/')}")
                    }
                    "gemini" -> if (geminiKey.isNotBlank()) {
                        attemptedAny = true
                        val modelId = flowPrefs.geminiModel.trim().ifBlank { "gemini-2.5-flash" }
                        val raw = postGemini(
                            apiKey = geminiKey,
                            model = modelId,
                            userContent = fullUser,
                            recentTurns = recentTurns
                        )
                        return@runCatching parseStructured(raw, "Gemini · $modelId")
                    }
                    "nvidia" -> if (nvidiaKey.isNotBlank()) {
                        attemptedAny = true
                        val modelId = flowPrefs.nvidiaModel.trim().ifBlank { "meta/llama-3.3-70b-instruct" }
                        val raw = postOpenAiChat(
                            url = "https://integrate.api.nvidia.com/v1/chat/completions",
                            apiKey = nvidiaKey,
                            model = modelId,
                            userContent = fullUser,
                            recentTurns = recentTurns
                        )
                        return@runCatching parseStructured(raw, "NVIDIA · ${modelId.substringAfter('/')}")
                    }
                    "custom" -> if (customUrl.isNotBlank()) {
                        attemptedAny = true
                        val endpoint = if (customUrl.endsWith("/chat/completions")) customUrl else "${customUrl.trimEnd('/')}/chat/completions"
                        val modelId = flowPrefs.customModel.trim().ifBlank { "gpt-4o-mini" }
                        val raw = postOpenAiChat(
                            url = endpoint,
                            apiKey = flowPrefs.customApiKey.trim(),
                            model = modelId,
                            userContent = fullUser,
                            recentTurns = recentTurns
                        )
                        return@runCatching parseStructured(raw, "Custom · $modelId")
                    }
                    "local" -> if (localModel != null) {
                        attemptedAny = true
                        val raw = runLocalMediaPipe(localModel, fullUser)
                        return@runCatching parseStructured(raw, localModel.displayName)
                    }
                }
            } catch (t: Throwable) {
                lastError = t
            }
        }

        if (attemptedAny && lastError != null) {
            error("AI request failed: ${lastError.message ?: "Unknown provider error"}")
        }
        error(
            "No AI provider key or local model configured for '${flowPrefs.provider}'. Add a Groq, Gemini, NVIDIA NIM, or Custom API key — or install a Local Text AI model below in Flow Settings."
        )
    }

    fun testConnection(
        flowPrefs: FlowPrefs,
        appPrefs: AppPrefs,
        installedModels: List<ModelEntry>
    ): Pair<Boolean, String> {
        val startNs = System.nanoTime()
        val res = ask(
            userText = "Say OK.",
            flowPrefs = flowPrefs,
            appPrefs = appPrefs,
            installedModels = installedModels,
            memories = emptyList()
        )
        val ms = (System.nanoTime() - startNs) / 1_000_000L
        return res.fold(
            onSuccess = { true to "${it.providerUsed} ready · ${ms} ms" },
            onFailure = { false to (it.message ?: "Connection failed") }
        )
    }

    fun fetchLiveModels(
        provider: String,
        flowPrefs: FlowPrefs,
        appPrefs: AppPrefs
    ): Result<List<String>> = runCatching {
        val url: String
        val bearer: String
        when (provider) {
            "groq" -> {
                bearer = flowPrefs.groqApiKeyOverride.ifBlank { appPrefs.groqApiKey }.trim()
                if (bearer.isBlank()) error("Enter your Groq API key first.")
                url = "https://api.groq.com/openai/v1/models"
            }
            "nvidia" -> {
                bearer = flowPrefs.nvidiaApiKey.trim()
                if (bearer.isBlank()) error("Enter your NVIDIA NIM API key first.")
                url = "https://integrate.api.nvidia.com/v1/models"
            }
            "gemini" -> {
                val key = flowPrefs.geminiApiKey.trim()
                if (key.isBlank()) error("Enter your Gemini API key first.")
                val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?key=$key").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("User-Agent", "FluentFlow/3.4 (Android)")
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()
                if (code !in 200..299) error("Gemini HTTP $code: ${body.take(140)}")
                val arr = JSONObject(body).optJSONArray("models") ?: JSONArray()
                val ids = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val methods = o.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                        if (methods.contains("generateContent")) {
                            val name = o.optString("name").removePrefix("models/")
                            if (name.isNotBlank()) add(name)
                        }
                    }
                }
                return@runCatching ids.sorted().take(40)
            }
            "custom" -> {
                val base = flowPrefs.customBaseUrl.trim().trimEnd('/')
                if (base.isBlank()) error("Enter your Custom Base URL first.")
                val clean = if (base.endsWith("/chat/completions")) base.removeSuffix("/chat/completions") else base
                url = "$clean/models"
                bearer = flowPrefs.customApiKey.trim()
            }
            else -> error("Select Groq, Gemini, NVIDIA NIM, or Custom first.")
        }

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "FluentFlow/3.4 (Android)")
            setRequestProperty("Accept", "application/json")
            if (bearer.isNotBlank()) setRequestProperty("Authorization", "Bearer $bearer")
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) error("HTTP $code: ${body.take(140)}")
        val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
        val ids = buildList {
            for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id").orEmpty()
                if (id.isNotBlank() && !id.contains("embed", true) && !id.contains("whisper", true)) {
                    add(id)
                }
            }
        }
        ids.sorted().take(60)
    }

    private fun postOpenAiChat(
        url: String,
        apiKey: String,
        model: String,
        userContent: String,
        recentTurns: List<Pair<String, String>> = emptyList()
    ): String {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
        recentTurns.forEach { (r, t) ->
            messages.put(JSONObject().put("role", r).put("content", t))
        }
        messages.put(JSONObject().put("role", "user").put("content", userContent))

        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.25)
            .put("max_tokens", 512)
            .put("messages", messages)
            .toString()

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("User-Agent", "FluentFlow/3.1 (Android)")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json")
            if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val resp = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            val msg = runCatching {
                val jo = JSONObject(resp)
                jo.optJSONObject("error")?.optString("message")?.ifBlank { null }
                    ?: jo.optString("detail").ifBlank { null }
                    ?: jo.optString("message").ifBlank { null }
            }.getOrNull()
            error(msg ?: "HTTP $code: ${resp.take(180)}")
        }
        return JSONObject(resp)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
    }

    private fun postGemini(
        apiKey: String,
        model: String,
        userContent: String,
        recentTurns: List<Pair<String, String>> = emptyList()
    ): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val contents = JSONArray()
        recentTurns.forEach { (r, t) ->
            contents.put(
                JSONObject()
                    .put("role", if (r == "assistant") "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", t)))
            )
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userContent)))
        )
        val primaryBody = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.25))
            .toString()

        fun send(payload: String): Pair<Int, String> {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 30_000
                doOutput = true
                setRequestProperty("User-Agent", "FluentFlow/3.2 (Android)")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(payload.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val resp = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            return code to resp
        }

        var (code, resp) = send(primaryBody)
        // Fallback for Gemini models that reject system_instruction with HTTP 400.
        if (code == 400) {
            val fallbackBody = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", "$systemPrompt\n\nUser: $userContent")))
                    )
                )
                .toString()
            val retry = send(fallbackBody)
            code = retry.first
            resp = retry.second
        }
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(resp).optJSONObject("error")?.optString("message") }.getOrNull()
            error(msg?.ifBlank { null } ?: "Gemini HTTP $code: ${resp.take(180)}")
        }
        return JSONObject(resp)
            .getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
            .trim()
    }

    private fun runLocalMediaPipe(model: ModelEntry, userContent: String): String {
        val file = installer.modelFile(model) ?: error("Model file not found for ${model.displayName}.")
        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(file.absolutePath)
            .setMaxTokens(384)
            .setPreferredBackend(LlmInference.Backend.CPU)
            .build()
        val llm = LlmInference.createFromOptions(context, options)
        return try {
            llm.generateResponse("$systemPrompt\n\nUser: $userContent\nJSON:").orEmpty().trim()
        } finally {
            runCatching { llm.close() }
        }
    }

    private fun parseStructured(raw: String, providerUsed: String): FlowBrainResponse {
        val cleaned = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val jsonStr = run {
            val s = cleaned.indexOf('{')
            val e = cleaned.lastIndexOf('}')
            if (s >= 0 && e > s) cleaned.substring(s, e + 1) else cleaned
        }
        return runCatching {
            val obj = JSONObject(jsonStr)
            val reply = obj.optString("reply", "").ifBlank { cleaned }
            val arr = obj.optJSONArray("actions") ?: JSONArray()
            val actions = buildList {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val name = a.optString("action")
                    if (name.isBlank()) continue
                    val po = a.optJSONObject("params")
                    val params = buildMap {
                        if (po != null) {
                            po.keys().forEach { k -> put(k, po.optString(k)) }
                        }
                    }
                    val mustConfirm = a.optBoolean("requires_confirm", false) || name == "call" || name == "sms"
                    add(
                        FlowAction(
                            action = name,
                            params = params,
                            requiresConfirm = mustConfirm,
                            speak = a.optString("speak", reply)
                        )
                    )
                }
            }
            FlowBrainResponse(reply = reply, actions = actions, providerUsed = providerUsed)
        }.getOrElse {
            FlowBrainResponse(reply = cleaned.ifBlank { "Done." }, actions = emptyList(), providerUsed = providerUsed)
        }
    }
}
