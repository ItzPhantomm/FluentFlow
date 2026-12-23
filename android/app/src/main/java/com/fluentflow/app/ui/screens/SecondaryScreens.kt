package com.fluentflow.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColor
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fluentflow.app.audio.CloudWhisperController
import com.fluentflow.app.audio.EndpointTestResult
import com.fluentflow.app.audio.RemoteSttProvider
import com.fluentflow.app.core.DictTerm
import com.fluentflow.app.core.ModelEntry
import com.fluentflow.app.data.AppPrefs
import com.fluentflow.app.data.ClipItem
import com.fluentflow.app.data.FlowStats
import com.fluentflow.app.model.DownloadProgress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DictionaryScreen(
    terms: List<DictTerm>,
    onAdd: (String, String) -> Unit,
    onDelete: (String) -> Unit
) {
    var spoken by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }

    val isSnippet: (DictTerm) -> Boolean = { t ->
        t.replacement.contains("\n") || t.replacement.contains("{{date}}") || t.replacement.contains("{{time}}")
    }
    val visibleTerms = remember(terms, filter) {
        when (filter) {
            "snippets" -> terms.filter(isSnippet)
            "terms" -> terms.filterNot(isSnippet)
            else -> terms
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text("Dictionary & Snippets", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Custom spellings and instant voice templates. Supports {{date}} and {{time}}.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = spoken,
            onValueChange = { spoken = it },
            label = { Text("When you say") },
            placeholder = { Text("e.g. fluent flow or insert sign off") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = replacement,
            onValueChange = { replacement = it },
            label = { Text("Replace with (multi-line supported)") },
            placeholder = { Text("e.g. Best regards,\\n{{date}}") },
            minLines = 1,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                if (spoken.isNotBlank() && replacement.isNotBlank()) {
                    onAdd(spoken, replacement)
                    spoken = ""
                    replacement = ""
                }
            },
            enabled = spoken.isNotBlank() && replacement.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null)
            Spacer(Modifier.size(4.dp))
            Text(if (replacement.contains("\n") || replacement.contains("{{")) "Add snippet" else "Add term")
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("all" to "All (${terms.size})", "terms" to "Terms", "snippets" to "Snippets").forEach { (id, label) ->
                FilterChip(
                    selected = filter == id,
                    onClick = { filter = id },
                    label = { Text(label) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visibleTerms, key = { it.id }) { term ->
                val snippet = isSnippet(term)
                Card(
                    modifier = Modifier.animateItem(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(term.replacement, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                                if (snippet) {
                                    Text(
                                        "SNIPPET",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Text(
                                "\"${term.spoken}\"",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onDelete(term.id) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete term")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(
    clips: List<ClipItem>,
    stats: FlowStats = FlowStats(),
    onCopy: (String) -> Unit,
    onPin: (String) -> Unit,
    onDelete: (String) -> Unit,
    onReuse: (String) -> Unit,
    onExportHistory: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    val filtered = remember(clips, query, filter) {
        val q = query.trim().lowercase()
        val byChip = when (filter) {
            "all" -> clips
            "pinned" -> clips.filter { it.pinned }
            else -> clips.filter { it.styleId.equals(filter, ignoreCase = true) }
        }
        val list = if (q.isEmpty()) byChip else byChip.filter {
            it.polished.lowercase().contains(q) || it.raw.lowercase().contains(q)
        }
        list.sortedWith(compareByDescending<ClipItem> { it.pinned }.thenByDescending { it.createdAt })
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("History", style = MaterialTheme.typography.headlineSmall)
            if (clips.isNotEmpty()) {
                OutlinedButton(onClick = onExportHistory, shape = RoundedCornerShape(99.dp)) {
                    Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Export")
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatPill("Words", "${stats.totalWords}")
                StatPill("Saved", "${stats.minutesSaved} min")
                StatPill("Fillers cut", "${stats.totalFillersRemoved}")
                StatPill("Avg Rust", "${stats.avgLatencyMicros} µs")
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search clips…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "all" to "All",
                "pinned" to "Pinned",
                "code" to "Code",
                "email" to "Email",
                "bullets" to "Bullets",
                "concise" to "Concise"
            ).forEach { (id, label) ->
                FilterChip(
                    selected = filter == id,
                    onClick = { filter = id },
                    label = { Text(label) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (filtered.isEmpty()) {
            Text(
                "No saved dictations yet. Everything stays locally on your phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filtered, key = { it.id }) { clip ->
                    Card(
                        modifier = Modifier.animateItem(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(clip.polished, style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    buildString {
                                        append(clip.styleId)
                                        if (clip.cleanupOutcome == "edited") append(" · EDITED")
                                        else if (clip.cleanupOutcome == "raw_fallback") append(" · RAW")
                                        append(" · ${fmt.format(Date(clip.createdAt))}")
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (clip.cleanupOutcome == "edited") MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row {
                                    IconButton(onClick = { onPin(clip.id) }) {
                                        Icon(
                                            Icons.Rounded.PushPin,
                                            contentDescription = "Pin",
                                            tint = if (clip.pinned) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { onReuse(clip.raw) }) {
                                        Icon(Icons.Rounded.Edit, contentDescription = "Re-polish")
                                    }
                                    IconButton(onClick = { onCopy(clip.polished) }) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                                    }
                                    IconButton(onClick = { onDelete(clip.id) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Delete")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    prefs: AppPrefs,
    models: List<ModelEntry>,
    installedIds: Set<String>,
    installedSizes: Map<String, Long>,
    downloadState: DownloadProgress?,
    nativeLoaded: Boolean,
    engineVersion: String,
    appVersion: String,
    checkingUpdate: Boolean,
    updateStatus: String,
    accessibilityEnabled: Boolean,
    overlayEnabled: Boolean,
    bubbleRunning: Boolean,
    onPrefsChange: (AppPrefs) -> Unit,
    onDownloadModel: (ModelEntry) -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteModel: (ModelEntry) -> Unit,
    onImportModelFile: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onToggleBubble: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {}
) {
    val context = LocalContext.current
    var modelFilter by remember { mutableStateOf("all") }
    var showVpsGuide by remember { mutableStateOf(false) }
    var testingEndpoint by remember { mutableStateOf(false) }
    var endpointTestResult by remember { mutableStateOf<EndpointTestResult?>(null) }
    var newRulePkg by remember { mutableStateOf("") }
    var newRuleStyle by remember { mutableStateOf("concise") }
    val visibleModels = remember(models, modelFilter) {
        if (modelFilter == "all") models else models.filter { it.category == modelFilter }
    }

    if (showVpsGuide) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showVpsGuide = false },
            shape = RoundedCornerShape(24.dp),
            title = { Text("Host your own VPS Whisper") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "FluentFlow's default server runs with zero retention (audio is wiped from RAM immediately). To migrate to your own server in 3 easy steps:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "1. Clone the repo & build whisper-cli:\n" +
                            "git clone https://github.com/ItzPhantomm/FluentFlow\n" +
                            "Download ggml-small.en-q5_1.bin (182 MB) into /opt/fluentflow-stt/models/",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "2. Start the zero-retention server:\n" +
                            "python3 site/server.py\n" +
                            "(Runs on port 8765, caps CPU threads to 3, deletes audio instantly.)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "3. Expose over HTTPS (Cloudflare Tunnel):\n" +
                            "cloudflared tunnel --url http://127.0.0.1:8765\n" +
                            "Tap 'Change URL' and paste https://<your-domain>/api/transcribe",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = { showVpsGuide = false }, shape = RoundedCornerShape(99.dp)) {
                    Text("Got it")
                }
            }
        )
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (nativeLoaded) "Rust core v$engineVersion active · MediaPipe GenAI ready"
                else "Fallback JVM core active",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "Bubble" to 4,
                    "Speech" to 5,
                    "Theme" to 7,
                    "Smart Paste" to 14,
                    "Backups" to 16,
                    "Updates" to 17
                ).forEach { (label, targetIdx) ->
                    FilterChip(
                        selected = false,
                        onClick = {
                            scope.launch { listState.animateScrollToItem(targetIdx) }
                        },
                        label = { Text(label) }
                    )
                }
            }
        }

        // Material 3 Expressive: About the developer / Star the repo card
        item {
            val shift = rememberInfiniteTransition(label = "starCardShift")
            val cobaltA by shift.animateColor(
                initialValue = Color(0xFF1B6EF3),
                targetValue = Color(0xFF1D4ED8),
                animationSpec = infiniteRepeatable(
                    animation = tween(3600, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "cobaltA"
            )
            val cobaltB by shift.animateColor(
                initialValue = Color(0xFF1E40AF),
                targetValue = Color(0xFF2563EB),
                animationSpec = infiniteRepeatable(
                    animation = tween(3600, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "cobaltB"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(Brush.linearGradient(listOf(cobaltA, cobaltB)))
                    .clickable {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ItzPhantomm/FluentFlow"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }
                    }
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "About the developer · Complexity",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                        Icon(
                            Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open GitHub",
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = "FluentFlow by ItzPhantomm",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "Free, open source, and built for fast everyday dictation on Android.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.88f)
                    )
                    Spacer(Modifier.height(2.dp))
                    androidx.compose.material3.Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = Color.White.copy(alpha = 0.18f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Star,
                                contentDescription = null,
                                tint = Color(0xFFFDE047),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Star the repo",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }

        // Material 3 Expressive: Share FluentFlow + LazyFlow (side-by-side, 1:1 matching style)
        item {
            val actionShift = rememberInfiniteTransition(label = "expressiveRowShift")
            val tealA by actionShift.animateColor(
                initialValue = Color(0xFF0F766E),
                targetValue = Color(0xFF0E7490),
                animationSpec = infiniteRepeatable(
                    animation = tween(3900, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "tealA"
            )
            val tealB by actionShift.animateColor(
                initialValue = Color(0xFF115E59),
                targetValue = Color(0xFF0369A1),
                animationSpec = infiniteRepeatable(
                    animation = tween(3900, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "tealB"
            )
            val indigoA by actionShift.animateColor(
                initialValue = Color(0xFF4338CA),
                targetValue = Color(0xFF5B21B6),
                animationSpec = infiniteRepeatable(
                    animation = tween(4200, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "indigoA"
            )
            val indigoB by actionShift.animateColor(
                initialValue = Color(0xFF3730A3),
                targetValue = Color(0xFF6D28D9),
                animationSpec = infiniteRepeatable(
                    animation = tween(4200, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "indigoB"
            )
            val cardShape = RoundedCornerShape(
                topStart = 24.dp,
                topEnd = 10.dp,
                bottomStart = 10.dp,
                bottomEnd = 24.dp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1.35f)
                        .height(64.dp)
                        .clip(cardShape)
                        .background(Brush.horizontalGradient(listOf(tealA, tealB)))
                        .clickable {
                            val shareText = "I've been using FluentFlow for fast voice dictation on Android (free & open source). Grab it on Orion Store: https://rookieenough.github.io/Orion-Data/app/?id=fluentflow"
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareText)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(send, "Share FluentFlow"))
                            }
                        }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(7.dp))
                        Text(
                            text = "Share FluentFlow\nwith friends!",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 2
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .clip(cardShape)
                        .background(Brush.horizontalGradient(listOf(indigoA, indigoB)))
                        .clickable {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://rookieenough.github.io/Orion-Data/app/?id=lazy")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "Other apps",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "LazyFlow",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1
                            )
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = "Open LazyFlow on Orion Store",
                                tint = Color.White.copy(alpha = 0.9f),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        // System-wide Floating Bubble & Accessibility Auto-Paste Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Floating Bubble & Auto-Insert", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Works over WhatsApp, Gmail, Discord, Chrome, and any text box.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val stuckOff = com.fluentflow.app.overlay.FluentAccessibilityService.isStuckOff(context)
                        if (stuckOff) {
                            Button(
                                onClick = onOpenAccessibilitySettings,
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                )
                            ) {
                                Text("Accessibility Stopped — Fix")
                            }
                        } else if (accessibilityEnabled) {
                            FilledTonalButton(onClick = onOpenAccessibilitySettings) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Accessibility Live")
                            }
                        } else {
                            Button(onClick = onOpenAccessibilitySettings) {
                                Text("Enable Accessibility")
                            }
                        }
                        if (overlayEnabled) {
                            FilledTonalButton(onClick = onOpenOverlaySettings) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Overlay On")
                            }
                        } else {
                            OutlinedButton(onClick = onOpenOverlaySettings) {
                                Text("Allow Overlay")
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                                if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
                                    context.startActivity(
                                        Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                    )
                                } else {
                                    context.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(99.dp)
                    ) {
                        Text("Disable Battery Optimization (stops Accessibility turning off)")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Show floating dictation pill", style = MaterialTheme.typography.bodyLarge)
                            Text("Tap anywhere to speak and auto-paste.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = bubbleRunning, onCheckedChange = onToggleBubble)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Auto-insert at cursor", style = MaterialTheme.typography.bodyLarge)
                        Switch(
                            checked = prefs.autoInjectText,
                            onCheckedChange = { onPrefsChange(prefs.copy(autoInjectText = it)) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Dim pill outside text fields", style = MaterialTheme.typography.bodyLarge)
                            Text("Ignores other voice-to-speech dialogs & keyboards.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = prefs.autoShowBubbleInInputs,
                            onCheckedChange = { onPrefsChange(prefs.copy(autoShowBubbleInInputs = it)) }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(99.dp)
                    ) {
                        Text("Enable Voice Keyboard (fixes Termux direct typing)")
                    }
                }
            }
        }

        // Model Installer Header
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Work together (Unified AI pipeline)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (prefs.unifiedPipeline)
                                "ON · Combines Voice + VAD + your installed Text AI model after speaking."
                            else
                                "OFF · Standard fast mode (SpeechRecognizer → Rust engine only).",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.unifiedPipeline,
                        onCheckedChange = { onPrefsChange(prefs.copy(unifiedPipeline = it)) }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Speech-to-Text Engine", style = MaterialTheme.typography.titleMedium)
            val engineSummary = when (prefs.speechEngine) {
                "vps" -> "VPS Whisper (Default) · Zero retention, fast small.en model, CPU-capped."
                "whisper" -> "Local Whisper · 100% on-device whisper.cpp (no internet needed)."
                "cloudflare" -> "Cloudflare Workers AI · Edge Whisper with built-in rate limiting."
                "groq" -> "Groq Whisper Large-v3 Turbo · Ultra-fast (~200ms), requires your API key."
                else -> "Android STT · System recognizer with dictionary biasing."
            }
            Text(
                engineSummary,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "vps" to "VPS (Default)",
                    "whisper" to "Local Whisper",
                    "cloudflare" to "Cloudflare",
                    "groq" to "Groq",
                    "android" to "Android STT"
                ).forEach { (id, label) ->
                    FilterChip(
                        selected = prefs.speechEngine == id,
                        onClick = { onPrefsChange(prefs.copy(speechEngine = id)) },
                        label = { Text(label) }
                    )
                }
            }
            AnimatedVisibility(visible = prefs.speechEngine == "vps") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = prefs.vpsEndpointUrl,
                        onValueChange = { onPrefsChange(prefs.copy(vpsEndpointUrl = it)) },
                        label = { Text("Type your VPS URL") },
                        placeholder = { Text("https://your-server/api/transcribe") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    OutlinedTextField(
                        value = prefs.apiKey,
                        onValueChange = { onPrefsChange(prefs.copy(apiKey = it)) },
                        label = { Text("API Key (X-App-Key)") },
                        placeholder = { Text("ff_...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    FilledTonalButton(
                        onClick = { showVpsGuide = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(99.dp)
                    ) {
                        Text("Self-hosting Guide")
                    }
                    ConnectionTestRow(
                        testing = testingEndpoint,
                        result = endpointTestResult,
                        onTest = {
                            testingEndpoint = true
                            CloudWhisperController.testEndpoint(
                                RemoteSttProvider.VPS,
                                prefs.vpsEndpointUrl,
                                prefs.apiKey
                            ) { res ->
                                testingEndpoint = false
                                endpointTestResult = res
                            }
                        }
                    )
                }
            }
            AnimatedVisibility(visible = prefs.speechEngine == "cloudflare") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = prefs.cloudflareWorkerUrl,
                        onValueChange = { onPrefsChange(prefs.copy(cloudflareWorkerUrl = it)) },
                        label = { Text("Cloudflare Worker URL (/transcribe)") },
                        placeholder = { Text("https://your-worker.workers.dev/transcribe") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    OutlinedTextField(
                        value = prefs.apiKey,
                        onValueChange = { onPrefsChange(prefs.copy(apiKey = it)) },
                        label = { Text("API Key (X-App-Key)") },
                        placeholder = { Text("ff_...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    ConnectionTestRow(
                        testing = testingEndpoint,
                        result = endpointTestResult,
                        onTest = {
                            testingEndpoint = true
                            CloudWhisperController.testEndpoint(
                                RemoteSttProvider.CLOUDFLARE,
                                prefs.cloudflareWorkerUrl,
                                prefs.apiKey
                            ) { res ->
                                testingEndpoint = false
                                endpointTestResult = res
                            }
                        }
                    )
                }
            }
            AnimatedVisibility(visible = prefs.speechEngine == "groq") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = prefs.groqApiKey,
                        onValueChange = { onPrefsChange(prefs.copy(groqApiKey = it)) },
                        label = { Text("Groq API key (whisper-large-v3-turbo)") },
                        placeholder = { Text("gsk_...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    ConnectionTestRow(
                        testing = testingEndpoint,
                        result = endpointTestResult,
                        onTest = {
                            testingEndpoint = true
                            CloudWhisperController.testEndpoint(
                                RemoteSttProvider.GROQ,
                                "",
                                prefs.groqApiKey
                            ) { res ->
                                testingEndpoint = false
                                endpointTestResult = res
                            }
                        }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("AI Models", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = onImportModelFile) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Import")
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "all" to "All",
                    "stt" to "Voice (STT)",
                    "vad" to "VAD",
                    "text" to "Text AI"
                ).forEach { (id, label) ->
                    FilterChip(
                        selected = modelFilter == id,
                        onClick = { modelFilter = id },
                        label = { Text(label) }
                    )
                }
            }
        }

        items(visibleModels, key = { it.id }) { model ->
            val isBuiltIn = model.id == "fluentflow-rust-fast"
            val isTextAi = model.category == "text"
            val isStt = model.category == "stt"
            val selected = if (isStt) prefs.activeWhisperModelId == model.id else prefs.activeModelId == model.id
            val selectable = installedIds.contains(model.id) && (isBuiltIn || isTextAi || isStt)
            val installed = installedIds.contains(model.id)
            val isDownloading = downloadState?.modelId == model.id && downloadState.error == null && !downloadState.done
            val diskMb = installedSizes[model.id] ?: 0L
            val badgeText = when (model.category) {
                "stt" -> "VOICE / STT"
                "vad" -> "VAD"
                "core" -> "CORE"
                else -> "TEXT AI"
            }

            Card(
                modifier = Modifier.animateItem(),
                onClick = {
                    if (selectable) {
                        if (isStt) onPrefsChange(prefs.copy(activeWhisperModelId = model.id, speechEngine = "whisper"))
                        else onPrefsChange(prefs.copy(activeModelId = model.id))
                    }
                },
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.surface
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            enabled = selectable,
                            onClick = {
                                if (selectable) {
                                    if (isStt) onPrefsChange(prefs.copy(activeWhisperModelId = model.id, speechEngine = "whisper"))
                                    else onPrefsChange(prefs.copy(activeModelId = model.id))
                                }
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                            val sizeLabel = when {
                                isBuiltIn -> "$badgeText · Built-in · 0 MB"
                                installed && diskMb > 0 -> "$badgeText · Installed · $diskMb MB"
                                installed -> "$badgeText · Installed"
                                else -> "$badgeText · ${model.format} · ~${model.sizeMb} MB"
                            }
                            Text(
                                sizeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (!isBuiltIn && installed) {
                            IconButton(onClick = { onDeleteModel(model) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Remove model")
                            }
                        } else if (!isBuiltIn && !isDownloading) {
                            FilledTonalButton(onClick = { onDownloadModel(model) }) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Install")
                            }
                        } else if (isDownloading) {
                            IconButton(onClick = onCancelDownload) {
                                Icon(Icons.Rounded.Close, contentDescription = "Cancel download")
                            }
                        }
                    }
                    Text(
                        model.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp, top = 4.dp)
                    )
                    AnimatedVisibility(visible = isDownloading) {
                        val prog = downloadState ?: return@AnimatedVisibility
                        Column(modifier = Modifier.padding(start = 12.dp, top = 8.dp)) {
                            LinearProgressIndicator(
                                progress = { prog.fraction },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "${(prog.fraction * 100).toInt()}% · ${prog.bytesRead / (1024 * 1024)} / ${prog.totalBytes / (1024 * 1024)} MB",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    AnimatedVisibility(visible = downloadState?.modelId == model.id && downloadState.error != null) {
                        Column(modifier = Modifier.padding(start = 12.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                downloadState?.error.orEmpty(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            if (model.requiresToken && model.repo.isNotBlank() && model.repo != "built-in") {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/${model.repo}"))
                                            )
                                        }
                                    }
                                ) {
                                    Text("Get Access on HuggingFace")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = prefs.hfToken,
                onValueChange = { onPrefsChange(prefs.copy(hfToken = it)) },
                label = { Text("HuggingFace token (optional for Gemma 3)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = prefs.localEndpointUrl,
                onValueChange = { onPrefsChange(prefs.copy(localEndpointUrl = it)) },
                label = { Text("Local LLM endpoint (optional)") },
                placeholder = { Text("http://127.0.0.1:8080/v1/chat/completions") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
        }

        item {
            Text("Appearance / Theme", style = MaterialTheme.typography.titleMedium)
            Text(
                "Switch between FluentFlow's signature cobalt/cyan brand palette or Android Material You.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "brand" to "FluentFlow Brand",
                    "material_you" to "Material You",
                    "dark" to "Obsidian Dark",
                    "light" to "Glacier Light"
                ).forEach { (id, label) ->
                    FilterChip(
                        selected = prefs.themeMode == id,
                        onClick = { onPrefsChange(prefs.copy(themeMode = id)) },
                        label = { Text(label) }
                    )
                }
            }
        }

        item {
            Text("Speech accent / language", style = MaterialTheme.typography.titleMedium)
            Text(
                "Pick your closest accent so Android speech recognition transcribes words accurately.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "auto" to "Auto-detect",
                    "" to "System",
                    "en-IN" to "English (India)",
                    "en-US" to "English (US)",
                    "en-GB" to "English (UK)",
                    "en-AU" to "English (AU)",
                    "en-PH" to "English (PH)",
                    "en-NG" to "English (NG)"
                ).forEach { (tag, label) ->
                    FilterChip(
                        selected = prefs.speechLanguage == tag,
                        onClick = { onPrefsChange(prefs.copy(speechLanguage = tag)) },
                        label = { Text(label) }
                    )
                }
            }
        }

        item {
            Text("Pause tolerance", style = MaterialTheme.typography.titleMedium)
            Text(
                "How long FluentFlow waits in silence before finishing (Manual waits until you tap Stop).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2 to "2s", 5 to "5s", 10 to "10s", 30 to "30s", 0 to "Manual").forEach { (secs, label) ->
                    FilterChip(
                        selected = prefs.pauseSeconds == secs,
                        onClick = { onPrefsChange(prefs.copy(pauseSeconds = secs)) },
                        label = { Text(label) }
                    )
                }
            }
        }

        item {
            Text("Filler Removal", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("off" to "Off", "light" to "Light", "balanced" to "Balanced", "aggressive" to "Max").forEach { (id, label) ->
                    FilterChip(
                        selected = prefs.fillerLevel == id,
                        onClick = { onPrefsChange(prefs.copy(fillerLevel = id)) },
                        label = { Text(label) }
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-copy polished text", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Copies immediately after you finish speaking.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = prefs.autoCopy,
                    onCheckedChange = { onPrefsChange(prefs.copy(autoCopy = it)) }
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Prefer offline speech", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Keeps audio processing local whenever a pack is installed.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = prefs.offlineOnly,
                    onCheckedChange = { onPrefsChange(prefs.copy(offlineOnly = it)) }
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-fallback if offline", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Switches to local Whisper or Android STT when a cloud endpoint fails.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = prefs.autoFallbackEngine,
                    onCheckedChange = { onPrefsChange(prefs.copy(autoFallbackEngine = it)) }
                )
            }
        }

        item {
            var expanded by remember { mutableStateOf(true) }
            val activeCount = listOf(
                prefs.lockToOriginalField,
                prefs.editModeEnabled,
                prefs.contextAwareCleanup,
                prefs.preserveExactWording
            ).count { it }
            Card(
                modifier = Modifier.animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Smart Paste & Edit Mode", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AnimatedContent(
                                targetState = activeCount,
                                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(110)) },
                                label = "safetyCount"
                            ) { count ->
                                Text(
                                    "$count active",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (expanded) "Collapse" else "Expand"
                                )
                            }
                        }
                    }
                    AnimatedVisibility(visible = expanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Keep text in the right chat, rewrite selected words by voice.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Lock to original field", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "If you switch apps while speaking, saves text instead of pasting into the wrong chat.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.lockToOriginalField,
                            onCheckedChange = { onPrefsChange(prefs.copy(lockToOriginalField = it)) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Edit Mode (select + speak)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Highlight text in any app, tap the pill (Amber ring), and say how to rewrite it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.editModeEnabled,
                            onCheckedChange = { onPrefsChange(prefs.copy(editModeEnabled = it)) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Context-aware spelling", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Reads nearby text (never passwords) so names and terms spell right. Never saved.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.contextAwareCleanup,
                            onCheckedChange = { onPrefsChange(prefs.copy(contextAwareCleanup = it)) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Exact wording", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Keeps every word verbatim without filler cleanup.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.preserveExactWording,
                            onCheckedChange = { onPrefsChange(prefs.copy(preserveExactWording = it)) }
                        )
                    }
                    Text("Request timeout (slow local models)", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(25 to "25s", 45 to "45s", 90 to "90s", 120 to "120s").forEach { (sec, label) ->
                            FilterChip(
                                selected = prefs.postProcessingTimeoutSec == sec,
                                onClick = {
                                    onPrefsChange(
                                        prefs.copy(
                                            transcriptionTimeoutSec = sec,
                                            postProcessingTimeoutSec = sec
                                        )
                                    )
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Per-App Styles", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Automatically apply a writing style when dictating inside specific apps.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    prefs.perAppStyles.forEach { (pkg, styleId) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pkg, style = MaterialTheme.typography.bodyMedium)
                                Text(styleId, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = {
                                onPrefsChange(prefs.copy(perAppStyles = prefs.perAppStyles - pkg))
                            }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove rule")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newRulePkg,
                        onValueChange = { newRulePkg = it },
                        label = { Text("Package (e.g. com.slack)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("code", "concise", "email", "professional", "bullets", "clean").forEach { sid ->
                            FilterChip(
                                selected = newRuleStyle == sid,
                                onClick = { newRuleStyle = sid },
                                label = { Text(sid) }
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = {
                            val clean = newRulePkg.trim()
                            if (clean.isNotEmpty()) {
                                onPrefsChange(prefs.copy(perAppStyles = prefs.perAppStyles + (clean to newRuleStyle)))
                                newRulePkg = ""
                            }
                        },
                        enabled = newRulePkg.isNotBlank(),
                        shape = RoundedCornerShape(99.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Add app rule")
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Backup & Restore", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Export or restore dictionary, snippets, per-app rules, and preferences. API keys are excluded by default.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = onExportBackup, shape = RoundedCornerShape(99.dp), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("Export")
                        }
                        OutlinedButton(onClick = onImportBackup, shape = RoundedCornerShape(99.dp), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("Restore")
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("App Updates", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Current version: v$appVersion · Pulls official releases & changelog from GitHub.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onCheckUpdates,
                            enabled = !checkingUpdate,
                            shape = RoundedCornerShape(99.dp)
                        ) {
                            Text(if (checkingUpdate) "Checking…" else "Check for updates")
                        }
                        OutlinedButton(
                            onClick = onOpenOnboarding,
                            shape = RoundedCornerShape(99.dp)
                        ) {
                            Text("Setup wizard")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Show welcome popup on startup", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Displays the thank-you message when you open FluentFlow.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.showWelcomePopup,
                            onCheckedChange = { onPrefsChange(prefs.copy(showWelcomePopup = it)) }
                        )
                    }
                    AnimatedVisibility(visible = updateStatus.isNotBlank()) {
                        Text(
                            updateStatus,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatPill(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ConnectionTestRow(
    testing: Boolean,
    result: EndpointTestResult?,
    onTest: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(
            onClick = onTest,
            enabled = !testing,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(99.dp)
        ) {
            Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(6.dp))
            Text(if (testing) "Testing…" else "Test Connection")
        }
        if (result != null) {
            Text(
                if (result.ok) "✓ ${result.message}" else "✗ ${result.message}",
                style = MaterialTheme.typography.labelMedium,
                color = if (result.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }
    }
}
