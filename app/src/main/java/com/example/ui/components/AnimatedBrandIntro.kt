package com.example.ui.components

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.ui.theme.LocalNexioColors
import kotlinx.coroutines.delay

/**
 * Full-screen 5-second animated logo intro powered by [R.raw.nexio_logo_animation]
 * via TextureView + MediaPlayer, with automatic static emblem + glowing energy ring fallback
 * and instant Skip control.
 */
@Composable
fun AnimatedBrandIntro(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val nexioColors = LocalNexioColors.current
    val latestOnFinished by rememberUpdatedState(onFinished)

    var useStaticFallback by remember { mutableStateOf(false) }
    var isVideoPrepared by remember { mutableStateOf(false) }
    var hasCompleted by remember { mutableStateOf(false) }

    fun completeOnce() {
        if (!hasCompleted) {
            hasCompleted = true
            latestOnFinished()
        }
    }

    // Safety timeout guarantees the user never stalls if a device codec hangs.
    LaunchedEffect(Unit) {
        delay(6_500L)
        completeOnce()
    }

    // If static fallback activates, settle briefly and transition into the app.
    LaunchedEffect(useStaticFallback) {
        if (useStaticFallback) {
            delay(2_200L)
            completeOnce()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(nexioColors.splashBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
    ) {
        // Subtle radial ambient glow behind the logo stage
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        nexioColors.cobaltGlow.copy(alpha = 0.22f),
                        nexioColors.violetGlow.copy(alpha = 0.10f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = size.minDimension * 0.55f,
                ),
            )
        }

        // Top-right Skip action
        FilledTonalButton(
            onClick = { completeOnce() },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .testTag("intro_skip_button"),
            shape = CircleShape,
        ) {
            Text(
                text = stringResource(R.string.intro_skip),
                style = MaterialTheme.typography.labelLarge,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = stringResource(R.string.intro_skip),
                modifier = Modifier
                    .padding(start = 6.dp)
                    .size(16.dp),
            )
        }

        // Centerpiece stage: MP4 video with seamless static fallback
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .widthIn(max = 380.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(32.dp))
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                nexioColors.cyanGlow.copy(alpha = 0.45f),
                                nexioColors.violetGlow.copy(alpha = 0.35f),
                            ),
                        ),
                        shape = RoundedCornerShape(32.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (!useStaticFallback) {
                    NexioVideoStage(
                        videoResId = R.raw.nexio_logo_animation,
                        onPrepared = { isVideoPrepared = true },
                        onCompleted = { completeOnce() },
                        onError = { useStaticFallback = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Static emblem fallback shown while preparing or if video codec fails
                androidx.compose.animation.AnimatedVisibility(
                    visible = useStaticFallback || !isVideoPrepared,
                    enter = fadeIn(tween(250)),
                    exit = fadeOut(tween(300)),
                ) {
                    StaticPulseLogoFallback(modifier = Modifier.fillMaxSize())
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(nexioColors.cyanGlow),
                )
                Text(
                    text = stringResource(R.string.intro_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.78f),
                )
            }
        }
    }
}

@Composable
private fun NexioVideoStage(
    videoResId: Int,
    onPrepared: () -> Unit,
    onCompleted: () -> Unit,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mediaPlayer = remember { MediaPlayer() }
    var activeSurface by remember { mutableStateOf<Surface?>(null) }

    DisposableEffect(videoResId) {
        onDispose {
            runCatching {
                if (mediaPlayer.isPlaying) mediaPlayer.stop()
                mediaPlayer.release()
            }
            activeSurface?.release()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        surfaceTexture: SurfaceTexture,
                        width: Int,
                        height: Int,
                    ) {
                        val surface = Surface(surfaceTexture)
                        activeSurface = surface
                        try {
                            mediaPlayer.reset()
                            mediaPlayer.setSurface(surface)
                            val uri = Uri.parse("android.resource://${ctx.packageName}/$videoResId")
                            mediaPlayer.setDataSource(ctx, uri)
                            mediaPlayer.isLooping = false
                            mediaPlayer.setOnPreparedListener { mp ->
                                onPrepared()
                                mp.start()
                            }
                            mediaPlayer.setOnCompletionListener {
                                onCompleted()
                            }
                            mediaPlayer.setOnErrorListener { _, _, _ ->
                                onError()
                                true
                            }
                            mediaPlayer.prepareAsync()
                        } catch (_: Exception) {
                            onError()
                        }
                    }

                    override fun onSurfaceTextureSizeChanged(
                        surface: SurfaceTexture,
                        width: Int,
                        height: Int,
                    ) = Unit

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        runCatching { mediaPlayer.setSurface(null) }
                        activeSurface?.release()
                        activeSurface = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        },
    )
}

@Composable
private fun StaticPulseLogoFallback(modifier: Modifier = Modifier) {
    val nexioColors = LocalNexioColors.current
    val infiniteTransition = rememberInfiniteTransition(label = "nexio_fallback_pulse")
    val ringScale by infiniteTransition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring_scale",
    )
    val ringAlpha by infiniteTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring_alpha",
    )

    Box(
        modifier = modifier.background(nexioColors.splashBackground),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = nexioColors.cyanGlow.copy(alpha = ringAlpha),
                radius = (size.minDimension * 0.42f) * ringScale,
                style = Stroke(width = 3.dp.toPx()),
            )
            drawCircle(
                color = nexioColors.violetGlow.copy(alpha = ringAlpha * 0.65f),
                radius = (size.minDimension * 0.34f) * ringScale,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        Image(
            painter = painterResource(id = R.drawable.nexio_logo),
            contentDescription = stringResource(R.string.logo_content_description),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize(0.86f)
                .clip(RoundedCornerShape(24.dp))
                .alpha(0.96f),
        )
    }
}
