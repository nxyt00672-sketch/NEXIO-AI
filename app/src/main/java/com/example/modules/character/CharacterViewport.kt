package com.example.modules.character

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.ui.theme.LocalNexioColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Dedicated 3D Character Stage hosting a bundled or local glTF 2.0 (.glb) mesh
 * with Stage, Floating Mini, and Side Docked preview modes, expression lighting,
 * gesture animations, lip-sync pulse, and a clean companion fallback when no .glb is loaded.
 */
@Composable
fun CharacterViewport(
    state: CharacterState,
    onExpandToStage: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val animateActive = isResumed && (!state.thermalSaverEnabled ||
        state.lipSyncLevel > 0.01f ||
        state.gesture != CharacterGesture.IDLE_BREATHING ||
        state.assetSlot.isAssetLoaded)

    val motionCycle = if (animateActive) {
        val durationMs = if (state.thermalSaverEnabled) 3200 else 2400
        val infiniteTransition = rememberInfiniteTransition(label = "character_stage_anim")
        val value by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = durationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "stage_cycle",
        )
        value
    } else {
        0f
    }

    val floatOffset = when (state.gesture) {
        CharacterGesture.ATTENTIVE_NOD -> sin(motionCycle * 2f) * 5f
        CharacterGesture.EXPLAINING -> sin(motionCycle * 1.5f) * 3.5f
        else -> sin(motionCycle) * 3f
    }
    val tiltDeg = when (state.gesture) {
        CharacterGesture.WAVE -> sin(motionCycle * 2f) * 4.5f
        CharacterGesture.EXPLAINING -> sin(motionCycle * 1.5f) * 2.2f
        else -> 0f
    }

    val targetMoodColor = when (state.expression) {
        CharacterExpression.SPEAKING -> nexioColors.cyanGlow
        CharacterExpression.LISTENING -> nexioColors.cobaltGlow
        CharacterExpression.THINKING -> nexioColors.violetGlow
        CharacterExpression.ALERT -> MaterialTheme.colorScheme.error
        CharacterExpression.FRIENDLY, CharacterExpression.NEUTRAL -> nexioColors.cyanGlow
    }
    val moodColor by animateColorAsState(
        targetValue = targetMoodColor,
        animationSpec = tween(durationMillis = 320),
        label = "mood_color",
    )

    if (state.viewportMode != CharacterViewportMode.EXPANDED_STAGE) {
        val isSideDocked = state.viewportMode == CharacterViewportMode.SIDE_DOCKED
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .height(172.dp)
                .testTag("character_3d_viewport"),
            shape = MaterialTheme.shapes.extraLarge,
            color = nexioColors.splashBackground.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, moodColor.copy(alpha = 0.35f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
            ) {
                Column(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (isSideDocked) "Side Docked Mode" else "Floating Mini Mode",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                    )
                    Text(
                        text = "Active across tabs · ${state.expression.label} · ${state.gesture.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = moodColor,
                    )
                    if (onExpandToStage != null) {
                        OutlinedButton(
                            onClick = onExpandToStage,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("character_restore_stage_button"),
                        ) {
                            Text("Restore Full Stage")
                        }
                    }
                }

                FloatingCharacterOverlay(
                    state = state,
                    onExpand = { onExpandToStage?.invoke() },
                    onDismiss = { onExpandToStage?.invoke() },
                    modifier = Modifier.align(
                        if (isSideDocked) Alignment.CenterEnd else Alignment.TopEnd,
                    ),
                )
            }
        }
        return
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(276.dp)
            .testTag("character_3d_viewport"),
        shape = MaterialTheme.shapes.extraLarge,
        color = nexioColors.splashBackground,
        border = BorderStroke(
            width = 1.25.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    moodColor.copy(alpha = 0.7f),
                    nexioColors.violetGlow.copy(alpha = 0.45f),
                ),
            ),
        ),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (state.assetSlot.isAssetLoaded && !state.assetSlot.assetUri.isNullOrBlank()) {
                GlbCharacterStageHook(
                    state = state,
                    moodColor = moodColor,
                    isResumed = isResumed,
                )
            } else {
                CompanionCharacterFallbackStage(
                    moodColor = moodColor,
                    floatOffsetDp = floatOffset,
                    tiltDegrees = tiltDeg,
                    lipSyncLevel = state.lipSyncLevel,
                )
            }

            // Bottom gradient scrim for crisp contrast on HUD controls
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(84.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                nexioColors.splashBackground.copy(alpha = 0.92f),
                            ),
                        ),
                    ),
            )

            // Top HUD badges: 3D GLB slot state + expression mood
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = nexioColors.splashBackground.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ViewInAr,
                            contentDescription = "3D character stage",
                            tint = moodColor,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (state.assetSlot.isAssetLoaded) {
                                "GLB Active"
                            } else {
                                "Companion Fallback"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.92f),
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = nexioColors.splashBackground.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, moodColor.copy(alpha = 0.5f)),
                ) {
                    Text(
                        text = state.expression.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = moodColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            // Bottom HUD: reactive lip-sync bars + gesture/viewport telemetry
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.height(20.dp),
                ) {
                    val weights = listOf(0.45f, 0.78f, 1.0f, 0.78f, 0.45f)
                    weights.forEach { weight ->
                        val barHeight = 5.dp + (14.dp * state.lipSyncLevel * weight)
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(barHeight)
                                .clip(CircleShape)
                                .background(moodColor),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = state.gesture.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }

                Text(
                    text = if (state.assetSlot.isAssetLoaded) {
                        "${state.viewportMode.label} · ${state.assetSlot.rendererBackend}"
                    } else {
                        state.viewportMode.label
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.85f),
                )
            }
        }
    }
}

@Composable
private fun CompanionCharacterFallbackStage(
    moodColor: Color,
    floatOffsetDp: Float,
    tiltDegrees: Float,
    lipSyncLevel: Float,
) {
    val nexioColors = LocalNexioColors.current
    val pulseScale = 1f + (lipSyncLevel * 0.022f)

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        moodColor.copy(alpha = 0.24f + lipSyncLevel * 0.14f),
                        nexioColors.violetGlow.copy(alpha = 0.12f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.42f),
                    radius = size.maxDimension * 0.62f,
                ),
            )
            val floorY = size.height * 0.86f
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        moodColor.copy(alpha = 0.45f),
                        nexioColors.violetGlow.copy(alpha = 0.4f),
                        Color.Transparent,
                    ),
                ),
                start = Offset(size.width * 0.12f, floorY),
                end = Offset(size.width * 0.88f, floorY),
                strokeWidth = 1.5.dp.toPx(),
            )
        }

        Image(
            painter = painterResource(id = R.drawable.img_nexio_character_1796730899459),
            contentDescription = "NEXIO companion character stage",
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = floatOffsetDp
                    rotationZ = tiltDegrees
                    scaleX = pulseScale
                    scaleY = pulseScale
                },
        )
    }
}

@Composable
private fun GlbCharacterStageHook(
    state: CharacterState,
    moodColor: Color,
    isResumed: Boolean,
) {
    val nexioColors = LocalNexioColors.current
    val mesh = state.loadedMesh
    var orbitYaw by remember(state.assetSlot.assetUri) { mutableFloatStateOf(0.32f) }
    var orbitPitch by remember(state.assetSlot.assetUri) { mutableFloatStateOf(-0.14f) }

    val motionPhase = if (isResumed) {
        val animDuration = if (state.thermalSaverEnabled) 6800 else 4400
        val infiniteTransition = rememberInfiniteTransition(label = "glb_idle_motion")
        val animated by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = animDuration, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "glb_phase",
        )
        animated
    } else {
        0f
    }

    if (mesh != null) {
        val triCount = mesh.triangles.size
        val vertCount = mesh.positionsXyz.size / 3
        val projX = remember(mesh) { FloatArray(vertCount) }
        val projY = remember(mesh) { FloatArray(vertCount) }
        val rotZ = remember(mesh) { FloatArray(vertCount) }
        val depthOrder = remember(mesh) { Array(triCount) { it } }
        val triAvgZ = remember(mesh) { FloatArray(triCount) }
        val scratchPath = remember { Path() }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(mesh) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        orbitYaw += dragAmount.x * 0.009f
                        orbitPitch = (orbitPitch + dragAmount.y * 0.007f).coerceIn(-0.85f, 0.85f)
                    }
                },
        ) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        moodColor.copy(alpha = 0.25f + state.lipSyncLevel * 0.12f),
                        nexioColors.violetGlow.copy(alpha = 0.14f),
                        nexioColors.splashBackground,
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.45f),
                    radius = size.maxDimension * 0.65f,
                ),
            )

            // Gesture-driven yaw/pitch offset + lip-sync scale pulse
            val gestureYaw = when (state.gesture) {
                CharacterGesture.WAVE -> sin(motionPhase * 2f) * 0.28f
                CharacterGesture.EXPLAINING -> sin(motionPhase * 1.5f) * 0.20f
                CharacterGesture.ATTENTIVE_NOD -> sin(motionPhase) * 0.08f
                CharacterGesture.IDLE_BREATHING -> sin(motionPhase) * 0.12f
            }
            val gesturePitch = when (state.gesture) {
                CharacterGesture.ATTENTIVE_NOD -> sin(motionPhase * 2.5f) * 0.16f
                CharacterGesture.IDLE_BREATHING -> sin(motionPhase) * 0.04f
                else -> 0f
            }

            val yaw = orbitYaw + gestureYaw
            val pitch = orbitPitch + gesturePitch
            val cosY = cos(yaw)
            val sinY = sin(yaw)
            val cosP = cos(pitch)
            val sinP = sin(pitch)

            val halfW = size.width * 0.5f
            val halfH = size.height * 0.47f
            val scale = min(size.width, size.height) * (0.42f + state.lipSyncLevel * 0.025f)
            val camDist = 3.2f

            for (v in 0 until vertCount) {
                val x = mesh.positionsXyz[v * 3]
                val y = mesh.positionsXyz[v * 3 + 1]
                val z = mesh.positionsXyz[v * 3 + 2]

                val x1 = x * cosY - z * sinY
                val z1 = x * sinY + z * cosY
                val y2 = y * cosP - z1 * sinP
                val z2 = y * sinP + z1 * cosP

                val perspective = camDist / (camDist - z2).coerceAtLeast(0.6f)
                projX[v] = halfW + x1 * scale * perspective
                projY[v] = halfH - y2 * scale * perspective
                rotZ[v] = z2
            }

            var visibleCount = 0
            for (t in 0 until triCount) {
                val tri = mesh.triangles[t]
                val nx1 = tri.nx * cosY - tri.nz * sinY
                val nz1 = tri.nx * sinY + tri.nz * cosY
                val ny2 = tri.ny * cosP - nz1 * sinP
                val nz2 = tri.ny * sinP + nz1 * cosP

                if (nz2 > -0.15f) {
                    triAvgZ[t] = (rotZ[tri.i0] + rotZ[tri.i1] + rotZ[tri.i2]) * 0.333f
                    depthOrder[visibleCount++] = t
                }
            }

            depthOrder.sortWith(
                comparator = { a, b -> triAvgZ[a].compareTo(triAvgZ[b]) },
                fromIndex = 0,
                toIndex = visibleCount,
            )

            val lx = 0.48f
            val ly = 0.62f
            val lz = 0.62f

            for (idx in 0 until visibleCount) {
                val tri = mesh.triangles[depthOrder[idx]]
                val nx1 = tri.nx * cosY - tri.nz * sinY
                val nz1 = tri.nx * sinY + tri.nz * cosY
                val ny2 = tri.ny * cosP - nz1 * sinP
                val nz2 = tri.ny * sinP + nz1 * cosP

                val diffuse = (nx1 * lx + ny2 * ly + nz2 * lz).coerceIn(0f, 1f)
                val rim = (1f - nz2.coerceIn(0f, 1f)) * (0.4f + state.lipSyncLevel * 0.45f)
                val shade = (0.18f + diffuse * 0.65f + rim * 0.32f).coerceIn(0.15f, 1f)

                val fillColor = Color(
                    red = (moodColor.red * shade * 0.72f + 0.08f).coerceIn(0f, 1f),
                    green = (moodColor.green * shade * 0.82f + 0.10f).coerceIn(0f, 1f),
                    blue = (moodColor.blue * shade + 0.22f).coerceIn(0f, 1f),
                    alpha = 0.94f,
                )

                scratchPath.reset()
                scratchPath.moveTo(projX[tri.i0], projY[tri.i0])
                scratchPath.lineTo(projX[tri.i1], projY[tri.i1])
                scratchPath.lineTo(projX[tri.i2], projY[tri.i2])
                scratchPath.close()

                drawPath(path = scratchPath, color = fillColor)
                drawPath(
                    path = scratchPath,
                    color = moodColor.copy(alpha = 0.22f + rim * 0.25f),
                    style = Stroke(width = 0.8f),
                )
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            nexioColors.splashBackground,
                            moodColor.copy(alpha = 0.18f),
                            nexioColors.splashBackground,
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ViewInAr,
                    contentDescription = "Mounted GLB character",
                    tint = moodColor,
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    text = state.assetSlot.modelLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                )
                Text(
                    text = state.assetSlot.rendererBackend,
                    style = MaterialTheme.typography.labelSmall,
                    color = moodColor,
                )
            }
        }
    }
}

/**
 * Floating Mini / Side-Docked NEXIO avatar overlay rendered when minimized from the 3D stage.
 */
@Composable
fun FloatingCharacterOverlay(
    state: CharacterState,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val isSideDocked = state.viewportMode == CharacterViewportMode.SIDE_DOCKED
    val statusDotColor = when (state.expression) {
        CharacterExpression.SPEAKING -> nexioColors.success
        CharacterExpression.THINKING -> nexioColors.violetGlow
        CharacterExpression.ALERT -> MaterialTheme.colorScheme.error
        else -> nexioColors.cyanGlow
    }

    Surface(
        modifier = modifier
            .testTag("character_floating_overlay"),
        shape = if (isSideDocked) {
            RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)
        } else {
            RoundedCornerShape(24.dp)
        },
        color = nexioColors.splashBackground.copy(alpha = 0.96f),
        shadowElevation = 8.dp,
        border = BorderStroke(1.2.dp, statusDotColor.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.assetSlot.isAssetLoaded) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(statusDotColor.copy(alpha = 0.16f))
                        .border(1.2.dp, statusDotColor, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    val mesh = state.loadedMesh
                    if (mesh != null) {
                        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                            val cx = size.width * 0.5f
                            val cy = size.height * 0.5f
                            val sc = size.minDimension * 0.42f * (1f + state.lipSyncLevel * 0.12f)
                            val step = (mesh.triangles.size / 64).coerceAtLeast(1)
                            var i = 0
                            while (i < mesh.triangles.size) {
                                val t = mesh.triangles[i]
                                val x0 = cx + mesh.positionsXyz[t.i0 * 3] * sc
                                val y0 = cy - mesh.positionsXyz[t.i0 * 3 + 1] * sc
                                val x1 = cx + mesh.positionsXyz[t.i1 * 3] * sc
                                val y1 = cy - mesh.positionsXyz[t.i1 * 3 + 1] * sc
                                drawLine(
                                    color = statusDotColor.copy(alpha = 0.85f),
                                    start = Offset(x0, y0),
                                    end = Offset(x1, y1),
                                    strokeWidth = 1.dp.toPx(),
                                )
                                i += step
                            }
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.ViewInAr,
                            contentDescription = "Active GLB mini avatar",
                            tint = statusDotColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            } else {
                Image(
                    painter = painterResource(id = R.drawable.img_nexio_character_1796730899459),
                    contentDescription = "NEXIO companion mini portrait",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .border(1.2.dp, statusDotColor, CircleShape),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (state.assetSlot.isAssetLoaded) "NEXIO 3D" else "NEXIO",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = state.expression.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusDotColor,
                    )
                    if (state.lipSyncLevel > 0.05f) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(4.dp + (8.dp * state.lipSyncLevel))
                                .clip(CircleShape)
                                .background(statusDotColor),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(2.dp))
            IconButton(
                onClick = onExpand,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("floating_avatar_expand"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.OpenInFull,
                    contentDescription = "Open Voice & 3D stage",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("floating_avatar_dismiss"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Minimize avatar",
                    tint = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
