package com.fluentflow.app.flow

data class FlowAction(
    val action: String,
    val params: Map<String, String> = emptyMap(),
    val requiresConfirm: Boolean = false,
    val speak: String = ""
)

data class IntentBatch(
    val matched: Boolean,
    val actions: List<FlowAction>
)

data class FlowMemoryItem(
    val key: String,
    val value: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class FlowPrefs(
    val provider: String = "auto", // auto | groq | gemini | nvidia | custom | local
    val ttsEnabled: Boolean = false, // muted by default per user choice
    val confirmSensitive: Boolean = true,
    val groqApiKeyOverride: String = "",
    val groqModel: String = "llama-3.3-70b-versatile",
    val geminiApiKey: String = "",
    val geminiModel: String = "gemini-2.5-flash",
    val nvidiaApiKey: String = "",
    val nvidiaModel: String = "meta/llama-3.3-70b-instruct",
    val customBaseUrl: String = "",
    val customApiKey: String = "",
    val customModel: String = "gpt-4o-mini",
    val wakeWordEnabled: Boolean = false,
    val wakeKeyword: String = "Hey Flow",
    val voiceMatchStrictness: String = "balanced", // strict | balanced | relaxed
    val voiceprintCount: Int = 0,
    val reasoningEffort: String = "medium" // off | low | medium | high
)

data class FlowMessage(
    val id: String,
    val role: String, // user | assistant | action
    val text: String,
    val badge: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val pendingAction: FlowAction? = null,
    val actionOk: Boolean? = null,
    val reasoning: String = "",
    val thinkingMs: Long = 0L
)

data class FlowExecutionResult(
    val ok: Boolean,
    val title: String,
    val detail: String,
    val speak: String
)

data class FlowBrainResponse(
    val reply: String,
    val actions: List<FlowAction> = emptyList(),
    val providerUsed: String = "",
    val reasoning: String = "",
    val thinkingMs: Long = 0L
)
