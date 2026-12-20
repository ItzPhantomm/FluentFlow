package com.fluentflow.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.fluentflow.app.core.ModelEntry
import com.fluentflow.app.data.AppRepository
import com.fluentflow.app.flow.FlowAction
import com.fluentflow.app.flow.FlowMemoryItem
import com.fluentflow.app.flow.FlowMessage
import com.fluentflow.app.flow.FlowPrefs
import com.fluentflow.app.flow.FlowWakeService
import com.fluentflow.app.flow.VoiceprintMatcher
import com.fluentflow.app.model.DownloadProgress

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowScreen(
    messages: List<FlowMessage>,
    flowPrefs: FlowPrefs,
    memories: List<FlowMemoryItem>,
    listening: Boolean,
    thinking: Boolean,
    amplitude: Float,
    partialTranscript: String,
    compactMode: Boolean = false,
    onFlowPrefsChange: (FlowPrefs) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onSubmitText: (String, Boolean) -> Unit,
    onToggleMic: () -> Unit,
    onConfirmAction: (FlowMessage, FlowAction) -> Unit,
    onCancelAction: (FlowMessage) -> Unit,
    onClearChat: () -> Unit,
    localModels: List<ModelEntry> = emptyList(),
    installedIds: Set<String> = emptySet(),
    downloadState: DownloadProgress? = null,
    onDownloadModel: (ModelEntry) -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onDeleteModel: (ModelEntry) -> Unit = {},
    onTestBrain: ((Boolean, String) -> Unit) -> Unit = {},
    liveVoiceMode: Boolean = false,
    onToggleLiveVoice: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var attachScreen by remember { mutableStateOf(false) }
    var showFlowSettings by remember { mutableStateOf(false) }
    var showFlowBoot by remember { mutableStateOf(!compactMode) }
    val listState = rememberLazyListState()

    if (showFlowBoot) {
        FlowBootIntro(onFinished = { showFlowBoot = false })
        return
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    if (showFlowSettings) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFlowSettings = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            FlowSettingsSheet(
                flowPrefs = flowPrefs,
                memories = memories,
                localModels = localModels,
                installedIds = installedIds,
                downloadState = downloadState,
                onChange = onFlowPrefsChange,
                onDeleteMemory = onDeleteMemory,
                onDownloadModel = onDownloadModel,
                onCancelDownload = onCancelDownload,
                onDeleteModel = onDeleteModel,
                onTestBrain = onTestBrain,
                onOpenAssistantSettings = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                    }
                },
                onClose = { showFlowSettings = false }
            )
        }
    }

    val providerBadge = when (flowPrefs.provider) {
        "groq" -> "Groq"
        "gemini" -> "Gemini"
        "nvidia" -> "NVIDIA NIM"
        "custom" -> "Custom AI"
        "local" -> "Local AI"
        else -> "Auto"
    }

    val isHeroScreen = messages.isEmpty() && !liveVoiceMode
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (isHeroScreen || liveVoiceMode) {
                    Brush.verticalGradient(
                        0.0f to Color(0xFF000000),
                        0.58f to Color(0xFF000000),
                        0.78f to Color(0xFF04142E),
                        0.92f to Color(0xFF0B3B82),
                        1.0f to Color(0xFF1A5FB4)
                    )
                } else {
                    Brush.verticalGradient(
                        listOf(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.background)
                    )
                }
            )
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = if (compactMode) 8.dp else 14.dp)
    ) {
        // Header (clean, minimal, uncluttered)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Flow",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                ) {
                    Text(
                        providerBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onToggleLiveVoice(!liveVoiceMode) }) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = "Live voice mode",
                        tint = if (liveVoiceMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { onFlowPrefsChange(flowPrefs.copy(ttsEnabled = !flowPrefs.ttsEnabled)) }) {
                    Icon(
                        if (flowPrefs.ttsEnabled) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                        contentDescription = if (flowPrefs.ttsEnabled) "Mute replies" else "Unmute replies",
                        tint = if (flowPrefs.ttsEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (messages.isNotEmpty()) {
                    IconButton(onClick = onClearChat) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear chat")
                    }
                }
                IconButton(onClick = { showFlowSettings = true }) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Flow settings")
                }
            }
        }

        // Main canvas: Live Voice Canvas OR empty hero orb OR conversation feed
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (liveVoiceMode) {
                val lastReply = messages.lastOrNull { it.role != "user" }?.text.orEmpty()
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    FlowOrb(
                        listening = listening,
                        thinking = thinking,
                        amplitude = amplitude,
                        size = 168.dp
                    )
                    Spacer(Modifier.height(22.dp))
                    Text(
                        when {
                            listening -> "Listening…"
                            thinking -> "Thinking…"
                            else -> "Live Voice"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        when {
                            listening && partialTranscript.isNotBlank() -> partialTranscript
                            lastReply.isNotBlank() -> lastReply
                            else -> "Speak naturally — Flow listens, replies aloud, and keeps the conversation going."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 4
                    )
                    Spacer(Modifier.height(28.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilledTonalButton(
                            onClick = onToggleMic,
                            shape = RoundedCornerShape(99.dp)
                        ) {
                            Icon(if (listening) Icons.Rounded.Stop else Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(if (listening) "Pause" else "Speak")
                        }
                        Button(
                            onClick = { onToggleLiveVoice(false) },
                            shape = RoundedCornerShape(99.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("End Live")
                        }
                    }
                }
            } else if (messages.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    FlowOrb(
                        listening = listening,
                        thinking = thinking,
                        amplitude = amplitude,
                        size = if (compactMode) 136.dp else 172.dp
                    )
                    Spacer(Modifier.height(26.dp))
                    Text(
                        when {
                            listening -> "Listening…"
                            thinking -> "Thinking…"
                            else -> "Hello Flow"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF9AA3B2),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when {
                            listening && partialTranscript.isNotBlank() -> partialTranscript
                            thinking -> "Working on it…"
                            else -> "How can I help\nyou today?"
                        },
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                            lineHeight = 34.sp
                        ),
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        Box(modifier = Modifier.animateItem()) {
                            FlowMessageBubble(
                                msg = msg,
                                onConfirm = { act -> onConfirmAction(msg, act) },
                                onCancel = { onCancelAction(msg) }
                            )
                        }
                    }
                    if (listening || thinking) {
                        item(key = "live-indicator") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                FlowOrb(listening = listening, thinking = thinking, amplitude = amplitude, size = 32.dp)
                                Text(
                                    if (listening) partialTranscript.ifBlank { "Listening…" } else "Working…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Frosted glass "Ask anything…" pill bar matching reference screenshot 1:1
        if (!liveVoiceMode) {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp)
                    .clip(RoundedCornerShape(31.dp))
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0x403B6EB5),
                            0.55f to Color(0x554E80C8),
                            1.0f to Color(0x99A5C8F5)
                        )
                    )
                    .padding(1.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0x521C3E73),
                            0.65f to Color(0x663B6BA8),
                            1.0f to Color(0x888AB8EB)
                        )
                    )
                    .padding(start = 22.dp, end = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.foundation.text.BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                        decorationBox = { inner ->
                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                                if (input.isEmpty()) {
                                    Text(
                                        "Ask anything…",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = Color(0xFFDCE8F8).copy(alpha = 0.78f)
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    if (input.isNotBlank()) {
                        IconButton(onClick = {
                            val text = input.trim()
                            input = ""
                            onSubmitText(text, attachScreen)
                            attachScreen = false
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send", tint = Color.White)
                        }
                    } else {
                        val micScale by animateFloatAsState(
                            targetValue = if (listening) 1.12f + (amplitude * 0.14f) else 1f,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                            label = "waveScale"
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .scale(micScale)
                                .clip(CircleShape)
                                .clickable { onToggleMic() },
                            contentAlignment = Alignment.Center
                        ) {
                            FiveBarWaveGlyph(active = listening, amplitude = amplitude)
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
    }
}

@Composable
private fun FlowMessageBubble(
    msg: FlowMessage,
    onConfirm: (FlowAction) -> Unit,
    onCancel: () -> Unit
) {
    when (msg.role) {
        "user" -> {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.widthIn(max = 280.dp)
                ) {
                    Text(
                        msg.text,
                        color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }
        "action" -> {
            val ok = msg.actionOk
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when (ok) {
                        true -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        false -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                        null -> MaterialTheme.colorScheme.surface
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            when (ok) {
                                true -> Icons.Rounded.CheckCircle
                                false -> Icons.Rounded.ErrorOutline
                                null -> Icons.Rounded.AutoAwesome
                            },
                            contentDescription = null,
                            tint = when (ok) {
                                true -> MaterialTheme.colorScheme.primary
                                false -> MaterialTheme.colorScheme.error
                                null -> MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            msg.badge.ifBlank { "Action" },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (msg.text.isNotBlank()) {
                        Text(msg.text, style = MaterialTheme.typography.bodyMedium)
                    }
                    msg.pendingAction?.let { act ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onConfirm(act) }, shape = RoundedCornerShape(99.dp)) {
                                Text("Confirm")
                            }
                            OutlinedButton(onClick = onCancel, shape = RoundedCornerShape(99.dp)) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }
        }
        else -> {
            var showThought by remember(msg.id) { mutableStateOf(false) }
            Card(
                shape = RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.widthIn(max = 324.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (msg.badge.isNotBlank()) {
                        Text(
                            msg.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (msg.reasoning.isNotBlank()) {
                        val sec = if (msg.thinkingMs >= 1000L) String.format("%.1fs", msg.thinkingMs / 1000f) else "${msg.thinkingMs}ms"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showThought = !showThought }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Reasoning" + if (msg.thinkingMs > 0L) " · $sec" else "",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (showThought) "Hide" else "Show",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            AnimatedVisibility(visible = showThought) {
                                Text(
                                    text = msg.reasoning,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                                )
                            }
                        }
                    }
                    FlowMarkdownText(msg.text)
                }
            }
        }
    }
}

@Composable
private fun FlowOrb(
    listening: Boolean,
    thinking: Boolean,
    amplitude: Float,
    size: Dp
) {
    val infinite = rememberInfiniteTransition(label = "flow-energy-orb")
    val rot by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (thinking) 3200 else 7500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rot"
    )
    val breathe by infinite.animateFloat(
        initialValue = 0.96f,
        targetValue = if (listening) 1.06f else 1.02f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (listening) 700 else 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )
    val scale = if (listening) breathe + (amplitude * 0.12f) else breathe

    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize().scale(scale.coerceIn(0.9f, 1.12f))) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) * 0.44f

            // Subtle ambient outer cobalt glow
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(0x00000000),
                    0.72f to Color(0x281B6EF3),
                    0.95f to Color(0x1600B4D8),
                    1.0f to Color.Transparent
                ),
                radius = r * 1.25f
            )

            // Hollow obsidian interior sphere
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(0xFF000207),
                    0.82f to Color(0xFF020B1C),
                    1.0f to Color(0xFF0D2D66)
                ),
                radius = r
            )

            // Silky layered crescent ribbons (1:1 match to reference orb geometry)
            val layers = listOf(
                Triple(0f, 1.0f, 0.85f),
                Triple(115f, 0.93f, 0.55f),
                Triple(230f, 0.96f, 0.72f),
                Triple(300f, 0.88f, 0.38f)
            )
            layers.forEachIndexed { idx, (phaseOffset, radiusMul, alphaMul) ->
                val start = rot * (if (idx % 2 == 0) 1f else -0.7f) + phaseOffset
                val sw = (if (idx == 0) r * 0.095f else r * 0.05f).coerceAtLeast(2.5f)
                val arcR = r * radiusMul
                drawArc(
                    brush = Brush.sweepGradient(
                        0.0f to Color.Transparent,
                        0.28f to Color(0xFF1B4F9C).copy(alpha = alphaMul),
                        0.55f to Color(0xFF38BDF8).copy(alpha = alphaMul),
                        0.68f to Color(0xFFE0F2FE).copy(alpha = alphaMul * 0.95f),
                        0.82f to Color(0xFF2563EB).copy(alpha = alphaMul * 0.7f),
                        1.0f to Color.Transparent
                    ),
                    startAngle = start,
                    sweepAngle = 210f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(cx - arcR, cy - arcR),
                    size = androidx.compose.ui.geometry.Size(arcR * 2f, arcR * 2f),
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )
            }

            // Crisp delicate outer glass rim
            drawCircle(
                color = Color(0x557DD3FC),
                radius = r,
                style = Stroke(width = 1.6f)
            )
        }
    }
}

@Composable
private fun FiveBarWaveGlyph(active: Boolean, amplitude: Float) {
    val heights = listOf(0.32f, 0.62f, 1.0f, 0.62f, 0.32f)
    val inf = rememberInfiniteTransition(label = "fiveBar")
    val p by inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        label = "p"
    )
    Canvas(modifier = Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val barW = w / 9f
        val cy = h / 2f
        heights.forEachIndexed { idx, base ->
            val anim = if (active) {
                val wave = (kotlin.math.sin(p + idx * 1.1f) * 0.35f + 0.65f)
                (base * (0.55f + amplitude * 0.6f) * wave).coerceIn(0.22f, 1f)
            } else base
            val bh = h * anim
            val x = idx * (barW * 2f)
            drawRoundRect(
                color = Color.White,
                topLeft = androidx.compose.ui.geometry.Offset(x, cy - bh / 2f),
                size = androidx.compose.ui.geometry.Size(barW, bh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@Composable
private fun FlowSettingsSheet(
    flowPrefs: FlowPrefs,
    memories: List<FlowMemoryItem>,
    localModels: List<ModelEntry>,
    installedIds: Set<String>,
    downloadState: DownloadProgress?,
    onChange: (FlowPrefs) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onDownloadModel: (ModelEntry) -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteModel: (ModelEntry) -> Unit,
    onTestBrain: ((Boolean, String) -> Unit) -> Unit,
    onOpenAssistantSettings: () -> Unit,
    onClose: () -> Unit
) {
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var fetchingModels by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetchError by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val repo = remember { AppRepository(ctx) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val brainHelper = remember { com.fluentflow.app.flow.FlowBrain(ctx, com.fluentflow.app.model.ModelInstaller(ctx)) }
    var enrolling by remember { mutableStateOf(false) }
    var enrollStatus by remember { mutableStateOf("") }
    var sampleCount by remember { mutableStateOf(repo.loadVoiceprints().size) }

    fun fetchModelsFor(providerId: String) {
        fetchingModels = true
        fetchError = ""
        fetchedModels = emptyList()
        scope.launch {
            val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                brainHelper.fetchLiveModels(providerId, flowPrefs, repo.loadPrefs())
            }
            fetchingModels = false
            res.onSuccess { list ->
                fetchedModels = list
                if (list.isEmpty()) fetchError = "No active models returned."
            }.onFailure { err ->
                fetchError = err.message ?: "Failed to fetch live models."
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Flow Assistant Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Separate from dictation settings. All keys stay on-device.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Model Reasoning Effort", style = MaterialTheme.typography.titleSmall)
            Text(
                "Higher effort produces deeper thought traces (expandable above replies).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("off" to "Off", "low" to "Low", "medium" to "Medium", "high" to "High").forEach { (id, label) ->
                    FilterChip(
                        selected = flowPrefs.reasoningEffort == id,
                        onClick = { onChange(flowPrefs.copy(reasoningEffort = id)) },
                        label = { Text(label) }
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("AI Brain Provider", style = MaterialTheme.typography.titleSmall)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "auto" to "Auto",
                    "groq" to "Groq",
                    "gemini" to "Gemini",
                    "nvidia" to "NVIDIA NIM",
                    "custom" to "Custom",
                    "local" to "Local AI"
                ).forEach { (id, label) ->
                    FilterChip(
                        selected = flowPrefs.provider == id,
                        onClick = { onChange(flowPrefs.copy(provider = id)) },
                        label = { Text(label) }
                    )
                }
            }
        }

        AnimatedVisibility(visible = flowPrefs.provider == "groq" || flowPrefs.provider == "auto") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = flowPrefs.groqApiKeyOverride,
                    onValueChange = { onChange(flowPrefs.copy(groqApiKeyOverride = it)) },
                    label = { Text("Groq API Key (optional override)") },
                    placeholder = { Text("Reuses dictation Groq key if blank") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = flowPrefs.groqModel,
                    onValueChange = { onChange(flowPrefs.copy(groqModel = it)) },
                    label = { Text("Groq Model ID") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                FilledTonalButton(
                    onClick = { fetchModelsFor("groq") },
                    enabled = !fetchingModels,
                    shape = RoundedCornerShape(99.dp)
                ) {
                    Text(if (fetchingModels) "Fetching…" else "Fetch Live Groq Models")
                }
            }
        }

        AnimatedVisibility(visible = flowPrefs.provider == "gemini" || flowPrefs.provider == "auto") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = flowPrefs.geminiApiKey,
                    onValueChange = { onChange(flowPrefs.copy(geminiApiKey = it)) },
                    label = { Text("Gemini API Key") },
                    placeholder = { Text("AIza...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = flowPrefs.geminiModel,
                    onValueChange = { onChange(flowPrefs.copy(geminiModel = it)) },
                    label = { Text("Gemini Model ID") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash").forEach { m ->
                        FilterChip(
                            selected = flowPrefs.geminiModel == m,
                            onClick = { onChange(flowPrefs.copy(geminiModel = m)) },
                            label = { Text(m) }
                        )
                    }
                }
                FilledTonalButton(
                    onClick = { fetchModelsFor("gemini") },
                    enabled = !fetchingModels,
                    shape = RoundedCornerShape(99.dp)
                ) {
                    Text(if (fetchingModels) "Fetching…" else "Fetch Live Gemini Models")
                }
            }
        }

        AnimatedVisibility(visible = flowPrefs.provider == "nvidia" || flowPrefs.provider == "auto") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = flowPrefs.nvidiaApiKey,
                    onValueChange = { onChange(flowPrefs.copy(nvidiaApiKey = it)) },
                    label = { Text("NVIDIA NIM API Key") },
                    placeholder = { Text("nvapi-...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = flowPrefs.nvidiaModel,
                    onValueChange = { onChange(flowPrefs.copy(nvidiaModel = it)) },
                    label = { Text("NVIDIA NIM Model ID (editable)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                FilledTonalButton(
                    onClick = { fetchModelsFor("nvidia") },
                    enabled = !fetchingModels,
                    shape = RoundedCornerShape(99.dp)
                ) {
                    Text(if (fetchingModels) "Fetching live NIM models…" else "Fetch Live NVIDIA Models")
                }
                Text(
                    "Tip: tap Fetch to load ONLY models active on your account (avoids EOL errors).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        AnimatedVisibility(visible = flowPrefs.provider == "custom" || flowPrefs.provider == "auto") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = flowPrefs.customBaseUrl,
                    onValueChange = { onChange(flowPrefs.copy(customBaseUrl = it)) },
                    label = { Text("Custom OpenAI-Compatible Base URL") },
                    placeholder = { Text("https://api.example.com/v1") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = flowPrefs.customApiKey,
                    onValueChange = { onChange(flowPrefs.copy(customApiKey = it)) },
                    label = { Text("Custom API Key") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = flowPrefs.customModel,
                    onValueChange = { onChange(flowPrefs.copy(customModel = it)) },
                    label = { Text("Custom Model ID") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        AnimatedVisibility(visible = flowPrefs.provider == "local" || flowPrefs.provider == "auto") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Local Text AI Models (.task)", style = MaterialTheme.typography.titleSmall)
                val textModels = localModels.filter { it.category == "text" && it.id != "fluentflow-rust-fast" }
                if (textModels.isEmpty()) {
                    Text(
                        "No downloadable local LLM models found.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    textModels.forEach { model ->
                        val installed = installedIds.contains(model.id)
                        val isDl = downloadState?.modelId == model.id && downloadState.error == null && !downloadState.done
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (installed) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            )
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(model.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            if (installed) "Installed · Ready offline" else "${model.format} · ~${model.sizeMb} MB",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    when {
                                        isDl -> IconButton(onClick = onCancelDownload) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Cancel")
                                        }
                                        installed -> IconButton(onClick = { onDeleteModel(model) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Remove")
                                        }
                                        else -> FilledTonalButton(
                                            onClick = { onDownloadModel(model) },
                                            shape = RoundedCornerShape(99.dp)
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.size(4.dp))
                                            Text("Get")
                                        }
                                    }
                                }
                                if (isDl) {
                                    LinearProgressIndicator(progress = { downloadState.fraction }, modifier = Modifier.fillMaxWidth())
                                }
                                if (downloadState?.modelId == model.id && downloadState.error != null) {
                                    Text(
                                        downloadState.error,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = fetchedModels.isNotEmpty() || fetchError.isNotBlank()) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (fetchError.isNotBlank()) {
                        Text(fetchError, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    } else {
                        Text("Tap a live model to apply (${fetchedModels.size} found):", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            fetchedModels.forEach { m ->
                                val active = when (flowPrefs.provider) {
                                    "nvidia" -> flowPrefs.nvidiaModel == m
                                    "gemini" -> flowPrefs.geminiModel == m
                                    "groq" -> flowPrefs.groqModel == m
                                    "custom" -> flowPrefs.customModel == m
                                    else -> flowPrefs.nvidiaModel == m || flowPrefs.geminiModel == m || flowPrefs.groqModel == m
                                }
                                FilterChip(
                                    selected = active,
                                    onClick = {
                                        val updated = when {
                                            flowPrefs.provider == "nvidia" || m.contains("/") -> flowPrefs.copy(nvidiaModel = m)
                                            flowPrefs.provider == "gemini" || m.startsWith("gemini") -> flowPrefs.copy(geminiModel = m)
                                            flowPrefs.provider == "groq" -> flowPrefs.copy(groqModel = m)
                                            flowPrefs.provider == "custom" -> flowPrefs.copy(customModel = m)
                                            else -> flowPrefs.copy(nvidiaModel = m)
                                        }
                                        repo.saveFlowPrefs(updated)
                                        onChange(updated)
                                        fetchedModels = emptyList()
                                    },
                                    label = { Text(m.substringAfter("/")) }
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = {
                    testing = true
                    testResult = null
                    onTestBrain { ok, msg ->
                        testing = false
                        testResult = ok to msg
                    }
                },
                enabled = !testing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(99.dp)
            ) {
                Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text(if (testing) "Testing AI Brain…" else "Test AI Connection")
            }
            testResult?.let { (ok, msg) ->
                Text(
                    if (ok) "✓ $msg" else "✗ $msg",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Spoken replies (TTS)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Muted by default. Toggle on for voice feedback.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = flowPrefs.ttsEnabled,
                onCheckedChange = { onChange(flowPrefs.copy(ttsEnabled = it)) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Confirm calls & texts", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Always show a 1-tap confirm card before external actions.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = flowPrefs.confirmSensitive,
                onCheckedChange = { onChange(flowPrefs.copy(confirmSensitive = it)) }
            )
        }

        FilledTonalButton(
            onClick = onOpenAssistantSettings,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(99.dp)
        ) {
            Text("Set Flow as Default Digital Assistant (Optional)")
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Wake Word & Voice Match", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Say your keyword to summon Flow over any app.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = flowPrefs.wakeWordEnabled,
                        onCheckedChange = { enable ->
                            onChange(flowPrefs.copy(wakeWordEnabled = enable))
                            if (enable) FlowWakeService.start(ctx) else FlowWakeService.stop(ctx)
                        }
                    )
                }
                OutlinedTextField(
                    value = flowPrefs.wakeKeyword,
                    onValueChange = { onChange(flowPrefs.copy(wakeKeyword = it)) },
                    label = { Text("Custom wake keyword") },
                    placeholder = { Text("Hey Flow") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Voiceprint samples: $sampleCount saved (enroll 3–5 across accents)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            enrolling = true
                            enrollStatus = "Speak \"${flowPrefs.wakeKeyword.ifBlank { "Hey Flow" }}\" now…"
                            scope.launch {
                                val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    VoiceprintMatcher.recordSample(1_600)
                                }
                                enrolling = false
                                res.onSuccess { vec ->
                                    val updated = repo.loadVoiceprints() + vec
                                    repo.saveVoiceprints(updated)
                                    sampleCount = updated.size
                                    onChange(flowPrefs.copy(voiceprintCount = updated.size))
                                    enrollStatus = "✓ Saved sample #$sampleCount"
                                }.onFailure { err ->
                                    enrollStatus = "✗ ${err.message}"
                                }
                            }
                        },
                        enabled = !enrolling,
                        shape = RoundedCornerShape(99.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (enrolling) "Listening…" else "Record sample")
                    }
                    if (sampleCount > 0) {
                        OutlinedButton(
                            onClick = {
                                repo.saveVoiceprints(emptyList())
                                sampleCount = 0
                                onChange(flowPrefs.copy(voiceprintCount = 0))
                                enrollStatus = "Cleared enrolled voice samples."
                            },
                            shape = RoundedCornerShape(99.dp)
                        ) {
                            Text("Clear")
                        }
                    }
                }
                if (enrollStatus.isNotBlank()) {
                    Text(
                        enrollStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enrollStatus.startsWith("✗")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("strict" to "Strict", "balanced" to "Balanced", "relaxed" to "Relaxed").forEach { (id, label) ->
                        FilterChip(
                            selected = flowPrefs.voiceMatchStrictness == id,
                            onClick = { onChange(flowPrefs.copy(voiceMatchStrictness = id)) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        if (memories.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Local Memory (${memories.size})", style = MaterialTheme.typography.titleSmall)
                memories.forEach { m ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(m.key, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(m.value, style = MaterialTheme.typography.bodyMedium)
                        }
                        IconButton(onClick = { onDeleteMemory(m.key) }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Forget")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Minimal, GPU-accelerated ~480ms boot animation when entering the Flow assistant section.
 * Matches StartupSplash.kt's exact visual language (spring scale + sweeping cyan arc + wordmark dissolve).
 */
@Composable
private fun FlowBootIntro(onFinished: () -> Unit) {
    val scale = remember { Animatable(0.76f) }
    val alpha = remember { Animatable(0f) }
    val arcSweep = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(0f) }
    val containerAlpha = remember { Animatable(1f) }
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary

    LaunchedEffect(Unit) {
        launch { alpha.animateTo(1f, tween(160, easing = FastOutSlowInEasing)) }
        launch { scale.animateTo(1f, spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium)) }
        launch {
            delay(50)
            arcSweep.animateTo(360f, tween(300, easing = FastOutSlowInEasing))
        }
        launch {
            delay(110)
            textAlpha.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
        }
        delay(380)
        containerAlpha.animateTo(0f, tween(140, easing = FastOutSlowInEasing))
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = containerAlpha.value },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(
                modifier = Modifier
                    .size(92.dp)
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                        this.alpha = alpha.value
                    }
            ) {
                val r = size.minDimension / 2f
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(primary.copy(alpha = 0.34f), tertiary.copy(alpha = 0.12f), Color.Transparent)
                    ),
                    radius = r
                )
                drawCircle(
                    brush = Brush.linearGradient(listOf(primary, tertiary)),
                    radius = r * 0.52f
                )
                drawArc(
                    brush = Brush.sweepGradient(listOf(Color.Transparent, tertiary, Color.White, primary)),
                    startAngle = -90f,
                    sweepAngle = arcSweep.value,
                    useCenter = false,
                    style = Stroke(width = 6f, cap = StrokeCap.Round)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Flow",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                ),
                modifier = Modifier.graphicsLayer { this.alpha = textAlpha.value }
            )
            Text(
                "Ready",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.graphicsLayer { this.alpha = textAlpha.value }
            )
        }
    }
}

/**
 * Lightweight zero-dependency Markdown renderer for Flow replies.
 * Renders headings, bullet/numbered lists, fenced code blocks, inline `code`, **bold**, and *italic*.
 */
@Composable
private fun FlowMarkdownText(markdown: String) {
    val codeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    val codeFg = MaterialTheme.colorScheme.primary
    val blockBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val bodyStyle = MaterialTheme.typography.bodyLarge
    val blocks = remember(markdown) { parseFlowBlocks(markdown) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            if (block.isCode) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = blockBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = block.text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp)
                    )
                }
            } else {
                block.text.lines().forEach { rawLine ->
                    val line = rawLine.trimEnd()
                    when {
                        line.startsWith("### ") -> Text(
                            buildInlineMarkdown(line.removePrefix("### "), codeBg, codeFg),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        line.startsWith("## ") -> Text(
                            buildInlineMarkdown(line.removePrefix("## "), codeBg, codeFg),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        line.startsWith("# ") -> Text(
                            buildInlineMarkdown(line.removePrefix("# "), codeBg, codeFg),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        line.startsWith("- ") || line.startsWith("* ") -> Text(
                            buildInlineMarkdown("• " + line.drop(2), codeBg, codeFg),
                            style = bodyStyle
                        )
                        line.isNotBlank() -> Text(
                            buildInlineMarkdown(line, codeBg, codeFg),
                            style = bodyStyle
                        )
                    }
                }
            }
        }
    }
}

private data class MdBlock(val text: String, val isCode: Boolean)

private fun parseFlowBlocks(src: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val lines = src.lines()
    var inCode = false
    val buf = StringBuilder()
    fun flush(isCode: Boolean) {
        val s = buf.toString().trimEnd()
        if (s.isNotEmpty()) out.add(MdBlock(s, isCode))
        buf.clear()
    }
    for (line in lines) {
        if (line.trim().startsWith("```")) {
            flush(inCode)
            inCode = !inCode
        } else {
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line)
        }
    }
    flush(inCode)
    return out
}

private fun buildInlineMarkdown(text: String, codeBg: Color, codeFg: Color) = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(i + 2, end)) }
                    i = end + 2
                } else { append("**"); i += 2 }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, color = codeFg)) {
                        append(" ${text.substring(i + 1, end)} ")
                    }
                    i = end + 1
                } else { append('`'); i++ }
            }
            text[i] == '*' -> {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(text.substring(i + 1, end)) }
                    i = end + 1
                } else { append('*'); i++ }
            }
            else -> { append(text[i]); i++ }
        }
    }
}
