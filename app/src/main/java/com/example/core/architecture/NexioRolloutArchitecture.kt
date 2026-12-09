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
        title = "Chat & Gemini Key",
        summary = "Your personal Gemini API key stays encrypted on-device for Hindi, English, and Hinglish chat.",
    ),
    PHASE_2_LIVE_CONVERSATION(
        order = 2,
        title = "Live Voice & Orb",
        summary = "Low-latency native audio with automatic reconnect and floating Orb support.",
    ),
    PHASE_3_OWNER_VOICE_AND_MODULES(
        order = 3,
        title = "Local Privacy Modules",
        summary = "On-device owner voice filter, screen assistant, and automated routines.",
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
