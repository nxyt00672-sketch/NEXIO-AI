package com.example

import android.app.Application
import com.example.core.ai.ConnectionManager
import com.example.core.ai.GeminiApiClient
import com.example.core.entitlement.EntitlementManager
import com.example.core.entitlement.FirestoreEntitlementRepository
import com.example.core.entitlement.GoogleAuthManager
import com.example.core.security.AndroidKeystoreApiKeyStore
import com.example.core.security.ApiKeyStore
import com.example.modules.automation.AndroidPhoneToolPlatformAdapter
import com.example.modules.automation.AutomationModule
import com.example.modules.automation.NexioPhoneToolExecutor
import com.example.modules.character.CharacterModule
import com.example.modules.chat.ChatModule
import com.example.modules.ownervoice.OwnerVoiceModule
import com.example.modules.taskagent.TaskAgentModule
import com.example.modules.voice.OrbController
import com.example.modules.voice.OrbOverlayService
import com.example.modules.voice.VoiceModule
import com.example.ui.theme.ThemeController

class NexioApplication : Application() {
    lateinit var themeController: ThemeController
        private set

    lateinit var apiKeyStore: ApiKeyStore
        private set

    lateinit var userProfileStore: com.example.core.profile.UserProfileStore
        private set

    lateinit var connectionManager: ConnectionManager
        private set

    lateinit var entitlementManager: EntitlementManager
        private set

    lateinit var googleAuthManager: GoogleAuthManager
        private set

    lateinit var firestoreEntitlementRepository: FirestoreEntitlementRepository
        private set

    lateinit var orbController: OrbController
        private set

    lateinit var chatModule: ChatModule
        private set

    lateinit var characterModule: CharacterModule
        private set

    lateinit var ownerVoiceModule: OwnerVoiceModule
        private set

    lateinit var voiceModule: VoiceModule
        private set

    lateinit var automationModule: AutomationModule
        private set

    lateinit var automationQueueStore: com.example.modules.automation.AutomationQueueStore
        private set

    lateinit var youTubeAutomationModule: com.example.modules.automation.YouTubeAutomationModule
        private set

    lateinit var automationRulesEngine: com.example.modules.automation.AutomationRulesEngine
        private set

    lateinit var automationPresetsManager: com.example.modules.automation.AutomationPresetsManager
        private set

    lateinit var taskAgentModule: TaskAgentModule
        private set

    lateinit var phoneToolExecutor: NexioPhoneToolExecutor
        private set

    lateinit var crashRecoveryStore: com.example.core.crash.NexioCrashRecoveryStore
        private set

    lateinit var audioFilterEngine: com.example.modules.voice.AudioFilterEngine
        private set

    override fun onCreate() {
        crashRecoveryStore = com.example.core.crash.NexioCrashRecoveryStore.create(this)
        crashRecoveryStore.installGlobalHandler()
        super.onCreate()
        crashRecoveryStore.loadLastCrashAsync()

        themeController = ThemeController(this)
        userProfileStore = com.example.core.profile.UserProfileStore.create(this)
        apiKeyStore = AndroidKeystoreApiKeyStore(this)
        connectionManager = ConnectionManager(
            context = this,
            keyStore = apiKeyStore,
            provider = GeminiApiClient(),
            userProfileStore = userProfileStore,
        )
        entitlementManager = EntitlementManager(this)
        googleAuthManager = GoogleAuthManager(this)
        firestoreEntitlementRepository = FirestoreEntitlementRepository(this)
        orbController = OrbController(this)

        audioFilterEngine = com.example.modules.voice.AudioFilterEngine()
        phoneToolExecutor = NexioPhoneToolExecutor(AndroidPhoneToolPlatformAdapter(this))
        characterModule = CharacterModule()
        ownerVoiceModule = OwnerVoiceModule(
            context = this,
            audioFilterEngine = audioFilterEngine,
        )
        voiceModule = VoiceModule(
            context = this,
            connectionManager = connectionManager,
            characterModule = characterModule,
            ownerVoiceModule = ownerVoiceModule,
            audioFilterEngine = audioFilterEngine,
            entitlementManager = entitlementManager,
            phoneToolExecutor = phoneToolExecutor,
        )
        chatModule = ChatModule(
            connectionManager = connectionManager,
            onAssistantReply = { msgId, replyText ->
                if (voiceModule.state.value.chatAutoSpeakEnabled) {
                    voiceModule.speakChatMessage(msgId, replyText)
                }
            },
            entitlementManager = entitlementManager,
            phoneToolExecutor = phoneToolExecutor,
            historyStore = com.example.modules.chat.ChatHistoryStore.create(this),
        )
        automationModule = AutomationModule(connectionManager)
        automationQueueStore = com.example.modules.automation.AutomationQueueStore.create(this)
        youTubeAutomationModule = com.example.modules.automation.YouTubeAutomationModule(
            connectionManager = connectionManager,
            queueStore = automationQueueStore,
        )
        automationRulesEngine = com.example.modules.automation.AutomationRulesEngine(
            connectionManager = connectionManager,
            queueStore = automationQueueStore,
            youTubeModule = youTubeAutomationModule,
        )
        automationPresetsManager = com.example.modules.automation.AutomationPresetsManager(
            queueStore = automationQueueStore,
            youTubeModule = youTubeAutomationModule,
            rulesEngine = automationRulesEngine,
        )
        taskAgentModule = TaskAgentModule(connectionManager)

        if (orbController.state.value.orbEnabled && !OrbOverlayService.isRunning) {
            OrbOverlayService.start(this).onFailure {
                orbController.setOrbEnabled(false)
            }
        }
    }

    fun onAppBackgrounded() {
        val keepLiveInBackground = ::voiceModule.isInitialized &&
            voiceModule.shouldKeepLiveAliveInBackground()

        if (::voiceModule.isInitialized && !keepLiveInBackground) {
            voiceModule.onAppBackgrounded()
        }
        if (::ownerVoiceModule.isInitialized && !keepLiveInBackground) {
            ownerVoiceModule.onAppBackgrounded()
        }
        if (::characterModule.isInitialized) {
            characterModule.onAppBackgrounded()
        }
        if (::audioFilterEngine.isInitialized && !keepLiveInBackground) {
            audioFilterEngine.resetSessionBuffers()
        }
        if (::youTubeAutomationModule.isInitialized) {
            youTubeAutomationModule.onAppBackgrounded()
        }
        if (::automationRulesEngine.isInitialized) {
            automationRulesEngine.onAppBackgrounded()
        }
    }
}
