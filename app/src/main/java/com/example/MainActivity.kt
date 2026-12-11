package com.example

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.ai.ConnectionUiState
import com.example.core.entitlement.EntitlementState
import com.example.core.permissions.NexioPermissionHelper
import com.example.core.profile.UserProfileState
import com.example.modules.automation.AutomationPresetsUiState
import com.example.modules.automation.AutomationRulesUiState
import com.example.modules.automation.AutomationUiState
import com.example.modules.automation.YouTubeAutomationUiState
import com.example.modules.character.CharacterState
import com.example.modules.chat.ChatUiState
import com.example.modules.ownervoice.OwnerVoiceState
import com.example.modules.taskagent.TaskAgentUiState
import com.example.modules.voice.OrbUiState
import com.example.modules.voice.VoiceUiState
import com.example.ui.MainViewModel
import com.example.ui.components.AnimatedBrandIntro
import com.example.ui.components.NexioLogoEmblem
import com.example.ui.components.ProActivationDialog
import com.example.ui.navigation.NexioDestination
import com.example.ui.navigation.NexioRoutes
import com.example.ui.screens.AutomationsTasksScreen
import com.example.ui.screens.HomeHubScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.SettingsApiScreen
import com.example.ui.screens.VoiceAssistantScreen
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.NexioTheme
import com.example.ui.theme.ThemeMode

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        val app = application as NexioApplication
        MainViewModel.Factory(
            themeController = app.themeController,
            userProfileStore = app.userProfileStore,
            connectionManager = app.connectionManager,
            entitlementManager = app.entitlementManager,
            googleAuthManager = app.googleAuthManager,
            firestoreEntitlementRepository = app.firestoreEntitlementRepository,
            orbController = app.orbController,
            chatModule = app.chatModule,
            voiceModule = app.voiceModule,
            ownerVoiceModule = app.ownerVoiceModule,
            characterModule = app.characterModule,
            automationModule = app.automationModule,
            youTubeAutomationModule = app.youTubeAutomationModule,
            automationRulesEngine = app.automationRulesEngine,
            automationPresetsManager = app.automationPresetsManager,
            taskAgentModule = app.taskAgentModule,
            crashRecoveryStore = app.crashRecoveryStore,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeState by viewModel.themeState.collectAsStateWithLifecycle()
            val userProfileState by viewModel.userProfileState.collectAsStateWithLifecycle()
            val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
            val entitlementState by viewModel.entitlementState.collectAsStateWithLifecycle()
            val orbState by viewModel.orbState.collectAsStateWithLifecycle()
            val chatState by viewModel.chatState.collectAsStateWithLifecycle()
            val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
            val ownerVoiceState by viewModel.ownerVoiceState.collectAsStateWithLifecycle()
            val characterState by viewModel.characterState.collectAsStateWithLifecycle()
            val automationState by viewModel.automationState.collectAsStateWithLifecycle()
            val youTubeAutomationState by viewModel.youTubeAutomationState.collectAsStateWithLifecycle()
            val automationRulesState by viewModel.automationRulesState.collectAsStateWithLifecycle()
            val automationPresetsState by viewModel.automationPresetsState.collectAsStateWithLifecycle()
            val taskAgentState by viewModel.taskAgentState.collectAsStateWithLifecycle()
            val recoveredCrashLog by viewModel.recoveredCrashLog.collectAsStateWithLifecycle()
            val showBrandIntro by viewModel.showBrandIntro.collectAsStateWithLifecycle()

            NexioTheme(
                themeMode = themeState.mode,
                accentPreset = themeState.accent,
                forceDarkSystemBars = showBrandIntro,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (userProfileState.isLoaded && !userProfileState.onboardingCompleted) {
                        OnboardingScreen(
                            initialProfile = userProfileState,
                            onSaveProfile = { name, ageInput, markCompleted ->
                                viewModel.saveUserProfile(
                                    preferredName = name,
                                    ageInput = ageInput,
                                    markOnboardingCompleted = markCompleted,
                                )
                            },
                            onSkipAll = { name, ageInput ->
                                viewModel.saveUserProfile(
                                    preferredName = name,
                                    ageInput = ageInput,
                                    markOnboardingCompleted = true,
                                )
                            },
                            onSyncMicPermission = { viewModel.voiceModule.updateMicPermission(it) },
                            onSyncAccessibilityPermission = {
                                viewModel.automationModule.refreshAccessibilityAvailability(it)
                            },
                        )
                    } else if (userProfileState.isLoaded) {
                        NexioNavigationShell(
                            viewModel = viewModel,
                            themeMode = themeState.mode,
                            accentPreset = themeState.accent,
                            userProfileState = userProfileState,
                            connectionState = connectionState,
                            entitlementState = entitlementState,
                            orbState = orbState,
                            chatState = chatState,
                            voiceState = voiceState,
                            ownerVoiceState = ownerVoiceState,
                            characterState = characterState,
                            automationState = automationState,
                            youTubeAutomationState = youTubeAutomationState,
                            automationRulesState = automationRulesState,
                            automationPresetsState = automationPresetsState,
                            taskAgentState = taskAgentState,
                            recoveredCrashLog = recoveredCrashLog,
                        )
                    }

                    AnimatedVisibility(
                        visible = showBrandIntro,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        AnimatedBrandIntro(
                            onFinished = { viewModel.finishBrandIntro() },
                        )
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            (application as? NexioApplication)?.onAppBackgrounded()
        }
    }

    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) {
            val app = application as? NexioApplication
            if (app != null &&
                !app.voiceModule.shouldKeepLiveAliveInBackground() &&
                !app.voiceModule.isOverlayServiceOwningLive()
            ) {
                app.voiceModule.release()
                app.ownerVoiceModule.release()
            }
        }
        super.onDestroy()
    }
}

@Composable
private fun NexioNavigationShell(
    viewModel: MainViewModel,
    themeMode: ThemeMode,
    accentPreset: AccentPreset,
    userProfileState: UserProfileState,
    connectionState: ConnectionUiState,
    entitlementState: EntitlementState,
    orbState: OrbUiState,
    chatState: ChatUiState,
    voiceState: VoiceUiState,
    ownerVoiceState: OwnerVoiceState,
    characterState: CharacterState,
    automationState: AutomationUiState,
    youTubeAutomationState: YouTubeAutomationUiState,
    automationRulesState: AutomationRulesUiState,
    automationPresetsState: AutomationPresetsUiState,
    taskAgentState: TaskAgentUiState,
    recoveredCrashLog: String?,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: NexioRoutes.ROUTE_HOME_HUB
    var showLicenseDialog by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val activity = context as? Activity
    var pendingOrbAfterMic by rememberSaveable { mutableStateOf(false) }
    val orbMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.voiceModule.updateMicPermission(granted)
        if (granted && pendingOrbAfterMic) {
            pendingOrbAfterMic = false
            if (viewModel.setOrbEnabled(context, true) == MainViewModel.OrbToggleOutcome.NEEDS_OVERLAY_PERMISSION) {
                NexioPermissionHelper.launchSettingsIntent(
                    context = context,
                    primaryIntent = NexioPermissionHelper.buildOverlaySettingsIntent(context),
                    fallbackIntent = NexioPermissionHelper.buildAppDetailsSettingsIntent(context),
                )
            }
        } else {
            pendingOrbAfterMic = false
        }
    }

    fun handleToggleOrb(enable: Boolean) {
        when (viewModel.setOrbEnabled(context, enable)) {
            MainViewModel.OrbToggleOutcome.NEEDS_OVERLAY_PERMISSION -> {
                NexioPermissionHelper.launchSettingsIntent(
                    context = context,
                    primaryIntent = NexioPermissionHelper.buildOverlaySettingsIntent(context),
                    fallbackIntent = NexioPermissionHelper.buildAppDetailsSettingsIntent(context),
                )
            }
            MainViewModel.OrbToggleOutcome.NEEDS_MIC_PERMISSION -> {
                pendingOrbAfterMic = true
                orbMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
            else -> Unit
        }
    }

    LaunchedEffect(activity) {
        if (activity != null) {
            viewModel.attemptAutoSignInIfNeeded(activity)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshEntitlement()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showLicenseDialog) {
        ProActivationDialog(
            entitlementState = entitlementState,
            onGoogleSignIn = { if (activity != null) viewModel.signInWithGoogle(activity) },
            onSignOut = { viewModel.signOut() },
            onSyncStatus = { viewModel.syncEntitlementWithServer(userTriggered = true) },
            onSubmitCode = { code ->
                viewModel.redeemProCode(code) {
                    showLicenseDialog = false
                }
            },
            onDismiss = {
                viewModel.clearLicenseError()
                showLicenseDialog = false
            },
        )
    }

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        NexioDestination.entries.forEach { destination ->
                            val selected = currentRoute == destination.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(destination.route) },
                                modifier = Modifier.testTag(destination.testTag),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) {
                                            destination.selectedIcon
                                        } else {
                                            destination.unselectedIcon
                                        },
                                        contentDescription = destination.label,
                                    )
                                },
                                label = { Text(destination.label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (useNavigationRail) {
                        NavigationRail(
                            modifier = Modifier.fillMaxHeight(),
                            containerColor = MaterialTheme.colorScheme.surface,
                            header = {
                                NexioLogoEmblem(
                                    size = 40.dp,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            },
                        ) {
                            Spacer(modifier = Modifier.weight(0.2f))
                            NexioDestination.entries.forEach { destination ->
                                val selected = currentRoute == destination.route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTo(destination.route) },
                                    modifier = Modifier.testTag(destination.testTag),
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) {
                                                destination.selectedIcon
                                            } else {
                                                destination.unselectedIcon
                                            },
                                            contentDescription = destination.label,
                                        )
                                    },
                                    label = { Text(destination.label) },
                                )
                            }
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        if (recoveredCrashLog != null) {
                            NexioRecoveredBanner(
                                onCopyLog = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("NEXIO Crash Log", recoveredCrashLog))
                                },
                                onDismiss = { viewModel.dismissRecoveredCrashLog() },
                            )
                        }

                        NavHost(
                            navController = navController,
                            startDestination = NexioRoutes.ROUTE_HOME_HUB,
                            modifier = Modifier.weight(1f),
                        ) {
                        composable(NexioRoutes.ROUTE_HOME_HUB) {
                            HomeHubScreen(
                                connectionState = connectionState,
                                entitlementState = entitlementState,
                                ownerVoiceState = ownerVoiceState,
                                chatState = chatState,
                                themeMode = themeMode,
                                onCycleTheme = { viewModel.cycleThemeMode() },
                                onReplayIntro = { viewModel.replayBrandIntro() },
                                onRetryConnection = { viewModel.testConnection() },
                                onSelectLanguage = { viewModel.chatModule.setLanguageMode(it) },
                                onSendMessage = { viewModel.chatModule.sendMessage(it) },
                                onRetryMessage = { viewModel.chatModule.retryLastPrompt(it) },
                                onStopGeneration = { viewModel.chatModule.stopGeneration() },
                                onClearChat = {
                                    viewModel.voiceModule.stopSpeaking()
                                    viewModel.chatModule.clearConversation()
                                },
                                onClearChatModuleError = { viewModel.chatModule.clearModuleError() },
                                onNavigate = { navigateTo(it) },
                                chatAutoSpeakEnabled = voiceState.chatAutoSpeakEnabled,
                                activeSpeakingMessageId = voiceState.activeChatMessageIdSpeaking,
                                onToggleChatAutoSpeak = { viewModel.voiceModule.setChatAutoSpeakEnabled(it) },
                                onToggleLikeMessage = { viewModel.chatModule.toggleLikeMessage(it.id) },
                                onSpeakChatMessage = { msg -> viewModel.voiceModule.speakChatMessage(msg.id, msg.text) },
                                onStopSpeaking = { viewModel.voiceModule.stopSpeaking() },
                                onSelectCompanionMode = { viewModel.selectCompanionMode(it) },
                                onConfirmToolAction = { viewModel.confirmChatToolAction(it) },
                                onOpenLicenseDialog = { showLicenseDialog = true },
                            )
                        }
                        composable(NexioRoutes.ROUTE_VOICE_ASSISTANT) {
                            VoiceAssistantScreen(
                                connectionState = connectionState,
                                entitlementState = entitlementState,
                                voiceState = voiceState,
                                ownerVoiceState = ownerVoiceState,
                                characterState = characterState,
                                orbState = orbState,
                                onClearCharacterError = { viewModel.characterModule.clearModuleError() },
                                onUpdateMicPermission = { viewModel.voiceModule.updateMicPermission(it) },
                                onStartLiveSession = { viewModel.voiceModule.startLiveSession() },
                                onStopLiveSession = { viewModel.voiceModule.stopLiveSession() },
                                onInterruptAssistant = { viewModel.voiceModule.interruptAssistant() },
                                onSetContinuousTurn = { viewModel.voiceModule.setContinuousTurnMode(it) },
                                onClearLiveHistory = { viewModel.voiceModule.clearLiveHistory() },
                                onToggleListening = { viewModel.voiceModule.toggleListening() },
                                onSubmitTextVoicePrompt = { viewModel.voiceModule.submitVoicePrompt(it) },
                                onSpeakReply = { viewModel.voiceModule.speakText(it) },
                                onStopSpeaking = { viewModel.voiceModule.stopSpeaking() },
                                onSelectVoiceLanguage = { viewModel.voiceModule.setLanguage(it) },
                                onSetAutoSpeak = { viewModel.voiceModule.setAutoSpeakReplies(it) },
                                onToggleWakeWord = { viewModel.voiceModule.toggleWakeWordPlaceholder(it) },
                                onClearVoiceError = { viewModel.voiceModule.clearModuleError() },
                                onToggleOmGuardian = { viewModel.ownerVoiceModule.setGuardianEnabled(it) },
                                onSetOmThreshold = { viewModel.ownerVoiceModule.setThreshold(it) },
                                onEnrollOmVoice = { viewModel.ownerVoiceModule.startMicEnrollment(voiceState.hasMicPermission) },
                                onVerifyOmVoice = { viewModel.ownerVoiceModule.runQuickMicVerification(voiceState.hasMicPermission) },
                                onResetOmVoice = { viewModel.ownerVoiceModule.resetVerification() },
                                onClearOmError = { viewModel.ownerVoiceModule.clearModuleError() },
                                onToggleOrb = ::handleToggleOrb,
                                onRetryConnection = { viewModel.testConnection() },
                                onOpenSettingsApi = { navigateTo(NexioRoutes.ROUTE_SETTINGS_API) },
                                onSetAudioFilterEnabled = { viewModel.voiceModule.setAudioFilterEnabled(it) },
                                onSelectNoiseFilterMode = { viewModel.voiceModule.setNoiseFilterMode(it) },
                                onClearAudioFilterError = { viewModel.voiceModule.clearAudioFilterError() },
                                onSelectCompanionMode = { viewModel.selectCompanionMode(it) },
                                onSetSystemAudioCaptureEnabled = { viewModel.voiceModule.setSystemAudioCaptureEnabled(it) },
                                onSystemAudioConsentResult = { code, data ->
                                    viewModel.voiceModule.onSystemAudioConsentResult(code, data)
                                },
                                onToggleMute = { viewModel.toggleVoiceMute() },
                                onStartScreenLook = { viewModel.startScreenLook() },
                                onStopScreenLook = { viewModel.stopScreenLook() },
                                onConfirmToolAction = { viewModel.confirmVoiceToolAction(it) },
                                onOpenLicenseDialog = { showLicenseDialog = true },
                            )
                        }
                        composable(NexioRoutes.ROUTE_AUTOMATIONS) {
                            AutomationsTasksScreen(
                                connectionState = connectionState,
                                entitlementState = entitlementState,
                                ownerVoiceState = ownerVoiceState,
                                automationState = automationState,
                                youTubeState = youTubeAutomationState,
                                rulesState = automationRulesState,
                                presetsState = automationPresetsState,
                                taskAgentState = taskAgentState,
                                onRetryConnection = { viewModel.testConnection() },
                                onPreparePhoneAction = { viewModel.automationModule.preparePhoneAction(it) },
                                onDismissPhoneAction = { viewModel.automationModule.dismissPendingPhoneAction() },
                                onRecordPhoneActionResult = { ok, msg -> viewModel.automationModule.recordPhoneActionResult(ok, msg) },
                                onMediaProjectionConsent = { granted, available -> viewModel.automationModule.onMediaProjectionConsentResult(granted, available) },
                                onRefreshAccessibility = { viewModel.automationModule.refreshAccessibilityAvailability(it) },
                                onReadScreenOnDemand = { viewModel.automationModule.readScreenOnDemand() },
                                onPrepareUiAction = { viewModel.automationModule.prepareUiAction(it) },
                                onConfirmUiAction = { viewModel.automationModule.confirmAndExecuteUiAction(it) },
                                onEmergencyStopUi = { viewModel.automationModule.emergencyStopAccessibility() },
                                onResumeUiActions = { viewModel.automationModule.resumeAccessibilityActions(it) },
                                onUpdateScreenPrompt = { viewModel.automationModule.updateScreenContextPrompt(it) },
                                onAnalyzeScreenContext = { viewModel.automationModule.analyzeScreenContext() },
                                onRevokeScreenConsent = { viewModel.automationModule.revokeScreenConsent() },
                                onUpdateTranslationInput = { viewModel.automationModule.updateTranslationInput(it) },
                                onSelectTranslationDirection = { viewModel.automationModule.setTranslationDirection(it) },
                                onRunTranslation = { viewModel.automationModule.runTranslation() },
                                onUpdateCodingPrompt = { viewModel.automationModule.updateCodingPrompt(it) },
                                onRunCodingAssistant = { viewModel.automationModule.runCodingAssistant() },
                                onSelectEcosystemPreset = { platform, preset -> viewModel.automationModule.selectEcosystemPreset(platform, preset) },
                                onUpdateEcosystemTopic = { platform, topic -> viewModel.automationModule.updateEcosystemTopic(platform, topic) },
                                onUpdateEcosystemDraft = { platform, draft -> viewModel.automationModule.updateEcosystemDraft(platform, draft) },
                                onGenerateEcosystemDraft = { viewModel.automationModule.generateEcosystemDraft(it) },
                                onRequestEcosystemConfirm = { viewModel.automationModule.requestEcosystemConfirmation(it) },
                                onConfirmEcosystem = { platform, ok, note, succeeded -> viewModel.automationModule.confirmEcosystemPreview(platform, ok, note, succeeded) },
                                onClearAutomationError = { viewModel.automationModule.clearModuleError() },
                                onYtUpdateResearchQuery = { viewModel.youTubeAutomationModule.updateResearchQuery(it) },
                                onYtSelectFormat = { viewModel.youTubeAutomationModule.selectFormat(it) },
                                onYtResearchIdeas = { viewModel.youTubeAutomationModule.researchTopicsAndKeywords() },
                                onYtSelectIdea = { viewModel.youTubeAutomationModule.selectIdeaSuggestion(it) },
                                onYtUpdateActiveTopic = { viewModel.youTubeAutomationModule.updateActiveTopic(it) },
                                onYtUpdateTitle = { viewModel.youTubeAutomationModule.updateDraftTitle(it) },
                                onYtUpdateHook = { viewModel.youTubeAutomationModule.updateDraftHook(it) },
                                onYtUpdateDescription = { viewModel.youTubeAutomationModule.updateDraftDescription(it) },
                                onYtUpdateTags = { viewModel.youTubeAutomationModule.updateDraftTags(it) },
                                onYtUpdateChapters = { viewModel.youTubeAutomationModule.updateDraftChapters(it) },
                                onYtUpdateScriptOutline = { viewModel.youTubeAutomationModule.updateDraftScriptOutline(it) },
                                onYtUpdateTarget = { viewModel.youTubeAutomationModule.updateYouTubeTargetInput(it) },
                                onYtDraftPackage = { viewModel.youTubeAutomationModule.draftVideoPackage() },
                                onYtQueueIdea = { viewModel.youTubeAutomationModule.addIdeaToQueue(it) },
                                onYtSaveWorkbenchToQueue = { viewModel.youTubeAutomationModule.saveWorkbenchToQueue() },
                                onYtUpdateEditingQueueItem = { viewModel.youTubeAutomationModule.updateEditingQueueItem() },
                                onYtCancelWorkbenchEdit = { viewModel.youTubeAutomationModule.cancelWorkbenchEdit() },
                                onYtRunBatchQueue = { viewModel.youTubeAutomationModule.runBatchDraftQueue() },
                                onYtPauseBatchQueue = { viewModel.youTubeAutomationModule.pauseBatchDraftQueue() },
                                onYtResumeBatchQueue = { viewModel.youTubeAutomationModule.resumeBatchDraftQueue() },
                                onYtStopBatchQueue = { viewModel.youTubeAutomationModule.stopBatchDraftQueue() },
                                onYtDraftOrRetryQueueItem = { viewModel.youTubeAutomationModule.draftOrRetryQueueItem(it) },
                                onYtMoveQueueItemUp = { viewModel.youTubeAutomationModule.moveQueueItemUp(it) },
                                onYtMoveQueueItemDown = { viewModel.youTubeAutomationModule.moveQueueItemDown(it) },
                                onYtLoadQueueItem = { viewModel.youTubeAutomationModule.loadQueueItemToWorkbench(it) },
                                onYtRemoveQueueItem = { viewModel.youTubeAutomationModule.removeQueueItem(it) },
                                onYtClipboardCopy = { viewModel.youTubeAutomationModule.recordClipboardCopy(it) },
                                onYtRequestLaunch = { kind, itemId -> viewModel.youTubeAutomationModule.requestLaunchConfirmation(kind, itemId) },
                                onYtConfirmLaunch = { ok, msg, succeeded -> viewModel.youTubeAutomationModule.confirmLaunch(ok, msg, succeeded) },
                                onYtClearError = { viewModel.youTubeAutomationModule.clearModuleError() },
                                onRuleToggle = { viewModel.automationRulesEngine.toggleRuleEnabled(it) },
                                onRuleRun = { viewModel.automationRulesEngine.runRule(it) },
                                onRuleRetry = { viewModel.automationRulesEngine.retryRule(it) },
                                onRuleMoveUp = { viewModel.automationRulesEngine.moveRuleUp(it) },
                                onRuleMoveDown = { viewModel.automationRulesEngine.moveRuleDown(it) },
                                onRuleUpdateOutput = { id, out -> viewModel.automationRulesEngine.updateRuleOutput(id, out) },
                                onRuleRequestActionConfirm = { viewModel.automationRulesEngine.requestRuleActionConfirmation(it) },
                                onRuleClipboardCopy = { viewModel.automationRulesEngine.recordClipboardCopy(it) },
                                onRuleDelete = { viewModel.automationRulesEngine.deleteRule(it) },
                                onRuleCreate = { name, trig, prompt, act, target, sched ->
                                    viewModel.automationRulesEngine.createRule(name, trig, prompt, act, target, sched)
                                },
                                onRulesRunQueue = { viewModel.automationRulesEngine.runEnabledQueue() },
                                onRulesPauseQueue = { viewModel.automationRulesEngine.pauseActiveRun() },
                                onRulesResumeQueue = { viewModel.automationRulesEngine.resumeQueue() },
                                onRulesStopQueue = { viewModel.automationRulesEngine.stopActiveRun() },
                                onRuleConfirmAction = { ok, msg, succeeded -> viewModel.automationRulesEngine.confirmRuleAction(ok, msg, succeeded) },
                                onRulesClearError = { viewModel.automationRulesEngine.clearModuleError() },
                                onPresetUpdateVarTopic = { viewModel.automationPresetsManager.updateVarTopic(it) },
                                onPresetUpdateVarChannel = { viewModel.automationPresetsManager.updateVarChannel(it) },
                                onPresetUpdateVarAudience = { viewModel.automationPresetsManager.updateVarAudience(it) },
                                onPresetUpdateVarTone = { viewModel.automationPresetsManager.updateVarTone(it) },
                                onPresetApplyToQueue = { viewModel.automationPresetsManager.applyPresetToQueue(it) },
                                onPresetLoadToWorkbench = { viewModel.automationPresetsManager.loadPresetToYouTubeWorkbench(it) },
                                onPresetCaptureFromYt = { name, lang ->
                                    viewModel.automationPresetsManager.captureFromYouTubeWorkbench(name, youTubeAutomationState, lang)
                                },
                                onPresetStartEditing = { viewModel.automationPresetsManager.startEditingPreset(it) },
                                onPresetSave = { name, kind, lang, fmt, topicT, titleT, hookT, descT, tagsT, chapT, scriptT, promptT, act, ch, aud, tone, editId ->
                                    viewModel.automationPresetsManager.savePreset(
                                        nameRaw = name,
                                        targetKind = kind,
                                        languageMode = lang,
                                        youtubeFormat = fmt,
                                        topicTemplateRaw = topicT,
                                        titleTemplateRaw = titleT,
                                        hookTemplateRaw = hookT,
                                        descriptionTemplateRaw = descT,
                                        tagsTemplateRaw = tagsT,
                                        chaptersTemplateRaw = chapT,
                                        scriptTemplateRaw = scriptT,
                                        promptTemplateRaw = promptT,
                                        actionType = act,
                                        defaultChannelRaw = ch,
                                        defaultAudienceRaw = aud,
                                        defaultToneRaw = tone,
                                        editingId = editId,
                                    )
                                },
                                onPresetDelete = { viewModel.automationPresetsManager.deletePreset(it) },
                                onPresetRestoreDefaults = { viewModel.automationPresetsManager.restoreDefaultPresets() },
                                onPresetClearError = { viewModel.automationPresetsManager.clearModuleError() },
                                onEnqueueTask = { viewModel.taskAgentModule.enqueueTask(it) },
                                onApproveTaskPermission = { viewModel.taskAgentModule.approvePermission(it) },
                                onRejectTaskPermission = { viewModel.taskAgentModule.rejectPermission(it) },
                                onPauseTask = { viewModel.taskAgentModule.pauseTask(it) },
                                onResumeTask = { viewModel.taskAgentModule.resumeTask(it) },
                                onStopTask = { viewModel.taskAgentModule.stopTask(it) },
                                onRemoveTask = { viewModel.taskAgentModule.removeTask(it) },
                                onClearTaskAgentError = { viewModel.taskAgentModule.clearModuleError() },
                                onOpenVoiceAssistant = { navigateTo(NexioRoutes.ROUTE_VOICE_ASSISTANT) },
                                onOpenSettingsApi = { navigateTo(NexioRoutes.ROUTE_SETTINGS_API) },
                                onOpenLicenseDialog = { showLicenseDialog = true },
                            )
                        }
                        composable(NexioRoutes.ROUTE_SETTINGS_API) {
                            SettingsApiScreen(
                                connectionState = connectionState,
                                entitlementState = entitlementState,
                                themeMode = themeMode,
                                accentPreset = accentPreset,
                                orbState = orbState,
                                voiceState = voiceState,
                                userProfileState = userProfileState,
                                chatLanguageMode = chatState.languageMode,
                                companionMode = chatState.companionMode,
                                onSaveAndTestKey = { viewModel.saveAndTestApiKey(it) },
                                onTestConnection = { viewModel.testConnection() },
                                onClearKey = { viewModel.clearApiKey() },
                                onSelectModel = { viewModel.selectModel(it) },
                                onSelectThemeMode = { viewModel.setThemeMode(it) },
                                onSelectAccentPreset = { viewModel.setAccentPreset(it) },
                                onToggleOrb = ::handleToggleOrb,
                                onChangeOrbSize = { viewModel.setOrbSizeDp(it) },
                                onGoogleSignIn = { if (activity != null) viewModel.signInWithGoogle(activity) },
                                onSignOut = { viewModel.signOut() },
                                onSyncPro = { viewModel.syncEntitlementWithServer(userTriggered = true) },
                                onToggleDebugProPreview = { viewModel.setDebugProPreview(it) },
                                onReplayIntro = { viewModel.replayBrandIntro() },
                                onOpenLicenseDialog = { showLicenseDialog = true },
                                onClearLicense = { viewModel.clearLicense() },
                                onSaveUserProfile = { name, ageInput ->
                                    viewModel.saveUserProfile(
                                        preferredName = name,
                                        ageInput = ageInput,
                                        markOnboardingCompleted = true,
                                    )
                                },
                                onSyncMicPermission = { viewModel.voiceModule.updateMicPermission(it) },
                                onSyncAccessibilityPermission = {
                                    viewModel.automationModule.refreshAccessibilityAvailability(it)
                                },
                                onSelectChatLanguage = { viewModel.selectLanguageEverywhere(it) },
                                onSelectCompanionMode = { viewModel.selectCompanionMode(it) },
                                onSelectLiveVoice = { viewModel.selectLiveVoice(it) },
                                onSelectLiveModel = { viewModel.selectLiveModel(it) },
                                onSetBackgroundLive = { viewModel.setBackgroundLiveEnabled(it) },
                                onSetIdleTimeoutMinutes = { viewModel.setLiveIdleTimeoutMinutes(it) },
                                onDismissBatteryOptPrompt = { viewModel.dismissBatteryOptPrompt() },
                            )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NexioRecoveredBanner(
    onCopyLog: () -> Unit,
    onDismiss: () -> Unit,
) {
    var copied by rememberSaveable { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("recovered_crash_card"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "NEXIO recovered",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = "Previous issue saved locally only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            TextButton(
                onClick = {
                    onCopyLog()
                    copied = true
                },
                modifier = Modifier.testTag("copy_crash_log_button"),
            ) {
                Text(if (copied) "Copied" else "Copy log")
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_crash_log_button"),
            ) {
                Text("Dismiss")
            }
        }
    }
}
