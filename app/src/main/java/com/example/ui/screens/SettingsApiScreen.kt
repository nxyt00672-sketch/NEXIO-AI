package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiError
import com.example.core.ai.ConnectionStatus
import com.example.core.ai.ConnectionUiState
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.EntitlementBadge
import com.example.ui.components.NexioGlassCard
import com.example.ui.components.NexioSectionHeader
import com.example.ui.theme.LocalNexioColors
import com.example.ui.theme.ThemeMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsApiScreen(
    connectionState: ConnectionUiState,
    entitlementState: EntitlementState,
    themeMode: ThemeMode,
    onSaveAndTestKey: (String) -> Unit,
    onTestConnection: () -> Unit,
    onClearKey: () -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onReplayIntro: () -> Unit,
    onToggleProPreview: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val focusManager = LocalFocusManager.current
    var apiKeyInput by rememberSaveable { mutableStateOf("") }
    var showKeyText by rememberSaveable { mutableStateOf(false) }

    val isChecking = connectionState.status is ConnectionStatus.Checking

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    text = "Settings & Gemini API",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            // 1. Live Connection & Diagnostics Card
            item {
                NexioGlassCard(
                    accentBorder = when (connectionState.status) {
                        is ConnectionStatus.Connected -> nexioColors.success.copy(alpha = 0.5f)
                        is ConnectionStatus.DegradedOrError -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                        else -> nexioColors.cyanGlow.copy(alpha = 0.4f)
                    },
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ConnectionStatusPill(status = connectionState.status)
                            if (isChecking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.5.dp,
                                )
                            }
                        }

                        ConnectionStatusDetails(connectionState = connectionState)

                        connectionState.keyMetadata?.let { meta ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Security,
                                    contentDescription = "Hardware encrypted storage",
                                    tint = nexioColors.cyanGlow,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "${meta.maskedPreview} · ${meta.encryptionStandard}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // 2. User Gemini API Key Vault Form
            item {
                NexioSectionHeader(
                    title = "Personal Gemini API Key",
                    subtitle = "Encrypted locally with Android Keystore. Never embedded in the APK.",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_key_input"),
                            label = {
                                Text(
                                    if (connectionState.hasKeyStored) {
                                        "Paste new Gemini API key to replace"
                                    } else {
                                        "Paste Google Gemini API key"
                                    },
                                )
                            },
                            placeholder = { Text("AIzaSy...") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Key,
                                    contentDescription = null,
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { showKeyText = !showKeyText },
                                    modifier = Modifier.testTag("api_key_visibility_toggle"),
                                ) {
                                    Icon(
                                        imageVector = if (showKeyText) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (showKeyText) {
                                            "Hide API key"
                                        } else {
                                            "Show API key"
                                        },
                                    )
                                }
                            },
                            visualTransformation = if (showKeyText) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    focusManager.clearFocus()
                                    if (apiKeyInput.isNotBlank()) {
                                        onSaveAndTestKey(apiKeyInput)
                                        apiKeyInput = ""
                                    }
                                },
                            ),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    onSaveAndTestKey(apiKeyInput)
                                    if (apiKeyInput.trim().length >= 16) {
                                        apiKeyInput = ""
                                    }
                                },
                                enabled = apiKeyInput.isNotBlank() && !isChecking,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_test_api_key_button"),
                            ) {
                                Text("Save & Test Key")
                            }

                            OutlinedButton(
                                onClick = onTestConnection,
                                enabled = connectionState.hasKeyStored && !isChecking,
                                modifier = Modifier.testTag("test_connection_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Test saved key",
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Test")
                            }
                        }

                        if (connectionState.hasKeyStored) {
                            OutlinedButton(
                                onClick = {
                                    apiKeyInput = ""
                                    onClearKey()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("clear_api_key_button"),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
                                ),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Remove saved API key",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(
                                    text = "Remove Saved Key",
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }

            // 3. Model Selection & Provider Architecture
            item {
                NexioSectionHeader(
                    title = "AI Provider & Model",
                    subtitle = "Provider: ${connectionState.providerName} (extensible provider interface)",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            connectionState.supportedModels.forEach { model ->
                                FilterChip(
                                    selected = model.id == connectionState.selectedModelId,
                                    onClick = { onSelectModel(model.id) },
                                    label = { Text(model.displayName) },
                                    modifier = Modifier.testTag("model_chip_${model.id}"),
                                )
                            }
                        }

                        val selectedModelObj = connectionState.supportedModels
                            .firstOrNull { it.id == connectionState.selectedModelId }
                        if (selectedModelObj != null) {
                            Text(
                                text = "${selectedModelObj.id} — ${selectedModelObj.summary}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 4. Theme Controller & Brand Intro
            item {
                NexioSectionHeader(
                    title = "Appearance & Brand Intro",
                    subtitle = "Switch seamlessly between System, Light, and Dark modes",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val modes = ThemeMode.entries
                            modes.forEachIndexed { index, mode ->
                                SegmentedButton(
                                    selected = themeMode == mode,
                                    onClick = { onSelectThemeMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = modes.size,
                                    ),
                                    modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}"),
                                ) {
                                    Text(mode.label)
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = onReplayIntro,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_replay_intro_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Replay 5s Animated Brand Intro")
                        }
                    }
                }
            }

            // 5. Entitlement Base (Free vs Pro, Zero Ads, Zero Payment Gateways)
            item {
                NexioSectionHeader(
                    title = "Entitlement & Privacy",
                    subtitle = "Zero ads, zero tracking, and no payment gateway in this foundation",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Current Plan",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            EntitlementBadge(tier = entitlementState.tier)
                        }

                        FeatureGate.entries.forEach { gate ->
                            val unlocked = entitlementState.hasAccess(gate)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = if (unlocked) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
                                    contentDescription = if (unlocked) "Unlocked" else "Pro gated",
                                    tint = if (unlocked) nexioColors.success else nexioColors.violetGlow,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = gate.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    )
                                    Text(
                                        text = gate.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Preview Pro Gate Unlock",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                )
                                Text(
                                    text = "Foundation toggle to test Pro UI states (no billing)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = entitlementState.isPreviewOverrideActive,
                                onCheckedChange = onToggleProPreview,
                                modifier = Modifier.testTag("pro_preview_switch"),
                            )
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ConnectionStatusDetails(connectionState: ConnectionUiState) {
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val checkedLabel = connectionState.lastCheckedAtMillis?.let {
        "Last check: ${timeFormatter.format(Date(it))}"
    }

    when (val status = connectionState.status) {
        is ConnectionStatus.NotConfigured -> {
            Text(
                text = "Paste your own Gemini API key below. Your key stays encrypted on this device and authenticates requests directly via header.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ConnectionStatus.ConfiguredUnverified -> {
            Text(
                text = "Key is securely stored. Tap Test to verify live connectivity and quota with Gemini.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ConnectionStatus.Checking -> {
            Text(
                text = "Running resilient health check with timeout & backoff protection...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ConnectionStatus.Connected -> {
            val modelsCount = connectionState.discoveredRemoteModels.size
            Text(
                text = "Healthy connection to ${status.activeModel} (${status.latencyMs} ms). " +
                    if (modelsCount > 0) "$modelsCount Gemini models reachable." else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        is ConnectionStatus.DegradedOrError -> {
            val hint = when (status.error) {
                is AiError.InvalidApiKey -> "Check that your key was copied cleanly from Google AI Studio."
                is AiError.QuotaExceeded -> "Quota exhausted for this key's project."
                is AiError.RateLimited -> "Temporary rate limit; retry safely in a moment."
                is AiError.Timeout, is AiError.NetworkUnavailable -> "Check network connectivity and retry."
                else -> "Connection manager remains active and isolated."
            }
            Text(
                text = "${status.error.message} $hint",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    if (checkedLabel != null) {
        Text(
            text = "$checkedLabel · Checks: ${connectionState.successfulChecks}/${connectionState.totalHealthChecks}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
