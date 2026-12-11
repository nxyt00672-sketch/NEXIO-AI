package com.example.ui

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.CompanionMode
import com.example.core.ai.ConnectionManager
import com.example.core.ai.ConnectionUiState
import com.example.core.crash.NexioCrashRecoveryStore
import com.example.core.entitlement.CodeRedeemOutcome
import com.example.core.entitlement.EntitlementManager
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.core.entitlement.FirestoreEntitlementRepository
import com.example.core.entitlement.GoogleAuthManager
import com.example.core.entitlement.LicenseValidationResult
import com.example.core.entitlement.ServerEntitlementSyncOutcome
import com.example.core.permissions.NexioPermissionHelper
import com.example.core.profile.UserProfileState
import com.example.core.profile.UserProfileStore
import com.example.modules.automation.AutomationModule
import com.example.modules.automation.AutomationPresetsManager
import com.example.modules.automation.AutomationPresetsUiState
import com.example.modules.automation.AutomationRulesEngine
import com.example.modules.automation.AutomationRulesUiState
import com.example.modules.automation.AutomationUiState
import com.example.modules.automation.YouTubeAutomationModule
import com.example.modules.automation.YouTubeAutomationUiState
import com.example.modules.character.CharacterModule
import com.example.modules.character.CharacterState
import com.example.modules.chat.ChatLanguageMode
import com.example.modules.chat.ChatModule
import com.example.modules.chat.ChatUiState
import com.example.modules.ownervoice.OwnerVoiceModule
import com.example.modules.ownervoice.OwnerVoiceState
import com.example.modules.taskagent.TaskAgentModule
import com.example.modules.taskagent.TaskAgentUiState
import com.example.modules.voice.OrbController
import com.example.modules.voice.OrbOverlayService
import com.example.modules.voice.OrbUiState
import com.example.modules.voice.VoiceLanguage
import com.example.modules.voice.VoiceModule
import com.example.modules.voice.VoiceUiState
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.ThemeController
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.ThemeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainViewModel(
    private val themeController: ThemeController,
    private val userProfileStore: UserProfileStore,
    private val connectionManager: ConnectionManager,
    private val entitlementManager: EntitlementManager,
    private val googleAuthManager: GoogleAuthManager,
    private val firestoreEntitlementRepository: FirestoreEntitlementRepository,
    private val orbController: OrbController,
    val chatModule: ChatModule,
    val voiceModule: VoiceModule,
    val ownerVoiceModule: OwnerVoiceModule,
    val characterModule: CharacterModule,
    val automationModule: AutomationModule,
    val youTubeAutomationModule: YouTubeAutomationModule,
    val automationRulesEngine: AutomationRulesEngine,
    val automationPresetsManager: AutomationPresetsManager,
    val taskAgentModule: TaskAgentModule,
    private val crashRecoveryStore: NexioCrashRecoveryStore? = null,
) : ViewModel() {

    val themeState: StateFlow<ThemeState> = themeController.state
    val userProfileState: StateFlow<UserProfileState> = userProfileStore.state
    val connectionState: StateFlow<ConnectionUiState> = connectionManager.state
    val entitlementState: StateFlow<EntitlementState> = entitlementManager.state
    val orbState: StateFlow<OrbUiState> = orbController.state
    val chatState: StateFlow<ChatUiState> = chatModule.state
    val voiceState: StateFlow<VoiceUiState> = voiceModule.state
    val ownerVoiceState: StateFlow<OwnerVoiceState> = ownerVoiceModule.state
    val characterState: StateFlow<CharacterState> = characterModule.state
    val automationState: StateFlow<AutomationUiState> = automationModule.state
    val youTubeAutomationState: StateFlow<YouTubeAutomationUiState> = youTubeAutomationModule.state
    val automationRulesState: StateFlow<AutomationRulesUiState> = automationRulesEngine.state
    val automationPresetsState: StateFlow<AutomationPresetsUiState> = automationPresetsManager.state
    val taskAgentState: StateFlow<TaskAgentUiState> = taskAgentModule.state
    val recoveredCrashLog: StateFlow<String?> =
        crashRecoveryStore?.recoveredCrashLog ?: MutableStateFlow(null)

    private val _showBrandIntro = MutableStateFlow(true)
    val showBrandIntro: StateFlow<Boolean> = _showBrandIntro.asStateFlow()

    private var entitlementObserverJob: Job? = null
    private var serverSyncJob: Job? = null

    init {
        viewModelScope.launch {
            googleAuthManager.authStateFlow().collectLatest { identity ->
                entitlementObserverJob?.cancel()
                entitlementManager.updateSignedInAccount(identity?.uid, identity?.email)
                if (identity != null) {
                    syncEntitlementWithServer(userTriggered = false)
                    entitlementObserverJob = viewModelScope.launch {
                        firestoreEntitlementRepository.observeOwnEntitlement(identity.uid).collect {
                            syncEntitlementWithServer(userTriggered = false)
                        }
                    }
                } else {
                    enforceProGatesIfDowngraded()
                }
            }
        }
    }

    fun finishBrandIntro() {
        _showBrandIntro.value = false
    }

    fun replayBrandIntro() {
        _showBrandIntro.value = true
    }

    fun dismissRecoveredCrashLog() {
        crashRecoveryStore?.dismissRecoveredCrash()
    }

    fun saveUserProfile(
        preferredName: String,
        ageInput: String?,
        markOnboardingCompleted: Boolean = false,
    ) {
        userProfileStore.saveProfileAsync(
            preferredName = preferredName,
            ageInput = ageInput,
            markOnboardingCompleted = markOnboardingCompleted,
        )
    }

    fun completeOnboarding() {
        userProfileStore.completeOnboardingAsync()
    }

    fun setThemeMode(mode: ThemeMode) = themeController.setThemeMode(mode)
    fun setAccentPreset(accent: AccentPreset) = themeController.setAccentPreset(accent)
    fun cycleThemeMode() = themeController.cycleThemeMode()
    fun saveAndTestApiKey(rawKey: String) {
        connectionManager.saveApiKey(rawKey, testImmediately = true)
    }
    fun testConnection() = connectionManager.testConnection()
    fun clearApiKey() = connectionManager.clearApiKey()
    fun selectModel(modelId: String) = connectionManager.selectModel(modelId)

    fun signInWithGoogle(activity: Activity) {
        if (entitlementManager.state.value.authBusy) return
        viewModelScope.launch {
            entitlementManager.setAuthBusy(true)
            val result = googleAuthManager.signInWithGoogle(activity)
            result.onSuccess { identity ->
                entitlementManager.updateSignedInAccount(identity.uid, identity.email)
                entitlementManager.setAuthBusy(false)
                syncEntitlementWithServer(userTriggered = false)
            }.onFailure { err ->
                entitlementManager.setAuthBusy(false, err.message ?: "Google Sign-In failed.")
            }
        }
    }

    fun attemptAutoSignInIfNeeded(activity: Activity) {
        if (googleAuthManager.currentIdentity() != null) return
        if (!entitlementManager.state.value.isSignedIn) return
        viewModelScope.launch {
            googleAuthManager.attemptAutoSignIn(activity)
        }
    }

    fun signOut() {
        viewModelScope.launch {
            entitlementManager.setAuthBusy(true)
            googleAuthManager.signOut {
                entitlementObserverJob?.cancel()
                entitlementObserverJob = null
                serverSyncJob?.cancel()
                serverSyncJob = null
            }
            entitlementManager.updateSignedInAccount(null, null)
            entitlementManager.setAuthBusy(false)
            enforceProGatesIfDowngraded()
        }
    }

    fun syncEntitlementWithServer(userTriggered: Boolean = true) {
        val identity = googleAuthManager.currentIdentity()
        if (identity == null) {
            if (userTriggered) {
                entitlementManager.setAuthBusy(false, "Sign in with Google first to sync Pro.")
            }
            return
        }
        serverSyncJob?.cancel()
        serverSyncJob = viewModelScope.launch {
            entitlementManager.setSyncBusy(true)
            val deviceId = entitlementManager.getOrCreateDeviceId()
            when (val outcome = firestoreEntitlementRepository.syncWithServerTime(identity.uid, deviceId)) {
                is ServerEntitlementSyncOutcome.ActivePro -> {
                    entitlementManager.applyServerEntitlement(
                        uid = identity.uid,
                        email = identity.email,
                        serverNowMillis = outcome.serverNowMillis,
                        expiresAtMillis = outcome.expiresAtMillis,
                        deviceIds = outcome.deviceIds,
                        lastCode = outcome.lastCode,
                    )
                }
                is ServerEntitlementSyncOutcome.ExpiredPro -> {
                    entitlementManager.markServerProExpired(identity.uid, identity.email)
                }
                is ServerEntitlementSyncOutcome.NoEntitlement -> {
                    entitlementManager.markServerNoEntitlement(identity.uid, identity.email)
                }
                is ServerEntitlementSyncOutcome.DeviceLimitReached -> {
                    entitlementManager.markDeviceLimitReached()
                }
                is ServerEntitlementSyncOutcome.Failure -> {
                    entitlementManager.setSyncBusy(false)
                    if (userTriggered) {
                        entitlementManager.setRedeemBusy(false, outcome.message)
                    }
                }
            }
            entitlementManager.setSyncBusy(false)
            enforceProGatesIfDowngraded()
        }
    }

    fun redeemProCode(rawCode: String, onSuccess: () -> Unit = {}) {
        val trimmed = rawCode.trim()
        if (trimmed.isEmpty()) {
            entitlementManager.setRedeemBusy(false, "Please enter a code.")
            return
        }

        // Legacy / unit-test offline Ed25519 signature path remains compatible
        if (trimmed.startsWith("NEXIO1.")) {
            val res = entitlementManager.activateLicenseCode(trimmed)
            if (res is LicenseValidationResult.Valid) {
                onSuccess()
            }
            return
        }

        val identity = googleAuthManager.currentIdentity()
        if (identity == null) {
            entitlementManager.setRedeemBusy(false, "Sign in with Google above to redeem this code.")
            return
        }

        if (entitlementManager.state.value.redeemBusy) return
        viewModelScope.launch {
            entitlementManager.setRedeemBusy(true)
            val deviceId = entitlementManager.getOrCreateDeviceId()
            when (
                val outcome = firestoreEntitlementRepository.redeemCode(
                    uid = identity.uid,
                    email = identity.email.orEmpty(),
                    rawCode = trimmed,
                    deviceId = deviceId,
                )
            ) {
                is CodeRedeemOutcome.Success -> {
                    entitlementManager.applyServerEntitlement(
                        uid = identity.uid,
                        email = identity.email,
                        serverNowMillis = outcome.serverNowMillis,
                        expiresAtMillis = outcome.expiresAtMillis,
                        deviceIds = outcome.deviceIds,
                        lastCode = outcome.code,
                    )
                    onSuccess()
                }
                is CodeRedeemOutcome.Failure -> {
                    entitlementManager.setRedeemBusy(false, outcome.message)
                }
            }
        }
    }

    fun setDebugProPreview(enabled: Boolean) {
        entitlementManager.setDebugProPreview(enabled)
        enforceProGatesIfDowngraded()
    }

    fun activateLicenseCode(rawCode: String): LicenseValidationResult =
        entitlementManager.activateLicenseCode(rawCode)

    fun clearLicense() {
        entitlementManager.clearLicense()
        enforceProGatesIfDowngraded()
    }

    fun clearLicenseError() {
        entitlementManager.clearLicenseError()
    }

    fun refreshEntitlement() {
        entitlementManager.refreshEntitlement()
        if (googleAuthManager.currentIdentity() != null) {
            syncEntitlementWithServer(userTriggered = false)
        }
        enforceProGatesIfDowngraded()
    }

    private fun enforceProGatesIfDowngraded() {
        if (!entitlementManager.hasAccess(FeatureGate.GIRLFRIEND_MODE)) {
            chatModule.setCompanionMode(CompanionMode.NORMAL)
            voiceModule.setCompanionMode(CompanionMode.NORMAL)
            voiceModule.setSystemAudioCaptureEnabled(false)
        }
    }

    fun selectCompanionMode(mode: CompanionMode): Boolean {
        if (mode.requiresPremium && !entitlementManager.hasAccess(FeatureGate.GIRLFRIEND_MODE)) {
            chatModule.setCompanionMode(CompanionMode.NORMAL)
            voiceModule.setCompanionMode(CompanionMode.NORMAL)
            return false
        }
        val chatOk = chatModule.setCompanionMode(mode)
        val voiceOk = voiceModule.setCompanionMode(mode)
        return chatOk && voiceOk
    }

    fun selectLanguageEverywhere(chatMode: ChatLanguageMode) {
        chatModule.setLanguageMode(chatMode)
        val mappedVoiceLang = when (chatMode) {
            ChatLanguageMode.ENGLISH -> VoiceLanguage.ENGLISH
            ChatLanguageMode.HINDI -> VoiceLanguage.HINDI
            ChatLanguageMode.AUTO, ChatLanguageMode.HINGLISH -> VoiceLanguage.HINGLISH
        }
        voiceModule.setLanguage(mappedVoiceLang)
    }

    fun toggleVoiceMute() = voiceModule.toggleMute()
    fun setVoiceMuted(muted: Boolean) = voiceModule.setMuted(muted)
    fun startScreenLook() = voiceModule.startScreenLook()
    fun stopScreenLook() = voiceModule.stopScreenLook()
    fun confirmVoiceToolAction(confirmed: Boolean) = voiceModule.confirmPendingToolAction(confirmed)
    fun confirmChatToolAction(confirmed: Boolean) = chatModule.confirmPendingToolAction(confirmed)
    fun selectLiveModel(modelId: String) = voiceModule.selectLiveModel(modelId)
    fun selectLiveVoice(voiceName: String) = voiceModule.selectLiveVoice(voiceName)
    fun setBackgroundLiveEnabled(enabled: Boolean) = voiceModule.setBackgroundLiveEnabled(enabled)
    fun setLiveIdleTimeoutMinutes(minutes: Int) = voiceModule.setIdleTimeoutMinutes(minutes)
    fun dismissBatteryOptPrompt() = voiceModule.dismissBatteryOptPrompt()

    fun setOrbEnabled(context: Context, enabled: Boolean): OrbToggleOutcome {
        if (!enabled) {
            orbController.setOrbEnabled(false, null)
            OrbOverlayService.stop(context)
            return OrbToggleOutcome.STOPPED
        }
        if (!NexioPermissionHelper.isOverlayGranted(context)) {
            orbController.setOrbEnabled(false, "Allow Display Over Other Apps to use the floating Orb.")
            return OrbToggleOutcome.NEEDS_OVERLAY_PERMISSION
        }
        if (!NexioPermissionHelper.isMicrophoneGranted(context)) {
            orbController.setOrbEnabled(false, "Allow Microphone permission so the Orb can run Live voice.")
            return OrbToggleOutcome.NEEDS_MIC_PERMISSION
        }
        orbController.setOrbEnabled(true, null)
        OrbOverlayService.start(context).onFailure { err ->
            orbController.setOrbEnabled(false, err.message ?: "Unable to start Floating Orb.")
            return OrbToggleOutcome.ERROR
        }
        return OrbToggleOutcome.STARTED
    }

    fun setOrbSizeDp(sizeDp: Float) {
        orbController.setOrbSizeDp(sizeDp)
    }

    enum class OrbToggleOutcome {
        STARTED,
        STOPPED,
        NEEDS_OVERLAY_PERMISSION,
        NEEDS_MIC_PERMISSION,
        ERROR,
    }

    class Factory(
        private val themeController: ThemeController,
        private val userProfileStore: UserProfileStore,
        private val connectionManager: ConnectionManager,
        private val entitlementManager: EntitlementManager,
        private val googleAuthManager: GoogleAuthManager,
        private val firestoreEntitlementRepository: FirestoreEntitlementRepository,
        private val orbController: OrbController,
        private val chatModule: ChatModule,
        private val voiceModule: VoiceModule,
        private val ownerVoiceModule: OwnerVoiceModule,
        private val characterModule: CharacterModule,
        private val automationModule: AutomationModule,
        private val youTubeAutomationModule: YouTubeAutomationModule,
        private val automationRulesEngine: AutomationRulesEngine,
        private val automationPresetsManager: AutomationPresetsManager,
        private val taskAgentModule: TaskAgentModule,
        private val crashRecoveryStore: NexioCrashRecoveryStore? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                themeController = themeController,
                userProfileStore = userProfileStore,
                connectionManager = connectionManager,
                entitlementManager = entitlementManager,
                googleAuthManager = googleAuthManager,
                firestoreEntitlementRepository = firestoreEntitlementRepository,
                orbController = orbController,
                chatModule = chatModule,
                voiceModule = voiceModule,
                ownerVoiceModule = ownerVoiceModule,
                characterModule = characterModule,
                automationModule = automationModule,
                youTubeAutomationModule = youTubeAutomationModule,
                automationRulesEngine = automationRulesEngine,
                automationPresetsManager = automationPresetsManager,
                taskAgentModule = taskAgentModule,
                crashRecoveryStore = crashRecoveryStore,
            ) as T
        }
    }
}
