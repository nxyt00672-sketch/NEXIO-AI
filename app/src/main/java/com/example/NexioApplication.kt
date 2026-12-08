package com.example

import android.app.Application
import com.example.core.ai.ConnectionManager
import com.example.core.ai.GeminiApiClient
import com.example.core.entitlement.EntitlementManager
import com.example.core.security.AndroidKeystoreApiKeyStore
import com.example.core.security.ApiKeyStore
import com.example.modules.automation.AutomationModule
import com.example.modules.character.CharacterModule
import com.example.modules.chat.ChatModule
import com.example.modules.ownervoice.OwnerVoiceModule
import com.example.modules.taskagent.TaskAgentModule
import com.example.modules.voice.VoiceModule
import com.example.ui.theme.ThemeController

class NexioApplication : Application() {
    lateinit var themeController: ThemeController
        private set

    lateinit var apiKeyStore: ApiKeyStore
        private set

    lateinit var connectionManager: ConnectionManager
        private set

    lateinit var entitlementManager: EntitlementManager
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

    lateinit var taskAgentModule: TaskAgentModule
        private set

    override fun onCreate() {
        super.onCreate()
        themeController = ThemeController(this)
        apiKeyStore = AndroidKeystoreApiKeyStore(this)
        connectionManager = ConnectionManager(
            context = this,
            keyStore = apiKeyStore,
            provider = GeminiApiClient(),
        )
        entitlementManager = EntitlementManager(this)

        chatModule = ChatModule(connectionManager)
        characterModule = CharacterModule()
        ownerVoiceModule = OwnerVoiceModule(context = this)
        voiceModule = VoiceModule(
            context = this,
            connectionManager = connectionManager,
            characterModule = characterModule,
            ownerVoiceModule = ownerVoiceModule,
        )
        automationModule = AutomationModule(connectionManager)
        taskAgentModule = TaskAgentModule(connectionManager)
    }

    fun onAppBackgrounded() {
        if (::voiceModule.isInitialized) {
            voiceModule.onAppBackgrounded()
        }
        if (::ownerVoiceModule.isInitialized) {
            ownerVoiceModule.onAppBackgrounded()
        }
        if (::characterModule.isInitialized) {
            characterModule.onAppBackgrounded()
        }
    }
}
