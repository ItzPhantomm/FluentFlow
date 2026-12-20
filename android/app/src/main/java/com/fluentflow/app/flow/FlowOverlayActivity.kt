package com.fluentflow.app.flow

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fluentflow.app.audio.CloudWhisperController
import com.fluentflow.app.audio.RemoteSttProvider
import com.fluentflow.app.audio.SpeechController
import com.fluentflow.app.audio.WhisperController
import com.fluentflow.app.core.NativeBridge
import com.fluentflow.app.data.AppRepository
import com.fluentflow.app.model.ModelInstaller
import com.fluentflow.app.overlay.FluentAccessibilityService
import com.fluentflow.app.ui.screens.FlowScreen
import com.fluentflow.app.ui.theme.FluentFlowTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Translucent bottom-sheet overlay activity for Flow.
 * Summoned by long-pressing the Floating Pill or via Android's ACTION_ASSIST gesture.
 */
class FlowOverlayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val repo = remember { AppRepository(this) }
            val installer = remember { ModelInstaller(this) }
            val executor = remember { FlowActionExecutor(this, repo) }
            val brain = remember { FlowBrain(this, installer) }
            val speaker = remember { FlowSpeaker(this) }
            val scope = rememberCoroutineScope()

            var appPrefs by remember { mutableStateOf(repo.loadPrefs()) }
            var flowPrefs by remember { mutableStateOf(repo.loadFlowPrefs()) }
            var memories by remember { mutableStateOf(repo.loadFlowMemory()) }
            var messages by remember { mutableStateOf<List<FlowMessage>>(emptyList()) }
            var listening by remember { mutableStateOf(false) }
            var thinking by remember { mutableStateOf(false) }
            var amplitude by remember { mutableFloatStateOf(0f) }
            var partial by remember { mutableStateOf("") }

            fun executeActions(actions: List<FlowAction>) {
                for (act in actions) {
                    if (act.requiresConfirm && flowPrefs.confirmSensitive) {
                        messages = messages + FlowMessage(
                            id = UUID.randomUUID().toString(),
                            role = "action",
                            text = act.speak.ifBlank { "Confirm ${act.action}?" },
                            badge = "Confirm ${act.action}",
                            pendingAction = act
                        )
                        if (flowPrefs.ttsEnabled && act.speak.isNotBlank()) speaker.speak(act.speak)
                    } else {
                        val res = executor.execute(act)
                        memories = repo.loadFlowMemory()
                        messages = messages + FlowMessage(
                            id = UUID.randomUUID().toString(),
                            role = "action",
                            text = res.detail,
                            badge = res.title,
                            actionOk = res.ok
                        )
                        if (flowPrefs.ttsEnabled && res.speak.isNotBlank()) speaker.speak(res.speak)
                    }
                }
            }

            fun handleQuery(text: String, attachScreen: Boolean) {
                val clean = text.trim()
                if (clean.isEmpty()) return
                appPrefs = repo.loadPrefs()
                flowPrefs = repo.loadFlowPrefs()
                memories = repo.loadFlowMemory()
                messages = messages + FlowMessage(UUID.randomUUID().toString(), "user", clean)

                val instant = NativeBridge.parseIntent(clean)
                if (instant.matched && instant.actions.isNotEmpty() && !attachScreen) {
                    executeActions(instant.actions)
                    return
                }

                thinking = true
                val screenText = if (attachScreen) FluentAccessibilityService.instance?.captureScreenText().orEmpty() else ""
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        brain.ask(clean, flowPrefs, appPrefs, NativeBridge.models(), memories, screenText)
                    }
                    thinking = false
                    result.onSuccess { resp ->
                        if (resp.reply.isNotBlank()) {
                            messages = messages + FlowMessage(
                                id = UUID.randomUUID().toString(),
                                role = "assistant",
                                text = resp.reply,
                                badge = resp.providerUsed,
                                reasoning = resp.reasoning,
                                thinkingMs = resp.thinkingMs
                            )
                            if (flowPrefs.ttsEnabled && resp.actions.isEmpty()) speaker.speak(resp.reply)
                        }
                        if (resp.actions.isNotEmpty()) executeActions(resp.actions)
                    }.onFailure { err ->
                        messages = messages + FlowMessage(
                            id = UUID.randomUUID().toString(),
                            role = "action",
                            text = err.message ?: "Unable to reach AI brain.",
                            badge = "Flow Brain",
                            actionOk = false
                        )
                    }
                }
            }

            val speech = remember {
                SpeechController(
                    context = this,
                    onPartial = { partial = it },
                    onFinal = { raw -> partial = ""; handleQuery(raw, false) },
                    onAmplitude = { amplitude = it },
                    onState = { listening = it },
                    onError = { err ->
                        listening = false
                        partial = ""
                        messages = messages + FlowMessage(UUID.randomUUID().toString(), "action", err, badge = "Voice", actionOk = false)
                    }
                )
            }
            val whisper = remember {
                WhisperController(
                    context = this,
                    onPartial = { partial = it },
                    onFinal = { raw -> partial = ""; handleQuery(raw, false) },
                    onAmplitude = { amplitude = it },
                    onState = { listening = it },
                    onError = { err ->
                        listening = false
                        partial = ""
                        messages = messages + FlowMessage(UUID.randomUUID().toString(), "action", err, badge = "Whisper", actionOk = false)
                    }
                )
            }
            val cloudStt = remember {
                CloudWhisperController(
                    context = this,
                    onPartial = { partial = it },
                    onFinal = { raw -> partial = ""; handleQuery(raw, false) },
                    onAmplitude = { amplitude = it },
                    onState = { listening = it },
                    onError = { err ->
                        listening = false
                        partial = ""
                        messages = messages + FlowMessage(UUID.randomUUID().toString(), "action", err, badge = "STT", actionOk = false)
                    }
                )
            }

            DisposableEffect(Unit) {
                onDispose {
                    speech.stop()
                    whisper.release()
                    cloudStt.stop()
                    speaker.release()
                }
            }

            FluentFlowTheme(themeMode = appPrefs.themeMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { finish() }
                        ),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                        color = MaterialTheme.colorScheme.background,
                        tonalElevation = 8.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(0.76f)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        FlowScreen(
                            messages = messages,
                            flowPrefs = flowPrefs,
                            memories = memories,
                            listening = listening,
                            thinking = thinking,
                            amplitude = amplitude,
                            partialTranscript = partial,
                            compactMode = true,
                            onFlowPrefsChange = {
                                flowPrefs = it
                                repo.saveFlowPrefs(it)
                            },
                            onDeleteMemory = { k ->
                                val next = memories.filterNot { it.key == k }
                                memories = next
                                repo.saveFlowMemory(next)
                            },
                            onSubmitText = { t, scr -> handleQuery(t, scr) },
                            onToggleMic = {
                                if (listening) {
                                    speech.stop(); whisper.stop(); cloudStt.stop()
                                    return@FlowScreen
                                }
                                if (ContextCompat.checkSelfPermission(this@FlowOverlayActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                    messages = messages + FlowMessage(UUID.randomUUID().toString(), "action", "Grant microphone permission in FluentFlow first.", badge = "Permission", actionOk = false)
                                    return@FlowScreen
                                }
                                appPrefs = repo.loadPrefs()
                                val terms = repo.loadTerms().map { it.replacement }
                                when (appPrefs.speechEngine) {
                                    "vps" -> cloudStt.start(RemoteSttProvider.VPS, appPrefs.vpsEndpointUrl, appPrefs.apiKey, appPrefs.pauseSeconds, appPrefs.speechLanguage)
                                    "cloudflare" -> cloudStt.start(RemoteSttProvider.CLOUDFLARE, appPrefs.cloudflareWorkerUrl, appPrefs.apiKey, appPrefs.pauseSeconds, appPrefs.speechLanguage)
                                    "groq" -> cloudStt.start(RemoteSttProvider.GROQ, "", appPrefs.groqApiKey, appPrefs.pauseSeconds, appPrefs.speechLanguage)
                                    "whisper" -> {
                                        val model = NativeBridge.models().find { it.id == appPrefs.activeWhisperModelId && it.category == "stt" }
                                        val file = model?.let { installer.modelFile(it) }
                                        if (model != null && file != null && installer.isInstalled(model)) whisper.start(file, appPrefs.pauseSeconds, appPrefs.speechLanguage)
                                        else speech.start(appPrefs.offlineOnly, appPrefs.pauseSeconds, appPrefs.speechLanguage, terms)
                                    }
                                    else -> speech.start(appPrefs.offlineOnly, appPrefs.pauseSeconds, appPrefs.speechLanguage, terms)
                                }
                            },
                            onConfirmAction = { msg, act ->
                                val res = executor.execute(act)
                                memories = repo.loadFlowMemory()
                                messages = messages.map {
                                    if (it.id == msg.id) it.copy(pendingAction = null, actionOk = res.ok, badge = res.title, text = res.detail)
                                    else it
                                }
                                if (flowPrefs.ttsEnabled && res.speak.isNotBlank()) speaker.speak(res.speak)
                            },
                            onCancelAction = { msg ->
                                messages = messages.map {
                                    if (it.id == msg.id) it.copy(pendingAction = null, actionOk = false, badge = "Cancelled", text = "Action cancelled.")
                                    else it
                                }
                            },
                            onClearChat = { messages = emptyList() },
                            onTestBrain = { cb ->
                                scope.launch {
                                    val (ok, msg) = withContext(Dispatchers.IO) {
                                        brain.testConnection(repo.loadFlowPrefs(), repo.loadPrefs(), NativeBridge.models())
                                    }
                                    cb(ok, msg)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
