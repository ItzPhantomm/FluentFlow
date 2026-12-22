package com.fluentflow.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fluentflow.app.data.PaperDraft
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Paper — minimal, distraction-free dictation & Markdown drafting desk.
 * Inspired by notype's Typewriter, built natively in FluentFlow's Cobalt/Cyan aesthetic
 * with purposeful, 60 FPS motion.
 */
@Composable
fun PaperScreen(
    drafts: List<PaperDraft>,
    listening: Boolean,
    latestDictatedText: String,
    onSaveDrafts: (List<PaperDraft>) -> Unit,
    onToggleDictation: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    var activeId by remember { mutableStateOf<String?>(drafts.firstOrNull()?.id) }
    var lastConsumedText by remember { mutableStateOf(latestDictatedText) }

    val activeDraft = drafts.firstOrNull { it.id == activeId }

    val fabBg by animateColorAsState(
        targetValue = if (listening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "paperFabColor"
    )
    val pulseTransition = rememberInfiniteTransition(label = "paperMicPulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "paperMicScale"
    )

    fun updateDraft(id: String, title: String? = null, body: String? = null) {
        val updated = drafts.map { d ->
            if (d.id == id) {
                d.copy(
                    title = title ?: d.title,
                    body = body ?: d.body,
                    updatedAt = System.currentTimeMillis()
                )
            } else d
        }.sortedByDescending { it.updatedAt }
        onSaveDrafts(updated)
    }

    fun createDraft() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val fresh = PaperDraft(
            id = UUID.randomUUID().toString(),
            title = "",
            body = "",
            updatedAt = System.currentTimeMillis()
        )
        onSaveDrafts(listOf(fresh) + drafts)
        activeId = fresh.id
    }

    LaunchedEffect(latestDictatedText) {
        if (latestDictatedText.isNotBlank() && latestDictatedText != lastConsumedText && activeDraft != null) {
            lastConsumedText = latestDictatedText
            val sep = when {
                activeDraft.body.isBlank() -> ""
                activeDraft.body.endsWith("\n") -> ""
                else -> "\n\n"
            }
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            updateDraft(activeDraft.id, body = activeDraft.body + sep + latestDictatedText)
        }
    }

    Scaffold(
        floatingActionButton = {
            AnimatedContent(
                targetState = activeDraft != null,
                transitionSpec = { (scaleIn(tween(180)) + fadeIn(tween(160))) togetherWith (scaleOut(tween(140)) + fadeOut(tween(120))) },
                label = "paperFabMode"
            ) { inEditor ->
                if (inEditor) {
                    FloatingActionButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleDictation()
                        },
                        containerColor = fabBg,
                        modifier = Modifier.scale(if (listening) pulseScale else 1f)
                    ) {
                        AnimatedContent(
                            targetState = listening,
                            transitionSpec = { (scaleIn(tween(160)) + fadeIn(tween(140))) togetherWith (scaleOut(tween(120)) + fadeOut(tween(100))) },
                            label = "paperMicIcon"
                        ) { isRec ->
                            Icon(
                                if (isRec) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = if (isRec) "Stop dictating" else "Dictate into draft"
                            )
                        }
                    }
                } else {
                    FloatingActionButton(onClick = ::createDraft) {
                        Icon(Icons.Rounded.Add, contentDescription = "New draft")
                    }
                }
            }
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        if (activeDraft != null && drafts.size > 1) activeId = null else onClose()
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    AnimatedContent(
                        targetState = if (activeDraft != null) "Paper" else "Paper Drafts",
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "paperTitle"
                    ) { title ->
                        Text(
                            title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Row {
                    if (activeDraft != null) {
                        IconButton(onClick = { activeId = null }) {
                            Icon(Icons.Rounded.Description, contentDescription = "All drafts")
                        }
                        IconButton(onClick = ::createDraft) {
                            Icon(Icons.Rounded.Add, contentDescription = "New draft")
                        }
                        IconButton(onClick = {
                            val text = buildString {
                                if (activeDraft.title.isNotBlank()) appendLine("# ${activeDraft.title}\n")
                                append(activeDraft.body)
                            }.trim()
                            if (text.isNotBlank()) {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("FluentFlow Paper", text))
                                Toast.makeText(context, "Copied Markdown", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy Markdown")
                        }
                        IconButton(onClick = {
                            val text = buildString {
                                if (activeDraft.title.isNotBlank()) appendLine("# ${activeDraft.title}\n")
                                append(activeDraft.body)
                            }.trim()
                            if (text.isNotBlank()) {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/markdown"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(Intent.createChooser(send, "Share draft"))
                            }
                        }) {
                            Icon(Icons.Rounded.Share, contentDescription = "Share draft")
                        }
                    } else {
                        IconButton(onClick = onClose) {
                            Text("Done", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = activeDraft?.id,
                transitionSpec = {
                    val enteringEditor = targetState != null
                    val enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) {
                        if (enteringEditor) it / 6 else -it / 6
                    } + fadeIn(tween(180))
                    val exit = slideOutHorizontally(tween(190, easing = FastOutSlowInEasing)) {
                        if (enteringEditor) -it / 8 else it / 8
                    } + fadeOut(tween(140))
                    enter togetherWith exit
                },
                modifier = Modifier.weight(1f),
                label = "paperContent"
            ) { draftId ->
                val current = drafts.firstOrNull { it.id == draftId }
                if (current == null) {
                    if (drafts.isEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(top = 56.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Rounded.Description,
                                contentDescription = null,
                                modifier = Modifier.size(44.dp),
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text("Your quiet drafting desk", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Tap + to start a draft, then hit the mic to write by voice. Everything saves locally as Markdown.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(drafts, key = { it.id }) { d ->
                                Card(
                                    onClick = { activeId = d.id },
                                    modifier = Modifier.animateItem(),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                d.title.ifBlank { "Untitled draft" },
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1
                                            )
                                            Text(
                                                d.body.ifBlank { "Empty draft" }.take(90),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                fmt.format(Date(d.updatedAt)),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                            )
                                        }
                                        IconButton(onClick = {
                                            onSaveDrafts(drafts.filterNot { it.id == d.id })
                                        }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Delete draft")
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val chips = listOf(
                                "H1" to "\n# ",
                                "Bullet" to "\n- ",
                                "Task" to "\n- [ ] ",
                                "Quote" to "\n> ",
                                "Code" to "\n```\n\n```\n",
                                "Date" to " ${SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())} "
                            )
                            chips.forEach { (label, snippet) ->
                                AssistChip(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        updateDraft(current.id, body = current.body + snippet)
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Spacer(Modifier.height(6.dp))

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 1.dp
                        ) {
                            Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
                                OutlinedTextField(
                                    value = current.title,
                                    onValueChange = { updateDraft(current.id, title = it) },
                                    placeholder = { Text("Draft title") },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0f),
                                        unfocusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = current.body,
                                    onValueChange = { updateDraft(current.id, body = it) },
                                    placeholder = {
                                        Text(
                                            if (listening) "Listening… speak naturally"
                                            else "Start typing or tap the mic button to dictate here."
                                        )
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0f),
                                        unfocusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                )
                                val wordCount = current.body.trim().split(Regex("\\s+")).count { it.isNotBlank() }
                                AnimatedContent(
                                    targetState = wordCount,
                                    transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(110)) },
                                    label = "paperWordCount"
                                ) { count ->
                                    Text(
                                        "$count words · auto-saved locally",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }
        }
    }
}
