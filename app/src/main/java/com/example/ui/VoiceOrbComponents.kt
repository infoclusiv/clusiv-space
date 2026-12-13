package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class OrbVisualMode {
    LISTENING,
    PROCESSING,
    CONFIRMED,
    ERROR
}

@Composable
fun MinimalistCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color(0xFF1E2235)
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.White.copy(alpha = 0.94f),
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, Color(0xFFE7EBF5)),
        modifier = modifier.size(48.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
fun FluidVoiceOrb(
    mode: OrbVisualMode,
    audioLevel: Float,
    modifier: Modifier = Modifier
) {
    val safeAudio = if (audioLevel.isFinite()) audioLevel.coerceIn(0f, 1f) else 0f

    val smoothedAudio by animateFloatAsState(
        targetValue = if (mode == OrbVisualMode.LISTENING) safeAudio else 0f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 240f),
        label = "orb_audio"
    )

    val processingMix by animateFloatAsState(
        targetValue = if (mode == OrbVisualMode.PROCESSING) 1f else 0f,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "orb_processing_mix"
    )

    val targetTopColor = when (mode) {
        OrbVisualMode.LISTENING -> Color(0xFF616AF8)
        OrbVisualMode.PROCESSING -> Color(0xFF4F5AF6)
        OrbVisualMode.CONFIRMED -> Color(0xFF4C8DF6)
        OrbVisualMode.ERROR -> Color(0xFFE57373)
    }
    val targetMidColor = when (mode) {
        OrbVisualMode.LISTENING -> Color(0xFF8C96FF)
        OrbVisualMode.PROCESSING -> Color(0xFF7B8BFF)
        OrbVisualMode.CONFIRMED -> Color(0xFF78C7FF)
        OrbVisualMode.ERROR -> Color(0xFFF6B2B2)
    }

    val topColor by animateColorAsState(
        targetValue = targetTopColor,
        animationSpec = tween(420),
        label = "orb_top_color"
    )
    val midColor by animateColorAsState(
        targetValue = targetMidColor,
        animationSpec = tween(420),
        label = "orb_mid_color"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "fluid_orb_motion")

    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit_angle"
    )

    val breathe by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_breathe"
    )

    Canvas(modifier = modifier) {
        val minDim = size.minDimension
        val center = Offset(size.width / 2f, size.height / 2f)
        val baseRadius = minDim * 0.34f * (breathe + smoothedAudio * 0.08f)

        // 1. Soft outer atmospheric glow
        val outerHaloRadius = baseRadius * (1.58f + smoothedAudio * 0.32f + processingMix * 0.14f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    midColor.copy(alpha = 0.24f + smoothedAudio * 0.14f),
                    midColor.copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = center,
                radius = outerHaloRadius
            ),
            radius = outerHaloRadius,
            center = center
        )

        // 2. Reactive subtle outer ripple ring when listening or processing
        if (mode == OrbVisualMode.LISTENING || mode == OrbVisualMode.PROCESSING) {
            val ringRadius = baseRadius * (1.16f + smoothedAudio * 0.22f + processingMix * 0.08f)
            drawCircle(
                color = topColor.copy(alpha = 0.14f + smoothedAudio * 0.16f),
                radius = ringRadius,
                center = center,
                style = Stroke(width = (1.5f + processingMix * 1.2f).dp.toPx())
            )
        }

        // 3. Organic fluid sphere path
        val wobbleAmp = baseRadius * (0.022f + smoothedAudio * 0.065f + processingMix * 0.028f)
        val orbPath = Path()
        val steps = 72
        for (i in 0..steps) {
            val theta = (i.toFloat() / steps) * (2f * PI.toFloat())
            val wave1 = sin(theta * 3f + wavePhase * (1f + processingMix * 0.9f))
            val wave2 = cos(theta * 5f - wavePhase * 1.4f) * 0.55f
            val wave3 = sin(theta * 2f + wavePhase * 0.7f) * 0.45f
            val r = baseRadius + wobbleAmp * (wave1 + wave2 + wave3) * 0.5f
            val x = center.x + r * cos(theta)
            val y = center.y + r * sin(theta)
            if (i == 0) {
                orbPath.moveTo(x, y)
            } else {
                orbPath.lineTo(x, y)
            }
        }
        orbPath.close()

        // 4. Fill clipped sphere with serene periwinkle-to-cloud-white atmospheric gradients
        clipPath(orbPath) {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        topColor,
                        midColor,
                        Color(0xFFDDE3FF),
                        Color(0xFFFFFFFF)
                    ),
                    start = Offset(center.x - baseRadius * 0.45f, center.y - baseRadius),
                    end = Offset(center.x + baseRadius * 0.35f, center.y + baseRadius * 0.95f)
                )
            )

            // Drifting translucent cloud mist inside lower hemisphere
            val mist1Center = Offset(
                x = center.x + cos(wavePhase) * baseRadius * 0.24f,
                y = center.y + baseRadius * 0.42f + sin(wavePhase * 0.8f) * baseRadius * 0.12f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.92f),
                        Color.White.copy(alpha = 0.48f),
                        Color.Transparent
                    ),
                    center = mist1Center,
                    radius = baseRadius * 0.88f
                ),
                radius = baseRadius * 0.88f,
                center = mist1Center
            )

            val mist2Center = Offset(
                x = center.x - sin(wavePhase * 1.15f) * baseRadius * 0.30f,
                y = center.y + baseRadius * 0.24f + cos(wavePhase) * baseRadius * 0.14f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFF6F8FF).copy(alpha = 0.85f),
                        midColor.copy(alpha = 0.25f),
                        Color.Transparent
                    ),
                    center = mist2Center,
                    radius = baseRadius * 0.72f
                ),
                radius = baseRadius * 0.72f,
                center = mist2Center
            )

            // Swirling futuristic cyan-violet aurora layer amplified during processing
            val auroraCenter = Offset(
                x = center.x + cos(wavePhase * (1.4f + processingMix)) * baseRadius * 0.32f,
                y = center.y - baseRadius * 0.28f + sin(wavePhase * 1.2f) * baseRadius * 0.18f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF56CCF2).copy(alpha = 0.18f + processingMix * 0.35f),
                        topColor.copy(alpha = 0.28f),
                        Color.Transparent
                    ),
                    center = auroraCenter,
                    radius = baseRadius * 0.76f
                ),
                radius = baseRadius * 0.76f,
                center = auroraCenter
            )
        }

        // 5. Delicate frosted glass rim around the fluid silhouette
        drawPath(
            path = orbPath,
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.65f),
                    midColor.copy(alpha = 0.25f),
                    Color.White.copy(alpha = 0.80f)
                ),
                start = Offset(center.x - baseRadius, center.y - baseRadius),
                end = Offset(center.x + baseRadius, center.y + baseRadius)
            ),
            style = Stroke(width = 1.5.dp.toPx())
        )

        // 6. Futuristic rotating orbital arcs during Processing
        if (processingMix > 0.02f) {
            val arcRadius = baseRadius * 1.14f
            val arcTopLeft = Offset(center.x - arcRadius, center.y - arcRadius)
            val arcSize = Size(arcRadius * 2f, arcRadius * 2f)

            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color(0xFF616AF8).copy(alpha = 0.85f * processingMix),
                        Color(0xFF38BDF8).copy(alpha = 0.9f * processingMix),
                        Color.Transparent
                    ),
                    center = center
                ),
                startAngle = orbitAngle,
                sweepAngle = 120f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            )

            drawArc(
                color = Color(0xFF9EA8FF).copy(alpha = 0.55f * processingMix),
                startAngle = -orbitAngle * 0.75f + 180f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(center.x - arcRadius * 1.1f, center.y - arcRadius * 1.1f),
                size = Size(arcRadius * 2.2f, arcRadius * 2.2f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
fun EdgeSoundwaveBackdrop(
    isActive: Boolean,
    isProcessing: Boolean,
    audioLevel: Float,
    modifier: Modifier = Modifier
) {
    val safeAudio = if (audioLevel.isFinite()) audioLevel.coerceIn(0f, 1f) else 0f
    val smoothedAudio by animateFloatAsState(
        targetValue = if (isActive) safeAudio else 0.1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 220f),
        label = "edge_wave_audio"
    )
    val visibilityAlpha by animateFloatAsState(
        targetValue = if (isActive || isProcessing) 1f else 0.25f,
        animationSpec = tween(350),
        label = "edge_wave_alpha"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "edge_wave_anim")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "edge_wave_phase"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val barCount = 9
        val barWidth = 3.dp.toPx()
        val spacing = 7.dp.toPx()
        val centerY = size.height * 0.44f
        val maxBarHeight = 72.dp.toPx()
        val minBarHeight = 12.dp.toPx()

        for (side in listOf(-1, 1)) {
            for (i in 0 until barCount) {
                val distFromEdge = i
                val x = if (side == -1) {
                    10.dp.toPx() + distFromEdge * spacing
                } else {
                    size.width - 10.dp.toPx() - distFromEdge * spacing - barWidth
                }

                val bellCurve = 1f - (i.toFloat() / barCount) * 0.72f
                val oscillation = (sin(wavePhase * (if (isProcessing) 1.8f else 1f) + i * 0.65f + side) + 1f) * 0.5f
                val energy = if (isProcessing) {
                    0.35f + 0.45f * oscillation
                } else {
                    0.18f + (0.25f + smoothedAudio * 0.75f) * oscillation
                }
                val height = minBarHeight + (maxBarHeight - minBarHeight) * bellCurve * energy
                val alpha = (0.14f + 0.20f * bellCurve) * visibilityAlpha

                drawRoundRect(
                    color = Color(0xFF7B85FF).copy(alpha = alpha),
                    topLeft = Offset(x, centerY - height / 2f),
                    size = Size(barWidth, height),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }
    }
}
