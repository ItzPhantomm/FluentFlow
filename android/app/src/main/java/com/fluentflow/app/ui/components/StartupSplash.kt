package com.fluentflow.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Minimal, GPU-accelerated ~650ms startup animation for FluentFlow.
 * Spring-scales the F mark, sweeps the cyan wave ribbon in smoothly, reveals the wordmark, then fades straight into the app.
 */
@Composable
fun StartupSplash(onFinished: () -> Unit) {
    val markScale = remember { Animatable(0.78f) }
    val markAlpha = remember { Animatable(0f) }
    val waveProgress = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(0f) }
    val textOffsetY = remember { Animatable(18f) }
    val screenAlpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        launch {
            markAlpha.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
        }
        launch {
            markScale.animateTo(
                1f,
                spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow)
            )
        }
        launch {
            delay(80)
            waveProgress.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        }
        launch {
            delay(160)
            launch { textAlpha.animateTo(1f, tween(220, easing = FastOutSlowInEasing)) }
            textOffsetY.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
        }
        delay(560)
        screenAlpha.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        onFinished()
    }

    val primary = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.secondary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = screenAlpha.value }
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Canvas(
                modifier = Modifier
                    .size(84.dp)
                    .graphicsLayer {
                        scaleX = markScale.value
                        scaleY = markScale.value
                        alpha = markAlpha.value
                    }
            ) {
                val sx = size.width / 256f
                val sy = size.height / 256f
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

                val fullWave = Path().apply {
                    moveTo(124f * sx, 190f * sy)
                    cubicTo(138f * sx, 172f * sy, 152f * sx, 172f * sy, 166f * sx, 190f * sy)
                    cubicTo(180f * sx, 208f * sy, 194f * sx, 208f * sy, 208f * sx, 190f * sy)
                }
                val partialWave = Path()
                val pm = PathMeasure()
                pm.setPath(fullWave, false)
                pm.getSegment(0f, pm.length * waveProgress.value, partialWave, true)
                if (waveProgress.value > 0.02f) {
                    drawPath(
                        partialWave,
                        color = accent,
                        style = Stroke(width = 26f * sx, cap = StrokeCap.Round)
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "FluentFlow",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.5).sp
                ),
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value
                    translationY = textOffsetY.value
                }
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "Offline · Native Rust",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value * 0.85f
                    translationY = textOffsetY.value
                }
            )
        }
    }
}
