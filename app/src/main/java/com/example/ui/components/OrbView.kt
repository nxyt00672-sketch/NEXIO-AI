package com.example.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.modules.voice.LiveSessionPhase
import com.example.ui.theme.LocalNexioColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Energy-efficient animated glowing sphere representing NEXIO:
 * - Idle: slow breathing (0.97..1.03 over ~3s) + tiny float
 * - Listening: concentric ripples reacting to mic amplitude
 * - Thinking: smooth rotating shimmer arc
 * - Speaking: lively pulse reacting to output audio amplitude
 *
 * Battery & thermal guarantees:
 * - Capped at ~30 fps (`33 ms` frame interval)
 * - Automatically pauses ticks when screen turns off, lifecycle drops below STARTED, or idle sleep triggers.
 */
@Composable
fun OrbView(
    phase: LiveSessionPhase,
    inputAmplitude: Float = 0f,
    outputAmplitude: Float = 0f,
    size: Dp = 96.dp,
    isVisible: Boolean = true,
    pauseAfterIdleTimeoutMs: Long = 0L,
    wakeSignal: Long = 0L,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val nexioColors = LocalNexioColors.current

    var isScreenInteractive by remember {
        mutableStateOf(
            runCatching {
                ContextCompat.getSystemService(context, PowerManager::class.java)?.isInteractive ?: true
            }.getOrDefault(true),
        )
    }
    var isLifecycleStarted by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(context, lifecycleOwner) {
        val lifecycleObserver = LifecycleEventObserver { _, _ ->
            isLifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> isScreenInteractive = false
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> isScreenInteractive = true
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(screenReceiver, filter)
            }
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    var phaseSeconds by remember { mutableFloatStateOf(0f) }
    var smoothedIn by remember { mutableFloatStateOf(0f) }
    var smoothedOut by remember { mutableFloatStateOf(0f) }
    var idleElapsedMs by remember { mutableStateOf(0L) }

    LaunchedEffect(phase, wakeSignal) {
        idleElapsedMs = 0L
    }

    val shouldAnimate = isVisible &&
        isScreenInteractive &&
        isLifecycleStarted &&
        !(pauseAfterIdleTimeoutMs > 0L && phase == LiveSessionPhase.IDLE && idleElapsedMs >= pauseAfterIdleTimeoutMs)

    LaunchedEffect(shouldAnimate, phase) {
        while (isActive && shouldAnimate) {
            delay(ORB_FRAME_DELAY_MS)
            val dt = ORB_FRAME_DELAY_MS / 1000f
            phaseSeconds = (phaseSeconds + dt) % 600f
            smoothedIn += (inputAmplitude.coerceIn(0f, 1f) - smoothedIn) * 0.35f
            smoothedOut += (outputAmplitude.coerceIn(0f, 1f) - smoothedOut) * 0.38f

            if (pauseAfterIdleTimeoutMs > 0L && phase == LiveSessionPhase.IDLE) {
                idleElapsedMs += ORB_FRAME_DELAY_MS
                if (idleElapsedMs >= pauseAfterIdleTimeoutMs) {
                    break
                }
            } else {
                idleElapsedMs = 0L
            }
        }
    }

    val primaryGlow = when (phase) {
        LiveSessionPhase.ERROR -> nexioColors.warning
        LiveSessionPhase.RECONNECTING -> nexioColors.warning
        LiveSessionPhase.SPEAKING -> nexioColors.success
        LiveSessionPhase.THINKING -> nexioColors.violetGlow
        else -> nexioColors.cyanGlow
    }
    val secondaryGlow = when (phase) {
        LiveSessionPhase.SPEAKING -> nexioColors.cyanGlow
        LiveSessionPhase.THINKING -> nexioColors.cobaltGlow
        LiveSessionPhase.ERROR -> Color(0xFFFB7185)
        else -> nexioColors.violetGlow
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val minDim = this.size.minDimension
            val center = Offset(this.size.width / 2f, this.size.height / 2f)

            // Breathing & floating motion
            val breathWave = sin(phaseSeconds * (2f * PI.toFloat() / 3.0f)) // 3s breathing cycle
            val floatOffsetY = when (phase) {
                LiveSessionPhase.IDLE -> sin(phaseSeconds * 1.4f) * (minDim * 0.022f)
                LiveSessionPhase.THINKING -> sin(phaseSeconds * 2.2f) * (minDim * 0.015f)
                else -> 0f
            }

            val dynamicSpeakBoost = if (phase == LiveSessionPhase.SPEAKING) {
                val basePulse = if (smoothedOut > 0.02f) {
                    smoothedOut * 0.14f
                } else {
                    0.05f + 0.04f * absSin(phaseSeconds * 5.2f)
                }
                basePulse
            } else {
                0f
            }

            val scale = when (phase) {
                LiveSessionPhase.IDLE -> 1.0f + breathWave * 0.03f
                LiveSessionPhase.LISTENING,
                LiveSessionPhase.CONNECTING,
                LiveSessionPhase.RECONNECTING -> 1.0f + breathWave * 0.025f + smoothedIn * 0.08f
                LiveSessionPhase.THINKING -> 0.99f + breathWave * 0.025f
                LiveSessionPhase.SPEAKING -> 1.02f + dynamicSpeakBoost
                LiveSessionPhase.ERROR -> 0.98f + breathWave * 0.02f
            }

            val orbCenter = Offset(center.x, center.y + floatOffsetY)
            val coreRadius = minDim * 0.30f * scale
            val outerHaloRadius = minDim * (0.48f + smoothedIn * 0.06f + dynamicSpeakBoost * 0.25f)

            // Soft outer halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = if (phase == LiveSessionPhase.SPEAKING) 0.44f else 0.30f),
                        secondaryGlow.copy(alpha = 0.14f),
                        Color.Transparent,
                    ),
                    center = orbCenter,
                    radius = outerHaloRadius,
                ),
                radius = outerHaloRadius,
                center = orbCenter,
            )

            // Listening ripples driven by mic amplitude
            if (phase == LiveSessionPhase.LISTENING ||
                phase == LiveSessionPhase.CONNECTING ||
                phase == LiveSessionPhase.RECONNECTING
            ) {
                val ringProgress1 = (phaseSeconds * 0.85f) % 1f
                val ringProgress2 = (phaseSeconds * 0.85f + 0.5f) % 1f
                val amplitudeGain = 0.25f + smoothedIn * 0.75f
                listOf(ringProgress1, ringProgress2).forEach { p ->
                    val r = coreRadius * (1.06f + p * (0.58f + smoothedIn * 0.35f))
                    val alpha = ((1f - p) * 0.45f * amplitudeGain).coerceIn(0f, 0.55f)
                    drawCircle(
                        color = primaryGlow.copy(alpha = alpha),
                        radius = r,
                        center = orbCenter,
                        style = Stroke(width = (minDim * 0.024f).coerceAtLeast(1.5f)),
                    )
                }
            }

            // Speaking pulse ring
            if (phase == LiveSessionPhase.SPEAKING) {
                val pulseRingRadius = coreRadius * (1.20f + dynamicSpeakBoost * 1.4f)
                drawCircle(
                    color = primaryGlow.copy(alpha = 0.38f),
                    radius = pulseRingRadius,
                    center = orbCenter,
                    style = Stroke(width = (minDim * 0.03f).coerceAtLeast(2f)),
                )
            }

            // Smooth shaded sphere core
            val highlightCenter = Offset(
                x = orbCenter.x - coreRadius * 0.28f,
                y = orbCenter.y - coreRadius * 0.30f,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = 0.94f),
                        0.28f to primaryGlow.copy(alpha = 0.96f),
                        0.72f to nexioColors.cobaltGlow.copy(alpha = 0.92f),
                        1.0f to secondaryGlow.copy(alpha = 0.88f),
                    ),
                    center = highlightCenter,
                    radius = coreRadius * 1.55f,
                ),
                radius = coreRadius,
                center = orbCenter,
            )

            // Subtle inner glass rim highlight
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.55f),
                        Color.Transparent,
                        secondaryGlow.copy(alpha = 0.35f),
                    ),
                    start = Offset(orbCenter.x - coreRadius, orbCenter.y - coreRadius),
                    end = Offset(orbCenter.x + coreRadius, orbCenter.y + coreRadius),
                ),
                radius = coreRadius,
                center = orbCenter,
                style = Stroke(width = (minDim * 0.018f).coerceAtLeast(1.2f)),
            )

            // Thinking rotating shimmer arc
            if (phase == LiveSessionPhase.THINKING || phase == LiveSessionPhase.CONNECTING) {
                val sweepStart = (phaseSeconds * 210f) % 360f
                val arcRadius = coreRadius * 1.24f
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color.Transparent,
                            primaryGlow.copy(alpha = 0.85f),
                            Color.White.copy(alpha = 0.9f),
                            Color.Transparent,
                        ),
                        center = orbCenter,
                    ),
                    startAngle = sweepStart,
                    sweepAngle = 125f,
                    useCenter = false,
                    topLeft = Offset(orbCenter.x - arcRadius, orbCenter.y - arcRadius),
                    size = Size(arcRadius * 2f, arcRadius * 2f),
                    style = Stroke(
                        width = (minDim * 0.038f).coerceAtLeast(2.2f),
                        cap = StrokeCap.Round,
                    ),
                )
            }
        }
    }
}

private fun absSin(x: Float): Float {
    val s = sin(x)
    return if (s < 0f) -s else s
}

private const val ORB_FRAME_DELAY_MS = 33L // ~30 fps cap
