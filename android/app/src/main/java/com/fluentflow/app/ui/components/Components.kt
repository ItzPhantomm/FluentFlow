package com.fluentflow.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class StyleMeta(val id: String, val label: String, val summary: String)

val WritingStyleCatalog = listOf(
    StyleMeta("auto", "Auto", "Adapts automatically to the active app and list cues."),
    StyleMeta("clean", "Clean", "Strips fillers, stutters, and fixes punctuation."),
    StyleMeta("professional", "Pro", "Polished tone for work notes and updates."),
    StyleMeta("concise", "Concise", "Tightens sentences without losing intent."),
    StyleMeta("bullets", "Bullets", "Breaks spoken ideas into scannable points."),
    StyleMeta("email", "Email", "Formats output with greeting and sign-off."),
    StyleMeta("code", "Code", "CLI flags, snake/camel/kebab casing, no auto-period."),
    StyleMeta("verbatim", "Verbatim", "Keeps exact wording with light punctuation.")
)

@Composable
fun FluentBrandMark(size: Dp = 28.dp) {
    val primary = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.secondary
    Canvas(modifier = Modifier.size(size)) {
        val sx = this.size.width / 256f
        val sy = this.size.height / 256f
        val fPath = Path().apply {
            moveTo(50f * sx, 62f * sy)
            cubicTo(50f * sx, 51f * sy, 59f * sx, 42f * sy, 70f * sx, 42f * sy)
            lineTo(162f * sx, 42f * sy)
            cubicTo(173f * sx, 42f * sy, 182f * sx, 51f * sy, 182f * sx, 62f * sy)
            cubicTo(182f * sx, 73f * sy, 173f * sx, 82f * sy, 162f * sx, 82f * sy)
            lineTo(90f * sx, 82f * sy)
            lineTo(90f * sx, 110f * sy)
            lineTo(144f * sx, 110f * sy)
            cubicTo(155f * sx, 110f * sy, 164f * sx, 119f * sy, 164f * sx, 130f * sy)
            cubicTo(164f * sx, 141f * sy, 155f * sx, 150f * sy, 144f * sx, 150f * sy)
            lineTo(90f * sx, 150f * sy)
            lineTo(90f * sx, 194f * sy)
            cubicTo(90f * sx, 205f * sy, 81f * sx, 214f * sy, 70f * sx, 214f * sy)
            cubicTo(59f * sx, 214f * sy, 50f * sx, 205f * sy, 50f * sx, 194f * sy)
            close()
        }
        drawPath(fPath, color = primary)

        val wave = Path().apply {
            moveTo(124f * sx, 190f * sy)
            cubicTo(138f * sx, 172f * sy, 152f * sx, 172f * sy, 166f * sx, 190f * sy)
            cubicTo(180f * sx, 208f * sy, 194f * sx, 208f * sy, 208f * sx, 190f * sy)
        }
        drawPath(wave, color = accent, style = Stroke(width = 26f * sx, cap = StrokeCap.Round))
    }
}

@Composable
fun OfflineStatusPill(label: String, latencyMicros: Long, isCloud: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(99.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = if (isCloud) Icons.Rounded.Cloud else Icons.Rounded.Lock,
                contentDescription = if (isCloud) "Cloud engine" else "On-device engine",
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(13.dp)
            )
            val suffix = if (latencyMicros > 0) " · ${"%.2f".format(latencyMicros / 1000f)}ms" else ""
            Text(
                text = "$label$suffix",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun LiveWaveformBars(amplitude: Float, active: Boolean, modifier: Modifier = Modifier) {
    val barColor by animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = tween(220),
        label = "barColor"
    )
    val smooth by animateFloatAsState(
        targetValue = if (active) amplitude.coerceIn(0.14f, 1f) else 0.09f,
        animationSpec = spring(stiffness = 460f, dampingRatio = 0.65f),
        label = "amp"
    )
    val infinite = rememberInfiniteTransition(label = "waveIdle")
    val shimmer by infinite.animateFloat(
        initialValue = 0.75f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "shimmer"
    )
    Canvas(modifier = modifier) {
        val count = 13
        val weights = floatArrayOf(0.28f, 0.46f, 0.66f, 0.84f, 0.96f, 1f, 1f, 1f, 0.96f, 0.84f, 0.66f, 0.46f, 0.28f)
        val gap = size.width / (count * 2.1f)
        val barWidth = (size.width - gap * (count - 1)) / count
        for (i in 0 until count) {
            val phaseBoost = if (active) if (i % 2 == 0) shimmer else (1.8f - shimmer) else 1f
            val h = (size.height * smooth * weights[i] * phaseBoost).coerceIn(6f, size.height)
            val top = (size.height - h) / 2f
            drawRoundRect(
                color = barColor,
                topLeft = Offset(i * (barWidth + gap), top),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
fun DictateOrbButton(
    listening: Boolean,
    polishing: Boolean,
    amplitude: Float,
    onClick: () -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "orbPulse")
    val breathe by infinite.animateFloat(
        initialValue = 1.0f,
        targetValue = if (listening) 1.18f else if (polishing) 1.14f else 1.06f,
        animationSpec = infiniteRepeatable(
            tween(if (listening) 520 else 1700, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "breathe"
    )
    val outerRing by animateDpAsState(
        targetValue = if (listening) (92 + (amplitude * 18).toInt()).dp else 84.dp,
        animationSpec = spring(stiffness = 400f, dampingRatio = 0.6f),
        label = "outerRing"
    )
    val bg by animateColorAsState(
        targetValue = when {
            listening -> MaterialTheme.colorScheme.error
            polishing -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(220),
        label = "orbBg"
    )
    val fg = when {
        listening -> MaterialTheme.colorScheme.onError
        polishing -> MaterialTheme.colorScheme.onSecondary
        else -> MaterialTheme.colorScheme.onPrimary
    }

    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(116.dp)) {
        Box(
            modifier = Modifier
                .size(outerRing)
                .scale(breathe)
                .clip(CircleShape)
                .background(bg.copy(alpha = if (listening) 0.16f else 0.08f))
        )
        Box(
            modifier = Modifier
                .size(if (listening) 82.dp else 74.dp)
                .clip(CircleShape)
                .background(bg.copy(alpha = if (listening) 0.24f else 0.13f))
        )
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(bg)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (listening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                contentDescription = if (listening) "Stop dictation" else "Start dictation",
                tint = fg,
                modifier = Modifier.size(30.dp)
            )
        }
    }
}
