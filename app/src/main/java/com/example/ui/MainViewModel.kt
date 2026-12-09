package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.core.ai.CompanionMode
import com.example.core.ai.ConnectionManager
import com.example.core.ai.ConnectionUiState
import com.example.core.entitlement.EntitlementManager
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.core.entitlement.LicenseValidationResult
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
import com.example.modules.chat.ChatModule
import com.example.modules.chat.ChatUiState
import com.example.modules.ownervoice.OwnerVoiceModule
import com.example.modules.ownervoice.OwnerVoiceState
import com.example.modules.taskagent.TaskAgentModule
import com.example.modules.taskagent.TaskAgentUiState
import com.example.modules.voice.VoiceModule
import com.example.modules.voice.VoiceUiState
import com.example.ui.theme.ThemeController
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.ThemeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainViewModel(
    private val themeController: ThemeController,
    private val userProfileStore: UserProfileStore,
    private val connectionManager: ConnectionManager,
    private val entitlementManager: EntitlementManager,
    val chatModule: ChatModule,
    val voiceModule: VoiceModule,
    val ownerVoiceModule: OwnerVoiceModule,
    val characterModule: CharacterModule,
    val automationModule: AutomationModule,
    val youTubeAutomationModule: YouTubeAutomationModule,
    val automationRulesEngine: AutomationRulesEngine,
    val automationPresetsManager: AutomationPresetsManager,
    val taskAgentModule: TaskAgentModule,
) : ViewModel() {

    val themeState: StateFlow<ThemeState> = themeController.state
    val userProfileState: StateFlow<UserProfileState> = userProfileStore.state
    val connectionState: StateFlow<ConnectionUiState> = connectionManager.state
    val entitlementState: StateFlow<EntitlementState> = entitlementManager.state
    val chatState: StateFlow<ChatUiState> = chatModule.state
    val voiceState: StateFlow<VoiceUiState> = voiceModule.state
    val ownerVoiceState: StateFlow<OwnerVoiceState> = ownerVoiceModule.state
    val characterState: StateFlow<CharacterState> = characterModule.state
    val automationState: StateFlow<AutomationUiState> = automationModule.state
    val youTubeAutomationState: StateFlow<YouTubeAutomationUiState> = youTubeAutomationModule.state
    val automationRulesState: StateFlow<AutomationRulesUiState> = automationRulesEngine.state
    val automationPresetsState: StateFlow<AutomationPresetsUiState> = automationPresetsManager.state
    val taskAgentState: StateFlow<TaskAgentUiState> = taskAgentModule.state

    private val _showBrandIntro = MutableStateFlow(true)
    val showBrandIntro: StateFlow<Boolean> = _showBrandIntro.asStateFlow()

    fun finishBrandIntro() {
        _showBrandIntro.value = false
    }

    fun replayBrandIntro() {
        _showBrandIntro.value = true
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
    fun cycleThemeMode() = themeController.cycleThemeMode()
    fun saveAndTestApiKey(rawKey: String) {
        connectionManager.saveApiKey(rawKey, testImmediately = true)
    }
    fun testConnection() = connectionManager.testConnection()
    fun clearApiKey() = connectionManager.clearApiKey()
    fun selectModel(modelId: String) = connectionManager.selectModel(modelId)

    fun activateLicenseCode(rawCode: String): LicenseValidationResult =
        entitlementManager.activateLicenseCode(rawCode)

    fun clearLicense() {
        chatModule.setCompanionMode(CompanionMode.NORMAL)
        voiceModule.setCompanionMode(CompanionMode.NORMAL)
        voiceModule.setSystemAudioCaptureEnabled(false)
        entitlementManager.clearLicense()
    }

    fun clearLicenseError() {
        entitlementManager.clearLicenseError()
    }

    fun refreshEntitlement() {
        entitlementManager.refreshEntitlement()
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

    class Factory(
        private val themeController: ThemeController,
        private val userProfileStore: UserProfileStore,
        private val connectionManager: ConnectionManager,
        private val entitlementManager: EntitlementManager,
        private val chatModule: ChatModule,
        private val voiceModule: VoiceModule,
        private val ownerVoiceModule: OwnerVoiceModule,
        private val characterModule: CharacterModule,
        private val automationModule: AutomationModule,
        private val youTubeAutomationModule: YouTubeAutomationModule,
        private val automationRulesEngine: AutomationRulesEngine,
        private val automationPresetsManager: AutomationPresetsManager,
        private val taskAgentModule: TaskAgentModule,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                themeController = themeController,
                userProfileStore = userProfileStore,
                connectionManager = connectionManager,
                entitlementManager = entitlementManager,
                chatModule = chatModule,
                voiceModule = voiceModule,
                ownerVoiceModule = ownerVoiceModule,
                characterModule = characterModule,
                automationModule = automationModule,
                youTubeAutomationModule = youTubeAutomationModule,
                automationRulesEngine = automationRulesEngine,
                automationPresetsManager = automationPresetsManager,
                taskAgentModule = taskAgentModule,
            ) as T
        }
    }
}
