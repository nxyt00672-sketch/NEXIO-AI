package com.example.core.architecture

import com.example.core.ai.ConnectionStatus
import com.example.core.ai.ConnectionUiState

enum class RolloutPhase(
    val order: Int,
    val title: String,
    val summary: String,
) {
    PHASE_1_API_AND_CHAT(
        order = 1,
        title = "Phase 1 · API Key & Chat Stability",
        summary = "Reliable user Gemini API key storage, testing, and rock-solid Hindi/English/Hinglish chat with safe error & quota recovery.",
    ),
    PHASE_2_LIVE_CONVERSATION(
        order = 2,
        title = "Phase 2 · Live Conversation",
        summary = "Activated after Phase 1 stability is verified; uses connection recovery & reconnect guards so live voice sessions stay resilient.",
    ),
    PHASE_3_OWNER_VOICE_AND_MODULES(
        order = 3,
        title = "Phase 3 · Owner Voice (\"Om\") & Modules",
        summary = "On-device owner voice recognition (\"Om\"), followed sequentially by Screen Understanding, 3D Character, and Multi-Step Tasks.",
    ),
}

data class ThermalPerformanceBudget(
    val minAssetBudgetMb: Int = 200,
    val maxAssetBudgetMb: Int = 300,
    val preferOnDeviceCoreInteractions: Boolean = true,
    val idleBackgroundPollingEnabled: Boolean = false,
    val lazyAudioEngineInit: Boolean = true,
) {
    val label: String = "$minAssetBudgetMb–$maxAssetBudgetMb MB on-device cap · Low thermal/battery load"
}

data class RolloutStatusSnapshot(
    val budget: ThermalPerformanceBudget = ThermalPerformanceBudget(),
    val phase1ApiAndChatReady: Boolean,
    val phase2LiveConversationReady: Boolean,
    val phase3Sequence: List<String> = listOf(
        "3A. On-device Owner Voice Recognition (\"Om\")",
        "3B. Screen Understanding & Phone Control",
        "3C. 3D Character GLB/GLTF Stage",
        "3D. Multi-Step Agent & Ecosystem Connectors",
    ),
)

object NexioRolloutPlan {
    val defaultBudget = ThermalPerformanceBudget()

    fun evaluate(connectionState: ConnectionUiState): RolloutStatusSnapshot {
        val phase1Ready = connectionState.status is ConnectionStatus.Connected
        val phase2Ready = phase1Ready && connectionState.isStableForLiveSession
        return RolloutStatusSnapshot(
            budget = defaultBudget,
            phase1ApiAndChatReady = phase1Ready,
            phase2LiveConversationReady = phase2Ready,
        )
    }
}
