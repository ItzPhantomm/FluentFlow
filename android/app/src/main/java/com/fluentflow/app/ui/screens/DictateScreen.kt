package com.fluentflow.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fluentflow.app.core.CleanupOutput
import com.fluentflow.app.ui.components.DictateOrbButton
import com.fluentflow.app.ui.components.FluentBrandMark
import com.fluentflow.app.ui.components.LiveWaveformBars
import com.fluentflow.app.ui.components.OfflineStatusPill
import com.fluentflow.app.ui.components.WritingStyleCatalog

@Composable
fun DictateScreen(
    rawText: String,
    output: CleanupOutput,
    displayedText: String,
    activeStyle: String,
    listening: Boolean,
    polishing: Boolean,
    amplitude: Float,
    statusMessage: String,
    offlineLabel: String,
    onRawChange: (String) -> Unit,
    onStyleSelect: (String) -> Unit,
    onToggleListen: () -> Unit,
    onCopy: (String) -> Unit,
    onSaveClip: () -> Unit,
    onClear: () -> Unit,
    exactWording: Boolean = false,
    onToggleExactWording: () -> Unit = {},
    lastRetainedText: String = "",
    onPasteAgain: () -> Unit = {},
    onOpenPaper: () -> Unit = {},
    isCloudEngine: Boolean = false
) {
    var showRaw by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FluentBrandMark(28.dp)
                Text("FluentFlow", style = MaterialTheme.typography.headlineSmall, maxLines = 1)
            }
            OfflineStatusPill(label = offlineLabel, latencyMicros = output.latencyMicros, isCloud = isCloudEngine)
        }

        Spacer(Modifier.height(14.dp))

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !showRaw,
                onClick = { showRaw = false },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
            ) { Text("Polished") }
            SegmentedButton(
                selected = showRaw,
                onClick = { showRaw = true },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
            ) { Text("Raw transcript") }
        }

        Spacer(Modifier.height(12.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                AnimatedVisibility(visible = polishing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                    )
                }

                AnimatedContent(
                    targetState = showRaw,
                    transitionSpec = {
                        (fadeIn(tween(180)) + scaleIn(initialScale = 0.98f, animationSpec = tween(180))) togetherWith
                            fadeOut(tween(120))
                    },
                    modifier = Modifier.weight(1f),
                    label = "canvasSwitch"
                ) { rawMode ->
                    if (rawMode) {
                        OutlinedTextField(
                            value = rawText,
                            onValueChange = onRawChange,
                            modifier = Modifier.fillMaxSize(),
                            placeholder = { Text("Speak or paste messy notes here…") },
                            shape = RoundedCornerShape(16.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) {
                            if (displayedText.isBlank()) {
                                Text(
                                    text = "Tap the mic and think out loud.\nTry saying \"scratch that\", \"new line\", or \"comma\" — FluentFlow cleans it instantly on-device.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = displayedText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                val hasStats = output.fillersRemoved > 0 || output.stuttersRemoved > 0 ||
                    output.selfCorrections > 0 || output.commandsApplied > 0 ||
                    output.dictionaryHits > 0
                AnimatedVisibility(
                    visible = hasStats,
                    enter = fadeIn() + slideInVertically { it / 2 }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (activeStyle == "auto" && output.detectedContext.isNotBlank()) {
                            AssistChip(onClick = {}, label = { Text("Mode: ${output.detectedContext}") })
                        }
                        if (output.fillersRemoved > 0) {
                            AssistChip(onClick = {}, label = { Text("${output.fillersRemoved} fillers") })
                        }
                        if (output.stuttersRemoved > 0) {
                            AssistChip(onClick = {}, label = { Text("${output.stuttersRemoved} stutters") })
                        }
                        if (output.selfCorrections > 0) {
                            AssistChip(onClick = {}, label = { Text("${output.selfCorrections} edits") })
                        }
                        if (output.commandsApplied > 0) {
                            AssistChip(onClick = {}, label = { Text("${output.commandsApplied} cmds") })
                        }
                        if (output.dictionaryHits > 0) {
                            AssistChip(onClick = {}, label = { Text("${output.dictionaryHits} terms") })
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = { onCopy(displayedText) },
                            enabled = displayedText.isNotBlank()
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Copy")
                        }
                        AssistChip(
                            onClick = onOpenPaper,
                            label = { Text("Paper") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )
                        IconButton(onClick = onSaveClip, enabled = displayedText.isNotBlank()) {
                            Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Save to history")
                        }
                    }
                    IconButton(onClick = onClear, enabled = rawText.isNotBlank()) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Clear")
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = exactWording,
                onClick = onToggleExactWording,
                label = { Text("Exact") }
            )
            AnimatedVisibility(
                visible = lastRetainedText.isNotBlank(),
                enter = expandHorizontally(tween(220)) + fadeIn(tween(180)),
                exit = shrinkHorizontally(tween(180)) + fadeOut(tween(140))
            ) {
                AssistChip(
                    onClick = onPasteAgain,
                    label = { Text("Paste again") },
                    leadingIcon = { Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
            }
            WritingStyleCatalog.forEach { item ->
                FilterChip(
                    selected = !exactWording && activeStyle == item.id,
                    onClick = { onStyleSelect(item.id) },
                    label = { Text(item.label) }
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        LiveWaveformBars(
            amplitude = amplitude,
            active = listening || polishing,
            modifier = Modifier
                .fillMaxWidth(0.75f)
                .height(30.dp)
        )
        AnimatedVisibility(visible = statusMessage.isNotBlank()) {
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DictateOrbButton(
            listening = listening,
            polishing = polishing,
            amplitude = amplitude,
            onClick = onToggleListen
        )
        Spacer(Modifier.height(4.dp))
    }
}
