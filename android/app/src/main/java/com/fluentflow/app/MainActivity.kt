package com.fluentflow.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fluentflow.app.audio.CloudWhisperController
import com.fluentflow.app.audio.RemoteSttProvider
import com.fluentflow.app.audio.SpeechController
import com.fluentflow.app.audio.WhisperController
import com.fluentflow.app.core.DictTerm
import com.fluentflow.app.core.ModelEntry
import com.fluentflow.app.core.NativeBridge
import com.fluentflow.app.data.AppRepository
import com.fluentflow.app.data.ClipItem
import com.fluentflow.app.flow.FlowAction
import com.fluentflow.app.flow.FlowActionExecutor
import com.fluentflow.app.flow.FlowBrain
import com.fluentflow.app.flow.FlowMessage
import com.fluentflow.app.flow.FlowSpeaker
import com.fluentflow.app.model.DownloadProgress
import com.fluentflow.app.model.ModelInstaller
import com.fluentflow.app.overlay.FloatingBubbleService
import com.fluentflow.app.overlay.FluentAccessibilityService
import com.fluentflow.app.ui.screens.DictateScreen
import com.fluentflow.app.ui.screens.DictionaryScreen
import com.fluentflow.app.ui.screens.FlowScreen
import com.fluentflow.app.ui.screens.HistoryScreen
import com.fluentflow.app.ui.screens.PaperScreen
import com.fluentflow.app.ui.screens.SettingsScreen
import com.fluentflow.app.ui.components.StartupSplash
import com.fluentflow.app.ui.components.UpdateDialog
import com.fluentflow.app.ui.components.WelcomeDialog
import com.fluentflow.app.ui.screens.OnboardingScreen
import com.fluentflow.app.ui.theme.FluentFlowTheme
import com.fluentflow.app.update.AppUpdater
import com.fluentflow.app.update.ReleaseInfo
import com.fluentflow.app.update.UpdateDownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialAction = intent?.action ?: intent?.getStringExtra(EXTRA_ACTION)
        setContent {
            val context = LocalContext.current
            val repo = remember { AppRepository(context) }
            var themeMode by remember { mutableStateOf(repo.loadPrefs().themeMode) }
            FluentFlowTheme(themeMode = themeMode) {
                var showSplash by remember { mutableStateOf(true) }
                Box {
                    FluentFlowRoot(
                        initialAction = initialAction,
                        onThemeChanged = { themeMode = it }
                    )
                    if (showSplash) {
                        StartupSplash(onFinished = { showSplash = false })
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_ACTION = "extra_action"
        const val ACTION_DICTATE = "com.fluentflow.app.ACTION_DICTATE"
        const val ACTION_TOGGLE_PILL = "com.fluentflow.app.ACTION_TOGGLE_PILL"
        const val ACTION_SWITCH_IME = "com.fluentflow.app.ACTION_SWITCH_IME"
        const val ACTION_OPEN_SETTINGS = "com.fluentflow.app.ACTION_OPEN_SETTINGS"
    }
}

@Composable
private fun FluentFlowRoot(
    initialAction: String? = null,
    onThemeChanged: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val repo = remember { AppRepository(context) }
    val installer = remember { ModelInstaller(context) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(0) }
    var prefs by remember { mutableStateOf(repo.loadPrefs()) }
    var flowPrefs by remember { mutableStateOf(repo.loadFlowPrefs()) }
    var flowMemories by remember { mutableStateOf(repo.loadFlowMemory()) }
    var flowMessages by remember { mutableStateOf<List<FlowMessage>>(emptyList()) }
    var flowThinking by remember { mutableStateOf(false) }
    var flowLiveVoice by remember { mutableStateOf(false) }
    val flowExecutor = remember { FlowActionExecutor(context, repo) }
    val flowBrain = remember { FlowBrain(context, installer) }
    val flowSpeaker = remember { FlowSpeaker(context) }
    var flowVoiceDispatch by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var terms by remember { mutableStateOf(repo.loadTerms()) }
    var clips by remember { mutableStateOf(repo.loadHistory()) }
    var paperDrafts by remember { mutableStateOf(repo.loadPaperDrafts()) }
    var showPaper by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(repo.loadStats()) }
    var rawText by remember { mutableStateOf("") }
    var aiOverrideText by remember { mutableStateOf<String?>(null) }
    var listening by remember { mutableStateOf(false) }
    var polishing by remember { mutableStateOf(false) }
    var amplitude by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("") }

    val models = remember { NativeBridge.models() }
    var modelRefreshTick by remember { mutableIntStateOf(0) }
    var downloadState by remember { mutableStateOf<DownloadProgress?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    var accessibilityEnabled by remember { mutableStateOf(FluentAccessibilityService.isEnabled(context)) }
    var overlayEnabled by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var bubbleRunning by remember { mutableStateOf(FloatingBubbleService.isRunning) }

    // Skip onboarding automatically when everything is already granted.
    val allPermissionsReady = micGranted && overlayEnabled && accessibilityEnabled
    var showOnboarding by remember {
        mutableStateOf(!prefs.onboardingDone && !allPermissionsReady)
    }
    var showWelcomeDialog by remember {
        mutableStateOf(prefs.showWelcomePopup && !(!prefs.onboardingDone && !allPermissionsReady))
    }

    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf("") }
    var updateDownload by remember { mutableStateOf(UpdateDownloadState()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityEnabled = FluentAccessibilityService.isEnabled(context)
                overlayEnabled = Settings.canDrawOverlays(context)
                micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                bubbleRunning = FloatingBubbleService.isRunning
                if (micGranted && overlayEnabled && accessibilityEnabled && showOnboarding) {
                    prefs = prefs.copy(onboardingDone = true)
                    repo.savePrefs(prefs)
                    showOnboarding = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            installer.release()
        }
    }

    val installedIds = remember(modelRefreshTick, models) {
        models.filter { installer.isInstalled(it) }.map { it.id }.toSet()
    }
    val installedSizes = remember(modelRefreshTick, models) {
        models.associate { it.id to installer.installedSizeMb(it) }
    }

    val rustOutput = remember(rawText, prefs.activeStyle, prefs.fillerLevel, terms) {
        NativeBridge.polish(
            rawText = rawText,
            styleId = prefs.activeStyle,
            fillerLevel = prefs.fillerLevel,
            terms = terms,
            appPackage = FluentAccessibilityService.lastAppPackage
        )
    }
    val displayedText = aiOverrideText ?: rustOutput.polishedText

    LaunchedEffect(rawText, prefs.activeStyle, prefs.activeModelId) {
        aiOverrideText = null
    }

    fun copyText(text: String) {
        if (text.isBlank()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("FluentFlow", text))
        scope.launch { snackbar.showSnackbar("Copied to clipboard") }
    }

    val exportHistoryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val md = buildString {
                    appendLine("# FluentFlow Dictation History")
                    appendLine()
                    clips.forEach { c ->
                        appendLine("## ${c.styleId} · ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(c.createdAt))}")
                        appendLine()
                        appendLine(c.polished)
                        appendLine()
                    }
                }
                context.contentResolver.openOutputStream(uri)?.use { it.write(md.toByteArray()) }
                scope.launch { snackbar.showSnackbar("History exported (${clips.size} clips)") }
            }.onFailure {
                scope.launch { snackbar.showSnackbar("Export failed: ${it.message}") }
            }
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val json = repo.exportBackupJson(includeKeys = false)
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                scope.launch { snackbar.showSnackbar("Backup exported (API keys excluded)") }
            }.onFailure {
                scope.launch { snackbar.showSnackbar("Backup failed: ${it.message}") }
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                repo.importBackupJson(raw).onSuccess { msg ->
                    prefs = repo.loadPrefs()
                    terms = repo.loadTerms()
                    onThemeChanged(prefs.themeMode)
                    scope.launch { snackbar.showSnackbar(msg) }
                }.onFailure {
                    scope.launch { snackbar.showSnackbar("Invalid backup file") }
                }
            }.onFailure {
                scope.launch { snackbar.showSnackbar("Restore failed: ${it.message}") }
            }
        }
    }

    LaunchedEffect(initialAction) {
        when (initialAction) {
            MainActivity.ACTION_OPEN_SETTINGS -> tab = 4
            MainActivity.ACTION_TOGGLE_PILL -> {
                if (Settings.canDrawOverlays(context)) {
                    if (FloatingBubbleService.isRunning) {
                        FloatingBubbleService.stop(context)
                        bubbleRunning = false
                        prefs = prefs.copy(bubbleEnabled = false)
                    } else {
                        FloatingBubbleService.start(context)
                        bubbleRunning = true
                        prefs = prefs.copy(bubbleEnabled = true)
                    }
                    repo.savePrefs(prefs)
                } else {
                    tab = 4
                }
            }
            MainActivity.ACTION_SWITCH_IME -> {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.showInputMethodPicker()
            }
            MainActivity.ACTION_DICTATE -> {
                tab = 0
            }
        }
    }

    fun saveClip(raw: String, polished: String) {
        if (polished.isBlank()) return
        val item = ClipItem(
            id = UUID.randomUUID().toString(),
            raw = raw,
            polished = polished,
            styleId = prefs.activeStyle,
            createdAt = System.currentTimeMillis()
        )
        clips = listOf(item) + clips
        repo.saveHistory(clips)
    }

    fun runActiveModelPolish(finalRaw: String) {
        if (tab == 1) {
            flowVoiceDispatch?.invoke(finalRaw)
            return
        }
        val out = NativeBridge.polish(
            finalRaw,
            prefs.activeStyle,
            prefs.fillerLevel,
            terms,
            FluentAccessibilityService.lastAppPackage
        )
        val base = out.polishedText
        repo.recordDictationStat(out.wordCountPolished, out.fillersRemoved, out.latencyMicros)
        stats = repo.loadStats()
        val activeModel = models.find { it.id == prefs.activeModelId }

        val shouldRunLocalFile = prefs.unifiedPipeline &&
            activeModel != null &&
            activeModel.category == "text" &&
            installer.isInstalled(activeModel)
        val shouldRunEndpoint = prefs.unifiedPipeline && prefs.localEndpointUrl.isNotBlank()

        if (!shouldRunLocalFile && !shouldRunEndpoint) {
            if (prefs.autoCopy && base.isNotBlank()) copyText(base)
            saveClip(finalRaw, base)
            return
        }

        polishing = true
        status = if (shouldRunLocalFile) "Polishing with ${activeModel!!.displayName}…" else "Polishing with local endpoint…"
        val prompt = NativeBridge.gemmaPrompt(
            prefs.activeStyle,
            finalRaw,
            terms.map { it.replacement }
        )
        scope.launch {
            val result = if (shouldRunLocalFile) {
                installer.generateWithInstalledModel(activeModel!!, prompt)
            } else {
                installer.generateWithEndpoint(prefs.localEndpointUrl, prompt)
            }
            val finalOutput = result.getOrElse {
                status = "Model fallback → Rust (${it.message})"
                base
            }.ifBlank { base }
            aiOverrideText = finalOutput
            polishing = false
            if (result.isSuccess) status = ""
            if (prefs.autoCopy && finalOutput.isNotBlank()) copyText(finalOutput)
            saveClip(finalRaw, finalOutput)
        }
    }

    val speech = remember {
        SpeechController(
            context = context,
            onPartial = { partial ->
                rawText = partial
                status = "Listening…"
            },
            onFinal = { finalText ->
                rawText = finalText
                status = ""
                runActiveModelPolish(finalText)
            },
            onAmplitude = { amplitude = it },
            onState = { listening = it },
            onError = { status = it }
        )
    }

    val whisper = remember {
        WhisperController(
            context = context,
            onPartial = { partial -> status = partial },
            onFinal = { finalText ->
                rawText = finalText
                status = ""
                runActiveModelPolish(finalText)
            },
            onAmplitude = { amplitude = it },
            onState = { listening = it },
            onError = { status = it }
        )
    }

    val cloudStt = remember {
        CloudWhisperController(
            context = context,
            onPartial = { partial -> status = partial },
            onFinal = { finalText ->
                rawText = finalText
                status = ""
                runActiveModelPolish(finalText)
            },
            onAmplitude = { amplitude = it },
            onState = { listening = it },
            onError = { status = it }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            speech.stop()
            whisper.release()
            cloudStt.stop()
        }
    }

    // Automatically check for GitHub updates once on startup after onboarding.
    LaunchedEffect(showOnboarding) {
        if (!showOnboarding) {
            runCatching {
                val res = AppUpdater.checkLatestRelease(AppUpdater.DEFAULT_REPO, BuildConfig.VERSION_NAME)
                res.getOrNull()?.let { release ->
                    availableRelease = release
                    updateDownload = UpdateDownloadState()
                }
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
        if (granted && !showOnboarding) {
            speech.start(prefs.offlineOnly, prefs.pauseSeconds, prefs.speechLanguage, terms.map { it.replacement })
        } else if (!granted) {
            status = "Microphone permission denied"
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val res = installer.importFromUri(uri)
            modelRefreshTick++
            snackbar.showSnackbar(
                if (res.isSuccess) "Imported ${res.getOrNull()?.name}"
                else "Import failed: ${res.exceptionOrNull()?.message}"
            )
        }
    }

    fun startActiveSpeech() {
        when (prefs.speechEngine) {
            "vps" -> {
                cloudStt.start(
                    provider = RemoteSttProvider.VPS,
                    endpointUrl = prefs.vpsEndpointUrl,
                    apiKey = prefs.apiKey,
                    pauseSeconds = prefs.pauseSeconds,
                    languageTag = prefs.speechLanguage
                )
            }
            "cloudflare" -> {
                cloudStt.start(
                    provider = RemoteSttProvider.CLOUDFLARE,
                    endpointUrl = prefs.cloudflareWorkerUrl,
                    apiKey = prefs.apiKey,
                    pauseSeconds = prefs.pauseSeconds,
                    languageTag = prefs.speechLanguage
                )
            }
            "groq" -> {
                cloudStt.start(
                    provider = RemoteSttProvider.GROQ,
                    endpointUrl = "",
                    apiKey = prefs.groqApiKey,
                    pauseSeconds = prefs.pauseSeconds,
                    languageTag = prefs.speechLanguage
                )
            }
            "whisper" -> {
                val sttModel = models.find { it.id == prefs.activeWhisperModelId && it.category == "stt" }
                val file = sttModel?.let { installer.modelFile(it) }
                if (sttModel != null && file != null && installer.isInstalled(sttModel)) {
                    whisper.start(file, prefs.pauseSeconds, prefs.speechLanguage)
                } else {
                    status = "Install a Whisper model in Models first (falling back to Android STT)."
                    speech.start(prefs.offlineOnly, prefs.pauseSeconds, prefs.speechLanguage, terms.map { it.replacement })
                }
            }
            else -> {
                speech.start(prefs.offlineOnly, prefs.pauseSeconds, prefs.speechLanguage, terms.map { it.replacement })
            }
        }
    }

    fun toggleMic() {
        if (listening) {
            speech.stop()
            whisper.stop()
            cloudStt.stop()
            status = ""
            return
        }
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) startActiveSpeech()
        else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun startModelDownload(entry: ModelEntry) {
        cancelFlag.set(false)
        downloadState = DownloadProgress(entry.id, 0L, entry.sizeMb * 1024L * 1024L)
        scope.launch {
            val res = installer.download(
                entry = entry,
                hfToken = prefs.hfToken,
                isCancelled = { cancelFlag.get() },
                onProgress = { downloadState = it }
            )
            modelRefreshTick++
            if (res.isSuccess) {
                prefs = prefs.copy(activeModelId = entry.id)
                repo.savePrefs(prefs)
                snackbar.showSnackbar("${entry.displayName} installed & activated")
            }
        }
    }

    fun checkForUpdates() {
        checkingUpdate = true
        updateStatus = ""
        scope.launch {
            val res = AppUpdater.checkLatestRelease(AppUpdater.DEFAULT_REPO, BuildConfig.VERSION_NAME)
            checkingUpdate = false
            res.onSuccess { release ->
                if (release != null) {
                    availableRelease = release
                    updateDownload = UpdateDownloadState()
                    updateStatus = "Update found: ${release.tagName}"
                } else {
                    updateStatus = "You're on the latest version (v${BuildConfig.VERSION_NAME})."
                }
            }.onFailure { err ->
                updateStatus = err.message ?: "Update check failed."
            }
        }
    }

    if (showOnboarding) {
        OnboardingScreen(
            micGranted = micGranted,
            overlayGranted = overlayEnabled,
            accessibilityGranted = accessibilityEnabled,
            selectedLanguage = prefs.speechLanguage,
            onRequestMic = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            onOpenOverlaySettings = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            },
            onOpenAccessibilitySettings = {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            onSelectLanguage = {
                prefs = prefs.copy(speechLanguage = it)
                repo.savePrefs(prefs)
            },
            onFinish = {
                prefs = prefs.copy(onboardingDone = true)
                repo.savePrefs(prefs)
                showOnboarding = false
            }
        )
        return
    }

    availableRelease?.let { release ->
        UpdateDialog(
            currentVersion = BuildConfig.VERSION_NAME,
            release = release,
            downloadState = updateDownload,
            onUpdateNow = {
                updateDownload = UpdateDownloadState(downloading = true, totalBytes = release.apkSizeBytes)
                scope.launch {
                    AppUpdater.downloadAndInstallApk(context, release) { progress ->
                        updateDownload = progress
                    }
                }
            },
            onViewOnGitHub = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)))
                }
            },
            onDismiss = {
                availableRelease = null
                updateDownload = UpdateDownloadState()
            }
        )
    }

    val isCloudEngine = prefs.speechEngine in setOf("vps", "cloudflare", "groq")
    val activeLabel = when {
        prefs.speechEngine == "vps" -> "VPS Whisper"
        prefs.speechEngine == "cloudflare" -> "Cloudflare"
        prefs.speechEngine == "groq" -> "Groq Turbo"
        prefs.speechEngine == "whisper" && installedIds.contains(prefs.activeWhisperModelId) -> "Whisper Local"
        !prefs.unifiedPipeline -> if (NativeBridge.isNativeLoaded) "Rust v${NativeBridge.engineVersion()}" else "Local"
        installedIds.contains(prefs.activeModelId) && prefs.activeModelId != "fluentflow-rust-fast" -> "Unified AI"
        else -> "Rust + Voice"
    }

    fun executeFlowActions(actions: List<FlowAction>) {
        for (act in actions) {
            if (act.requiresConfirm && flowPrefs.confirmSensitive) {
                flowMessages = flowMessages + FlowMessage(
                    id = UUID.randomUUID().toString(),
                    role = "action",
                    text = act.speak.ifBlank { "Confirm ${act.action}?" },
                    badge = "Confirm ${act.action}",
                    pendingAction = act
                )
                if (flowPrefs.ttsEnabled && act.speak.isNotBlank()) flowSpeaker.speak(act.speak)
            } else {
                val res = flowExecutor.execute(act)
                flowMemories = repo.loadFlowMemory()
                flowMessages = flowMessages + FlowMessage(
                    id = UUID.randomUUID().toString(),
                    role = "action",
                    text = res.detail,
                    badge = res.title,
                    actionOk = res.ok
                )
                if (flowPrefs.ttsEnabled && res.speak.isNotBlank()) flowSpeaker.speak(res.speak)
            }
        }
    }

    fun handleFlowQuery(text: String, attachScreen: Boolean) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        flowMessages = flowMessages + FlowMessage(UUID.randomUUID().toString(), "user", clean)

        val instant = NativeBridge.parseIntent(clean)
        if (instant.matched && instant.actions.isNotEmpty() && !attachScreen) {
            executeFlowActions(instant.actions)
            return
        }

        flowThinking = true
        val screenText = if (attachScreen) FluentAccessibilityService.instance?.captureScreenText().orEmpty() else ""
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                flowBrain.ask(clean, flowPrefs, prefs, models, flowMemories, screenText, history = flowMessages)
            }
            flowThinking = false
            result.onSuccess { resp ->
                if (resp.reply.isNotBlank()) {
                    flowMessages = flowMessages + FlowMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        text = resp.reply,
                        badge = resp.providerUsed,
                        reasoning = resp.reasoning,
                        thinkingMs = resp.thinkingMs
                    )
                    if (flowLiveVoice && resp.actions.isEmpty()) {
                        flowSpeaker.speak(resp.reply) {
                            if (flowLiveVoice && !listening) {
                                rawText = ""
                                toggleMic()
                            }
                        }
                    } else if (flowPrefs.ttsEnabled && resp.actions.isEmpty()) {
                        flowSpeaker.speak(resp.reply)
                    }
                }
                if (resp.actions.isNotEmpty()) executeFlowActions(resp.actions)
            }.onFailure { err ->
                flowMessages = flowMessages + FlowMessage(
                    id = UUID.randomUUID().toString(),
                    role = "action",
                    text = err.message ?: "Unable to reach AI brain.",
                    badge = "Flow Brain",
                    actionOk = false
                )
            }
        }
    }

    DisposableEffect(Unit) {
        flowVoiceDispatch = { spoken -> handleFlowQuery(spoken, false) }
        onDispose {
            flowVoiceDispatch = null
            flowSpeaker.release()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { showPaper = false; tab = 0 },
                    icon = { Icon(Icons.Rounded.Mic, contentDescription = null) },
                    label = { Text("Dictate") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { showPaper = false; tab = 1 },
                    icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                    label = { Text("Flow") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { showPaper = false; tab = 2 },
                    icon = { Icon(Icons.Rounded.Book, contentDescription = null) },
                    label = { Text("Words") }
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { showPaper = false; tab = 3 },
                    icon = { Icon(Icons.Rounded.History, contentDescription = null) },
                    label = { Text("History") }
                )
                NavigationBarItem(
                    selected = tab == 4,
                    onClick = { showPaper = false; tab = 4 },
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                    label = { Text("Settings") }
                )
            }
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                val forward = targetState > initialState
                val enter = slideInHorizontally(tween(240)) { if (forward) it / 5 else -it / 5 } + fadeIn(tween(200))
                val exit = slideOutHorizontally(tween(200)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(150))
                enter togetherWith exit
            },
            modifier = Modifier.padding(innerPadding),
            label = "tabTransition"
        ) { activeTab ->
            Box {
                when (activeTab) {
                    0 -> DictateScreen(
                        rawText = rawText,
                        output = rustOutput,
                        displayedText = displayedText,
                        activeStyle = prefs.activeStyle,
                        listening = listening,
                        polishing = polishing,
                        amplitude = amplitude,
                        statusMessage = status,
                        offlineLabel = activeLabel,
                        onRawChange = { rawText = it },
                        onStyleSelect = {
                            prefs = prefs.copy(activeStyle = it)
                            repo.savePrefs(prefs)
                        },
                        onToggleListen = ::toggleMic,
                        onCopy = ::copyText,
                        onSaveClip = {
                            saveClip(rustOutput.rawText, displayedText)
                            scope.launch { snackbar.showSnackbar("Saved to history") }
                        },
                        onClear = {
                            rawText = ""
                            aiOverrideText = null
                            status = ""
                        },
                        exactWording = prefs.preserveExactWording,
                        onToggleExactWording = {
                            prefs = prefs.copy(preserveExactWording = !prefs.preserveExactWording)
                            repo.savePrefs(prefs)
                        },
                        lastRetainedText = prefs.lastRetainedText,
                        onPasteAgain = {
                            val retained = repo.loadPrefs().lastRetainedText
                            if (retained.isNotBlank()) copyText(retained)
                        },
                        onOpenPaper = { showPaper = true },
                        isCloudEngine = isCloudEngine
                    )
                    1 -> FlowScreen(
                        messages = flowMessages,
                        flowPrefs = flowPrefs,
                        memories = flowMemories,
                        listening = listening,
                        thinking = flowThinking,
                        amplitude = amplitude,
                        partialTranscript = rawText,
                        onFlowPrefsChange = {
                            flowPrefs = it
                            repo.saveFlowPrefs(it)
                        },
                        onDeleteMemory = { k ->
                            val next = flowMemories.filterNot { it.key == k }
                            flowMemories = next
                            repo.saveFlowMemory(next)
                        },
                        onSubmitText = { t, scr -> handleFlowQuery(t, scr) },
                        onToggleMic = {
                            if (listening) {
                                toggleMic()
                            } else {
                                rawText = ""
                                toggleMic()
                            }
                        },
                        onConfirmAction = { msg, act ->
                            val res = flowExecutor.execute(act)
                            flowMemories = repo.loadFlowMemory()
                            flowMessages = flowMessages.map {
                                if (it.id == msg.id) it.copy(pendingAction = null, actionOk = res.ok, badge = res.title, text = res.detail)
                                else it
                            }
                            if (flowPrefs.ttsEnabled && res.speak.isNotBlank()) flowSpeaker.speak(res.speak)
                        },
                        onCancelAction = { msg ->
                            flowMessages = flowMessages.map {
                                if (it.id == msg.id) it.copy(pendingAction = null, actionOk = false, badge = "Cancelled", text = "Action cancelled.")
                                else it
                            }
                        },
                        onClearChat = { flowMessages = emptyList() },
                        localModels = models,
                        installedIds = installedIds,
                        downloadState = downloadState,
                        onDownloadModel = ::startModelDownload,
                        onCancelDownload = { cancelFlag.set(true) },
                        onDeleteModel = { model ->
                            installer.delete(model)
                            modelRefreshTick++
                            scope.launch { snackbar.showSnackbar("${model.displayName} removed") }
                        },
                        onTestBrain = { cb ->
                            scope.launch {
                                val (ok, msg) = withContext(Dispatchers.IO) {
                                    flowBrain.testConnection(flowPrefs, prefs, models)
                                }
                                cb(ok, msg)
                            }
                        },
                        liveVoiceMode = flowLiveVoice,
                        onToggleLiveVoice = { enable ->
                            flowLiveVoice = enable
                            if (enable) {
                                if (!listening) {
                                    rawText = ""
                                    toggleMic()
                                }
                            } else {
                                flowSpeaker.stop()
                                if (listening) toggleMic()
                            }
                        }
                    )
                    2 -> DictionaryScreen(
                        terms = terms,
                        onAdd = { spoken, replacement ->
                            val next = terms + DictTerm(UUID.randomUUID().toString(), spoken.trim(), replacement.trim())
                            terms = next
                            repo.saveTerms(next)
                        },
                        onDelete = { id ->
                            val next = terms.filterNot { it.id == id }
                            terms = next
                            repo.saveTerms(next)
                        }
                    )
                    3 -> HistoryScreen(
                        clips = clips,
                        stats = stats,
                        onCopy = ::copyText,
                        onPin = { id ->
                            clips = clips.map { if (it.id == id) it.copy(pinned = !it.pinned) else it }
                            repo.saveHistory(clips)
                        },
                        onDelete = { id ->
                            clips = clips.filterNot { it.id == id }
                            repo.saveHistory(clips)
                        },
                        onReuse = { raw ->
                            rawText = raw
                            tab = 0
                        },
                        onExportHistory = { exportHistoryLauncher.launch("fluentflow-history.md") }
                    )
                    else -> SettingsScreen(
                        prefs = prefs,
                        models = models,
                        installedIds = installedIds,
                        installedSizes = installedSizes,
                        downloadState = downloadState,
                        nativeLoaded = NativeBridge.isNativeLoaded,
                        engineVersion = NativeBridge.engineVersion(),
                        appVersion = BuildConfig.VERSION_NAME,
                        checkingUpdate = checkingUpdate,
                        updateStatus = updateStatus,
                        accessibilityEnabled = accessibilityEnabled,
                        overlayEnabled = overlayEnabled,
                        bubbleRunning = bubbleRunning,
                        onPrefsChange = {
                            val themeChanged = it.themeMode != prefs.themeMode
                            prefs = it
                            repo.savePrefs(it)
                            if (themeChanged) onThemeChanged(it.themeMode)
                        },
                        onDownloadModel = ::startModelDownload,
                        onCancelDownload = { cancelFlag.set(true) },
                        onDeleteModel = { model ->
                            installer.delete(model)
                            if (prefs.activeModelId == model.id) {
                                prefs = prefs.copy(activeModelId = "fluentflow-rust-fast")
                                repo.savePrefs(prefs)
                            }
                            modelRefreshTick++
                            scope.launch { snackbar.showSnackbar("${model.displayName} removed") }
                        },
                        onImportModelFile = { importLauncher.launch(arrayOf("*/*")) },
                        onOpenAccessibilitySettings = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onOpenOverlaySettings = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        },
                        onToggleBubble = { enable ->
                            if (enable) {
                                if (!Settings.canDrawOverlays(context)) {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                } else {
                                    FloatingBubbleService.start(context)
                                    bubbleRunning = true
                                    prefs = prefs.copy(bubbleEnabled = true)
                                    repo.savePrefs(prefs)
                                }
                            } else {
                                FloatingBubbleService.stop(context)
                                bubbleRunning = false
                                prefs = prefs.copy(bubbleEnabled = false)
                                repo.savePrefs(prefs)
                            }
                        },
                        onCheckUpdates = ::checkForUpdates,
                        onOpenOnboarding = { showOnboarding = true },
                        onExportBackup = { exportBackupLauncher.launch("fluentflow-backup.json") },
                        onImportBackup = { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                    )
                }
                AnimatedVisibility(
                    visible = showPaper && activeTab == 0,
                    enter = slideInVertically(
                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                        initialOffsetY = { it / 7 }
                    ) + fadeIn(tween(200)),
                    exit = slideOutVertically(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        targetOffsetY = { it / 7 }
                    ) + fadeOut(tween(150))
                ) {
                    PaperScreen(
                        drafts = paperDrafts,
                        listening = listening,
                        latestDictatedText = displayedText,
                        onSaveDrafts = { updated ->
                            paperDrafts = updated
                            repo.savePaperDrafts(updated)
                        },
                        onToggleDictation = ::toggleMic,
                        onClose = { showPaper = false }
                    )
                }
                if (showWelcomeDialog && !showOnboarding && availableRelease == null) {
                    WelcomeDialog(
                        onDismiss = { showWelcomeDialog = false },
                        onDisableForever = {
                            prefs = prefs.copy(showWelcomePopup = false)
                            repo.savePrefs(prefs)
                            showWelcomeDialog = false
                        }
                    )
                }
            }
        }
    }
}
