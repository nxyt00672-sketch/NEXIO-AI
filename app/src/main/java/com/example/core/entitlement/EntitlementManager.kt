package com.example.core.entitlement

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class EntitlementTier(val displayName: String) {
    FREE("Free"),
    PRO("Pro"),
}

enum class FeatureGate(
    val title: String,
    val requiredTier: EntitlementTier,
    val description: String,
) {
    CORE_ASSISTANT(
        title = "Core Intelligence & API Hub",
        requiredTier = EntitlementTier.FREE,
        description = "Direct Gemini API connection using your personal key.",
    ),
    VOICE_3D_AVATAR(
        title = "Voice & 3D NEXIO Presence",
        requiredTier = EntitlementTier.PRO,
        description = "Live conversational voice with interactive 3D assistant.",
    ),
    MULTI_STEP_AUTOMATIONS(
        title = "Multi-Step Automations",
        requiredTier = EntitlementTier.PRO,
        description = "Chained smart routines, triggers, and scheduled tasks.",
    ),
    MULTI_PROVIDER_ROUTING(
        title = "Multi-Provider Model Routing",
        requiredTier = EntitlementTier.PRO,
        description = "Add and switch between future external AI model providers.",
    ),
    ECOSYSTEM_CONNECTORS(
        title = "YouTube, Instagram & Messaging Connectors",
        requiredTier = EntitlementTier.PRO,
        description = "Official API & user-confirmed share workflows for external apps.",
    ),
}

data class EntitlementState(
    val tier: EntitlementTier = EntitlementTier.FREE,
    val adsEnabled: Boolean = false,
    val isPreviewOverrideActive: Boolean = false,
) {
    val isPro: Boolean get() = tier == EntitlementTier.PRO

    fun hasAccess(feature: FeatureGate): Boolean =
        feature.requiredTier == EntitlementTier.FREE || isPro
}

/**
 * Manages Free vs. Pro feature gates with strictly zero ads and no payment integration.
 * Defaults to [EntitlementTier.FREE] and persists local Pro Preview state when [context] is supplied.
 */
class EntitlementManager(context: Context? = null) {
    private val prefs: SharedPreferences? = context?.applicationContext?.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<EntitlementState> = _state.asStateFlow()

    private fun buildInitialState(): EntitlementState {
        val proPreview = prefs?.getBoolean(KEY_PRO_PREVIEW, false) ?: false
        return EntitlementState(
            tier = if (proPreview) EntitlementTier.PRO else EntitlementTier.FREE,
            adsEnabled = false,
            isPreviewOverrideActive = proPreview,
        )
    }

    fun hasAccess(feature: FeatureGate): Boolean = _state.value.hasAccess(feature)

    /**
     * Local developer preview switch to verify locked vs. unlocked UI flows
     * without introducing payment gateways.
     */
    fun setProPreviewEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_PRO_PREVIEW, enabled)?.apply()
        _state.update {
            it.copy(
                tier = if (enabled) EntitlementTier.PRO else EntitlementTier.FREE,
                adsEnabled = false,
                isPreviewOverrideActive = enabled,
            )
        }
    }

    private companion object {
        const val PREFS_NAME = "nexio_entitlement_prefs"
        const val KEY_PRO_PREVIEW = "pro_preview_enabled"
    }
}
