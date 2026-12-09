package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.ai.AiError
import com.example.core.ai.ConnectionStatus
import com.example.core.entitlement.EntitlementState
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

    val containerColor = accent.copy(alpha = if (nexioColors.isDark) 0.14f else 0.10f)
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
            border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = CircleShape,
            color = containerColor,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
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
        !isNetworkAvailable -> "Offline · Saved API key and local voice tools are ready."
        status is ConnectionStatus.DegradedOrError -> status.error.message
        else -> "Network unstable · Tap Retry."
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = nexioColors.warning.copy(alpha = if (nexioColors.isDark) 0.13f else 0.09f),
        border = BorderStroke(1.dp, nexioColors.warning.copy(alpha = 0.38f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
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
            TextButton(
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
            color = nexioColors.glassSurface,
            border = BorderStroke(1.dp, nexioColors.cyanGlow.copy(alpha = 0.30f)),
        ) {
            Text(
                text = activeModelId,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Surface(
            onClick = onOmClick,
            shape = CircleShape,
            color = omAccent.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, omAccent.copy(alpha = 0.36f)),
        ) {
            Text(
                text = omText,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = omAccent,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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
        isPro && remainingDays != null -> "Pro · ${remainingDays}d"
        isPro -> "Pro"
        else -> "Free"
    }
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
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
            color = accent.copy(alpha = if (nexioColors.isDark) 0.14f else 0.10f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = CircleShape,
            color = accent.copy(alpha = if (nexioColors.isDark) 0.14f else 0.10f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
            content = content,
        )
    }
}

@Composable
fun ProEndedRenewCard(
    onRenewClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("pro_ended_renew_card"),
        shape = RoundedCornerShape(20.dp),
        color = nexioColors.warning.copy(alpha = if (nexioColors.isDark) 0.14f else 0.10f),
        border = BorderStroke(1.dp, nexioColors.warning.copy(alpha = 0.42f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Pro ended - renew",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Dropped to Free tier. Sign in & redeem a code to continue Pro.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onRenewClick,
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .testTag("pro_ended_renew_button"),
            ) {
                Text("Renew")
            }
        }
    }
}

@Composable
fun LockedFeatureChip(
    label: String = "Unlock Pro",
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
        border = BorderStroke(1.dp, accent.copy(alpha = 0.40f)),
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
fun ProActivationDialog(
    entitlementState: EntitlementState,
    onGoogleSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSyncStatus: () -> Unit,
    onSubmitCode: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var codeInput by rememberSaveable { mutableStateOf("") }
    val nexioColors = LocalNexioColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (entitlementState.isPro) Icons.Rounded.AutoAwesome else Icons.Rounded.Lock,
                contentDescription = "NEXIO Pro access",
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                when {
                    entitlementState.isPro -> "NEXIO Pro · ${entitlementState.remainingDays ?: 0} days left"
                    entitlementState.proEndedNeedsRenew -> "Pro ended - renew"
                    else -> "Activate 30-Day Pro"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Free features work with no sign-in. Sign in with Google (optional) to redeem a Pro code or sync Pro across up to 2 devices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Google Sign-In status card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, nexioColors.glassBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (entitlementState.isSignedIn) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AccountCircle,
                                        contentDescription = "Signed in account",
                                        tint = nexioColors.success,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column {
                                        Text(
                                            text = entitlementState.accountEmail ?: "Google Account",
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (entitlementState.isPro) {
                                                "Pro active · ${entitlementState.remainingDays ?: 0}d left"
                                            } else {
                                                "Signed in · Ready to redeem"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                TextButton(
                                    onClick = onSignOut,
                                    enabled = !entitlementState.authBusy,
                                    modifier = Modifier.testTag("pro_dialog_sign_out_button"),
                                ) {
                                    Text("Sign out")
                                }
                            }
                            OutlinedButton(
                                onClick = onSyncStatus,
                                enabled = !entitlementState.syncBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 42.dp),
                            ) {
                                if (entitlementState.syncBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(if (entitlementState.syncBusy) "Checking server…" else "Check Pro Status")
                            }
                        } else {
                            OutlinedButton(
                                onClick = onGoogleSignIn,
                                enabled = !entitlementState.authBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("pro_google_sign_in_button"),
                            ) {
                                if (entitlementState.authBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text("Signing in…")
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.AccountCircle,
                                        contentDescription = "Sign in with Google",
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text("Sign in with Google")
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("license_code_input"),
                    label = { Text("Redeem code") },
                    placeholder = { Text("Enter Pro code") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (codeInput.isNotBlank() && !entitlementState.redeemBusy) {
                                onSubmitCode(codeInput)
                            }
                        },
                    ),
                )

                val errMsg = entitlementState.authError ?: entitlementState.licenseError
                if (!errMsg.isNullOrBlank()) {
                    Text(
                        text = errMsg,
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
                enabled = codeInput.isNotBlank() && !entitlementState.redeemBusy,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("license_activate_button"),
            ) {
                if (entitlementState.redeemBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                }
                Text(if (entitlementState.redeemBusy) "Redeeming…" else "Redeem Code")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("license_cancel_button"),
            ) {
                Text("Close")
            }
        },
    )
}

@Composable
fun EnterLicenseCodeDialog(
    currentError: String?,
    onDismiss: () -> Unit,
    onSubmitCode: (String) -> Unit,
) {
    ProActivationDialog(
        entitlementState = EntitlementState(licenseError = currentError),
        onGoogleSignIn = {},
        onSignOut = {},
        onSyncStatus = {},
        onSubmitCode = onSubmitCode,
        onDismiss = onDismiss,
    )
}

@Composable
fun NexioSectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Normal,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 1.dp),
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
    val shape = RoundedCornerShape(24.dp)
    val borderBrush = if (accentBorder != null) {
        Brush.linearGradient(
            colors = listOf(accentBorder, accentBorder.copy(alpha = 0.45f)),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                nexioColors.cyanGlow.copy(alpha = if (nexioColors.isDark) 0.28f else 0.22f),
                nexioColors.glassBorder.copy(alpha = if (nexioColors.isDark) 0.55f else 0.72f),
                nexioColors.violetGlow.copy(alpha = if (nexioColors.isDark) 0.24f else 0.18f),
            ),
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        // Soft ambient glass glow layer (hardware blur on Android 12+, clean gradient fallback below API 31)
        val glowModifier = Modifier
            .matchParentSize()
            .padding(4.dp)
            .clip(shape)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        nexioColors.cyanGlow.copy(alpha = if (nexioColors.isDark) 0.09f else 0.05f),
                        nexioColors.violetGlow.copy(alpha = if (nexioColors.isDark) 0.06f else 0.03f),
                        Color.Transparent,
                    ),
                ),
            )
            .let { mod ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    mod.blur(18.dp)
                } else {
                    mod
                }
            }
        Box(modifier = glowModifier)

        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = shape,
            color = nexioColors.glassSurface,
            tonalElevation = if (nexioColors.isDark) 2.dp else 1.dp,
            shadowElevation = if (nexioColors.isDark) 6.dp else 4.dp,
            border = BorderStroke(width = 1.dp, brush = borderBrush),
            content = content,
        )
    }
}
