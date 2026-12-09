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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.testTag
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
import com.example.core.ai.AiError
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
    isNetworkAvailable: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val nexioColors = LocalNexioColors.current
    val (label, accent, icon) = when {
        !isNetworkAvailable -> Triple(
            "Offline · Key Safe",
            nexioColors.warning,
            Icons.Rounded.ErrorOutline,
        )
        status is ConnectionStatus.Connected -> Triple(
            "Connected · ${status.latencyMs}ms",
            nexioColors.success,
            Icons.Rounded.CheckCircle,
        )
        status is ConnectionStatus.Checking -> Triple(
            "Testing…",
            nexioColors.cobaltGlow,
            Icons.Rounded.HourglassTop,
        )
        status is ConnectionStatus.ConfiguredUnverified -> Triple(
            "Key Saved · Test",
            nexioColors.warning,
            Icons.Rounded.Key,
        )
        status is ConnectionStatus.NotConfigured -> Triple(
            "API Key Required",
            nexioColors.warning,
            Icons.Rounded.Key,
        )
        status is ConnectionStatus.DegradedOrError -> when (status.error) {
            is AiError.InvalidApiKey -> Triple(
                "Invalid Key",
                MaterialTheme.colorScheme.error,
                Icons.Rounded.ErrorOutline,
            )
            is AiError.MissingApiKey -> Triple(
                "Missing Key",
                nexioColors.warning,
                Icons.Rounded.Key,
            )
            is AiError.QuotaExceeded -> Triple(
                "Quota Limit",
                MaterialTheme.colorScheme.error,
                Icons.Rounded.ErrorOutline,
            )
            is AiError.RateLimited -> Triple(
                "Rate Limit",
                nexioColors.warning,
                Icons.Rounded.HourglassTop,
            )
            is AiError.Timeout -> Triple(
                "Timeout · Retry",
                nexioColors.warning,
                Icons.Rounded.ErrorOutline,
            )
            is AiError.NetworkUnavailable -> Triple(
                "Network Error",
                nexioColors.warning,
                Icons.Rounded.ErrorOutline,
            )
            is AiError.ClientError -> Triple(
                if (status.error.statusCode == 404) "Model Unavailable" else "Model Error",
                nexioColors.warning,
                Icons.Rounded.ErrorOutline,
            )
            is AiError.ServerError -> Triple(
                "Server Busy",
                nexioColors.warning,
                Icons.Rounded.ErrorOutline,
            )
            else -> Triple(
                "Connection Error",
                MaterialTheme.colorScheme.error,
                Icons.Rounded.ErrorOutline,
            )
        }
        else -> Triple(
            "API Key Required",
            nexioColors.warning,
            Icons.Rounded.Key,
        )
    }

    val containerColor = accent.copy(alpha = if (nexioColors.isDark) 0.16f else 0.12f)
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
            border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = CircleShape,
            color = containerColor,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
            content = content,
        )
    }
}

@Composable
fun OfflineRetryBanner(
    isNetworkAvailable: Boolean,
    status: ConnectionStatus,
    hasKeyStored: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val retryableFailure = (status as? ConnectionStatus.DegradedOrError)?.error?.retryable == true
    if (isNetworkAvailable && !retryableFailure) return

    val bannerText = when {
        !isNetworkAvailable -> "Offline mode · Local Om & 3D tools work, saved API key intact."
        status is ConnectionStatus.DegradedOrError -> status.error.message
        else -> "Network unstable · Tap Retry."
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = nexioColors.warning.copy(alpha = if (nexioColors.isDark) 0.14f else 0.10f),
        border = BorderStroke(1.dp, nexioColors.warning.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = "Network status alert",
                tint = nexioColors.warning,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = bannerText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.TextButton(
                onClick = if (hasKeyStored) onRetry else onOpenSettings,
            ) {
                Text(if (hasKeyStored) "Retry" else "Settings")
            }
        }
    }
}

@Composable
fun SyncModuleChipsRow(
    activeModelId: String,
    omGuardianEnabled: Boolean,
    omProfileEnrolled: Boolean,
    onModelClick: () -> Unit,
    onOmClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val omAccent = when {
        omGuardianEnabled -> nexioColors.success
        omProfileEnrolled -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val omText = when {
        omGuardianEnabled -> "Om: Active"
        omProfileEnrolled -> "Om: Ready"
        else -> "Om: Setup"
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onModelClick,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, nexioColors.cyanGlow.copy(alpha = 0.35f)),
        ) {
            Text(
                text = "Model: $activeModelId",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Surface(
            onClick = onOmClick,
            shape = CircleShape,
            color = omAccent.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, omAccent.copy(alpha = 0.42f)),
        ) {
            Text(
                text = omText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = omAccent,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
fun EntitlementBadge(
    tier: EntitlementTier,
    remainingDays: Int? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val isPro = tier == EntitlementTier.PRO
    val accent = if (isPro) nexioColors.violetGlow else nexioColors.cyanGlow
    val badgeLabel = when {
        isPro && remainingDays != null -> "PREMIUM · ${remainingDays}d"
        isPro -> "PREMIUM"
        else -> "FREE"
    }
    val content: @Composable () -> Unit = {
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
                text = badgeLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
            )
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = CircleShape,
            color = accent.copy(alpha = if (nexioColors.isDark) 0.16f else 0.12f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = CircleShape,
            color = accent.copy(alpha = if (nexioColors.isDark) 0.16f else 0.12f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
            content = content,
        )
    }
}

@Composable
fun LockedFeatureChip(
    label: String = "Enter code",
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val accent = nexioColors.violetGlow
    Surface(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 36.dp),
        shape = CircleShape,
        color = accent.copy(alpha = if (nexioColors.isDark) 0.14f else 0.10f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = "Locked feature",
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun EnterLicenseCodeDialog(
    currentError: String?,
    onDismiss: () -> Unit,
    onSubmitCode: (String) -> Unit,
) {
    var codeInput by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = "Enter license code",
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text("Activate Premium")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter your signed license code to unlock Unlimited Live, Girlfriend mode, Screen Reading, and System Audio.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("license_code_input"),
                    label = { Text("License code") },
                    placeholder = { Text("NEXIO1.••••") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (codeInput.isNotBlank()) {
                                onSubmitCode(codeInput)
                            }
                        },
                    ),
                )
                if (!currentError.isNullOrBlank()) {
                    Text(
                        text = currentError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("license_error_text"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmitCode(codeInput) },
                enabled = codeInput.isNotBlank(),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("license_activate_button"),
            ) {
                Text("Activate")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("license_cancel_button"),
            ) {
                Text("Cancel")
            }
        },
    )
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
    val borderBrush = if (accentBorder != null) {
        Brush.linearGradient(
            colors = listOf(accentBorder, accentBorder.copy(alpha = 0.55f)),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                nexioColors.cyanGlow.copy(alpha = if (nexioColors.isDark) 0.34f else 0.28f),
                nexioColors.glassBorder.copy(alpha = if (nexioColors.isDark) 0.65f else 0.85f),
                nexioColors.violetGlow.copy(alpha = if (nexioColors.isDark) 0.30f else 0.24f),
            ),
        )
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (nexioColors.isDark) {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        tonalElevation = if (nexioColors.isDark) 2.dp else 1.dp,
        shadowElevation = if (nexioColors.isDark) 0.dp else 2.dp,
        border = BorderStroke(width = 1.dp, brush = borderBrush),
        content = content,
    )
}
