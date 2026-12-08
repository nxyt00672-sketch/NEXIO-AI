package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.ConnectionStatus
import com.example.core.entitlement.EntitlementTier
import com.example.ui.theme.LocalNexioColors

@Composable
fun NexioLogoEmblem(
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .border(
                width = 1.25.dp,
                brush = Brush.linearGradient(
                    colors = listOf(nexioColors.cyanGlow, nexioColors.violetGlow),
                ),
                shape = RoundedCornerShape(size * 0.28f),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(id = R.drawable.nexio_logo),
            contentDescription = stringResource(R.string.logo_content_description),
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
    }
}

@Composable
fun ConnectionStatusPill(
    status: ConnectionStatus,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val nexioColors = LocalNexioColors.current
    val (label, accent, icon) = when (status) {
        is ConnectionStatus.Connected -> Triple(
            "Gemini Online · ${status.latencyMs}ms",
            nexioColors.success,
            Icons.Rounded.CheckCircle,
        )
        is ConnectionStatus.Checking -> Triple(
            "Testing Connection…",
            nexioColors.cobaltGlow,
            Icons.Rounded.HourglassTop,
        )
        is ConnectionStatus.ConfiguredUnverified -> Triple(
            "Key Saved · Tap to Verify",
            nexioColors.warning,
            Icons.Rounded.Key,
        )
        is ConnectionStatus.NotConfigured -> Triple(
            "API Key Required",
            nexioColors.warning,
            Icons.Rounded.Key,
        )
        is ConnectionStatus.DegradedOrError -> Triple(
            "Connection Issue",
            MaterialTheme.colorScheme.error,
            Icons.Rounded.ErrorOutline,
        )
    }

    val containerColor = accent.copy(alpha = 0.14f)
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = CircleShape,
            color = containerColor,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = CircleShape,
            color = containerColor,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
            content = content,
        )
    }
}

@Composable
fun EntitlementBadge(
    tier: EntitlementTier,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val isPro = tier == EntitlementTier.PRO
    val accent = if (isPro) nexioColors.violetGlow else nexioColors.cyanGlow
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = accent.copy(alpha = 0.15f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = if (isPro) Icons.Rounded.AutoAwesome else Icons.Rounded.Lock,
                contentDescription = "${tier.displayName} tier",
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "${tier.displayName.uppercase()} · NO ADS",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
            )
        }
    }
}

@Composable
fun NexioSectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.size(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun NexioGlassCard(
    modifier: Modifier = Modifier,
    accentBorder: Color? = null,
    content: @Composable () -> Unit,
) {
    val nexioColors = LocalNexioColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(
            width = 1.dp,
            color = accentBorder ?: nexioColors.glassBorder.copy(alpha = 0.65f),
        ),
        content = content,
    )
}
