package com.example.modules.character

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.components.NexioLogoEmblem
import com.example.ui.theme.LocalNexioColors

/**
 * Dedicated 3D Character Viewport slot.
 * Renders a live holographic fallback stage when no .glb/.gltf model asset is mounted,
 * while exposing expression, gesture, lip-sync bars, and viewport mode hooks.
 */
@Composable
fun CharacterViewport(
    state: CharacterState,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val infiniteTransition = rememberInfiniteTransition(label = "character_stage_anim")
    val breathing by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathing",
    )

    val moodColor = when (state.expression) {
        CharacterExpression.SPEAKING -> nexioColors.cyanGlow
        CharacterExpression.LISTENING -> nexioColors.cobaltGlow
        CharacterExpression.THINKING -> nexioColors.violetGlow
        CharacterExpression.ALERT -> MaterialTheme.colorScheme.error
        CharacterExpression.FRIENDLY, CharacterExpression.NEUTRAL -> nexioColors.cyanGlow
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(236.dp)
            .testTag("character_3d_viewport"),
        shape = MaterialTheme.shapes.extraLarge,
        color = nexioColors.splashBackground,
        border = BorderStroke(1.dp, moodColor.copy(alpha = 0.45f)),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Holographic stage grid & reactive expression rings
            Canvas(modifier = Modifier.fillMaxSize()) {
                val gridStep = 28.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawLine(
                        color = nexioColors.cobaltGlow.copy(alpha = 0.08f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1f,
                    )
                    x += gridStep
                }
                var y = 0f
                while (y < size.height) {
                    drawLine(
                        color = nexioColors.cobaltGlow.copy(alpha = 0.08f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f,
                    )
                    y += gridStep
                }

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(moodColor.copy(alpha = 0.24f), Color.Transparent),
                        center = center,
                        radius = size.minDimension * 0.55f,
                    ),
                )

                drawCircle(
                    color = moodColor.copy(alpha = 0.45f),
                    radius = (size.minDimension * 0.31f) * breathing,
                    style = Stroke(width = 2.dp.toPx()),
                )

                drawCircle(
                    color = nexioColors.violetGlow.copy(alpha = 0.30f),
                    radius = (size.minDimension * 0.38f) * (2f - breathing),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }

            // Top badge showing GLB/GLTF slot readiness
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.08f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ViewInAr,
                            contentDescription = "3D model viewport slot",
                            tint = moodColor,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (state.assetSlot.isAssetLoaded) {
                                "GLB Active"
                            } else {
                                "3D Fallback · GLB/GLTF Ready"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.88f),
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = moodColor.copy(alpha = 0.18f),
                ) {
                    Text(
                        text = state.expression.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = moodColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            // Center emblem + reactive lip-sync waveform
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                NexioLogoEmblem(size = 86.dp)

                // Lip-sync level indicator bars
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.height(22.dp),
                ) {
                    val weights = listOf(0.45f, 0.78f, 1.0f, 0.78f, 0.45f)
                    weights.forEach { weight ->
                        val activeHeight = 5.dp + (15.dp * state.lipSyncLevel * weight)
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .height(activeHeight)
                                .clip(CircleShape)
                                .background(moodColor),
                        )
                    }
                }
            }

            // Bottom gesture & viewport telemetry bar
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Gesture: ${state.gesture.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f),
                )
                Text(
                    text = "Mode: ${state.viewportMode.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f),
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

    Surface(
        modifier = modifier
            .testTag("character_floating_overlay"),
        shape = if (isSideDocked) {
            RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)
        } else {
            RoundedCornerShape(24.dp)
        },
        color = nexioColors.splashBackground.copy(alpha = 0.95f),
        shadowElevation = 8.dp,
        border = BorderStroke(1.2.dp, nexioColors.cyanGlow.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NexioLogoEmblem(size = 40.dp)
            Column {
                Text(
                    text = "NEXIO",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                )
                Text(
                    text = state.expression.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = nexioColors.cyanGlow,
                )
            }
            Spacer(modifier = Modifier.width(2.dp))
            IconButton(
                onClick = onExpand,
                modifier = Modifier
                    .size(36.dp)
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
                    .size(36.dp)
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
