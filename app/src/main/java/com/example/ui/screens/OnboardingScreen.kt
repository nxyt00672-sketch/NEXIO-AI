package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.permissions.NexioPermissionType
import com.example.core.profile.UserProfileState
import com.example.ui.components.NexioGlassCard
import com.example.ui.components.NexioLogoEmblem
import com.example.ui.components.PermissionItemCard
import com.example.ui.components.rememberNexioPermissionCoordinator
import com.example.ui.theme.LocalNexioColors

private enum class OnboardingStep {
    PROFILE,
    PERMISSIONS,
}

@Composable
fun OnboardingScreen(
    initialProfile: UserProfileState,
    onSaveProfile: (preferredName: String, ageInput: String?, markCompleted: Boolean) -> Unit,
    onSkipAll: (preferredName: String, ageInput: String?) -> Unit,
    onSyncMicPermission: (Boolean) -> Unit,
    onSyncAccessibilityPermission: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val focusManager = LocalFocusManager.current
    var step by rememberSaveable { mutableStateOf(OnboardingStep.PROFILE) }
    var nameInput by rememberSaveable(initialProfile.preferredName) {
        mutableStateOf(initialProfile.preferredName)
    }
    var ageInput by rememberSaveable(initialProfile.age) {
        mutableStateOf(initialProfile.age?.toString().orEmpty())
    }

    val permissionCoordinator = rememberNexioPermissionCoordinator(
        onSyncMicPermission = onSyncMicPermission,
        onSyncAccessibilityPermission = onSyncAccessibilityPermission,
    )

    BackHandler(enabled = step == OnboardingStep.PERMISSIONS) {
        step = OnboardingStep.PROFILE
    }

    val parsedAge = ageInput.trim().toIntOrNull()
    val hasInvalidAge = ageInput.isNotBlank() && (parsedAge == null || parsedAge !in 1..120)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        nexioColors.gradientStart,
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top bar with Brand Emblem, step progress, and always-accessible Skip button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NexioLogoEmblem(size = 38.dp)
                    Column {
                        Text(
                            text = "NEXIO AI",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = if (step == OnboardingStep.PROFILE) "Step 1 of 2 · Profile" else "Step 2 of 2 · Permissions",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                TextButton(
                    onClick = {
                        focusManager.clearFocus()
                        onSkipAll(nameInput, ageInput)
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("onboarding_skip_button"),
                ) {
                    Text("Skip")
                }
            }

            LinearProgressIndicator(
                progress = { if (step == OnboardingStep.PROFILE) 0.5f else 1f },
                modifier = Modifier.fillMaxWidth(),
            )

            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f),
                label = "onboarding_step",
            ) { currentStep ->
                when (currentStep) {
                    OnboardingStep.PROFILE -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            item {
                                Text(
                                    text = "How should NEXIO call you?",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Saved locally on your device so NEXIO addresses you naturally in chat and voice.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            item {
                                NexioGlassCard {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = nameInput,
                                            onValueChange = { if (it.length <= 40) nameInput = it },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("onboarding_name_input"),
                                            label = { Text("Preferred Name") },
                                            placeholder = { Text("e.g. Boss or Saif Raja") },
                                            singleLine = true,
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Rounded.Badge,
                                                    contentDescription = null,
                                                )
                                            },
                                            keyboardOptions = KeyboardOptions(
                                                capitalization = KeyboardCapitalization.Words,
                                                imeAction = ImeAction.Next,
                                            ),
                                        )

                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            listOf("Boss", "Saif Raja").forEach { suggestion ->
                                                FilterChip(
                                                    selected = nameInput.trim().equals(suggestion, ignoreCase = true),
                                                    onClick = { nameInput = suggestion },
                                                    label = { Text(suggestion) },
                                                    modifier = Modifier.testTag("onboarding_name_chip_${suggestion.lowercase().replace(' ', '_')}"),
                                                )
                                            }
                                        }

                                        OutlinedTextField(
                                            value = ageInput,
                                            onValueChange = { raw ->
                                                val digits = raw.filter { it.isDigit() }.take(3)
                                                ageInput = digits
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("onboarding_age_input"),
                                            label = { Text("Age (optional)") },
                                            placeholder = { Text("e.g. 24") },
                                            singleLine = true,
                                            isError = hasInvalidAge,
                                            supportingText = if (hasInvalidAge) {
                                                { Text("Enter a valid age between 1 and 120, or leave blank.") }
                                            } else {
                                                null
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Rounded.Cake,
                                                    contentDescription = null,
                                                )
                                            },
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Number,
                                                imeAction = ImeAction.Done,
                                            ),
                                            keyboardActions = KeyboardActions(
                                                onDone = {
                                                    focusManager.clearFocus()
                                                    onSaveProfile(nameInput, ageInput, false)
                                                    step = OnboardingStep.PERMISSIONS
                                                },
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OnboardingStep.PERMISSIONS -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item {
                                Text(
                                    text = "Optional Permissions",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Allow only what you want now. You can skip any permission and grant it later in Settings.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            permissionCoordinator.feedbackNote?.let { note ->
                                item {
                                    Text(
                                        text = note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }

                            items(NexioPermissionType.entries) { permissionType ->
                                PermissionItemCard(
                                    type = permissionType,
                                    granted = permissionCoordinator.snapshot.isGranted(permissionType),
                                    onAllowClick = { permissionCoordinator.request(permissionType) },
                                    usePrimaryButton = true,
                                )
                            }
                        }
                    }
                }
            }

            // Bottom navigation actions
            if (step == OnboardingStep.PROFILE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            focusManager.clearFocus()
                            onSkipAll(nameInput, ageInput)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("onboarding_skip_profile_button"),
                    ) {
                        Text("Skip Setup")
                    }
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            onSaveProfile(nameInput, ageInput, false)
                            step = OnboardingStep.PERMISSIONS
                        },
                        modifier = Modifier
                            .weight(1.3f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("onboarding_next_button"),
                    ) {
                        Text("Next")
                        Spacer(modifier = Modifier.size(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            focusManager.clearFocus()
                            onSkipAll(nameInput, ageInput)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("onboarding_skip_permissions_button"),
                    ) {
                        Text("Skip")
                    }
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            onSaveProfile(nameInput, ageInput, true)
                        },
                        modifier = Modifier
                            .weight(1.4f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("onboarding_finish_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Finish Setup")
                    }
                }
            }
        }
    }
}
