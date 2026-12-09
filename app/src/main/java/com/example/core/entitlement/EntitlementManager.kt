package com.example.core.entitlement

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class EntitlementTier(val displayName: String) {
    FREE("Free"),
    PRO("Premium"),
}

enum class FeatureGate(
    val title: String,
    val requiredTier: EntitlementTier,
    val description: String,
) {
    CORE_ASSISTANT(
        title = "Text Chat & Normal Mode",
        requiredTier = EntitlementTier.FREE,
        description = "Polite chat in Hindi, English & Hinglish with your Gemini key.",
    ),
    BASIC_LIVE(
        title = "Basic Live Voice (Daily Limit)",
        requiredTier = EntitlementTier.FREE,
        description = "Real-time Gemini Live voice up to the daily Free limit.",
    ),
    UNLIMITED_LIVE(
        title = "Unlimited Live Mode",
        requiredTier = EntitlementTier.PRO,
        description = "Unlimited real-time native audio conversation with barge-in.",
    ),
    GIRLFRIEND_MODE(
        title = "Girlfriend Mode",
        requiredTier = EntitlementTier.PRO,
        description = "Caring, affectionate, playful, warm companion (strictly SFW).",
    ),
    SCREEN_READING(
        title = "Screen Reading",
        requiredTier = EntitlementTier.PRO,
        description = "On-demand Accessibility screen context & smart summaries.",
    ),
    VIDEO_SYSTEM_AUDIO(
        title = "Video & System-Audio Listening",
        requiredTier = EntitlementTier.PRO,
        description = "Listen along with device playback audio during Live sessions.",
    ),
    VOICE_3D_AVATAR(
        title = "3D NEXIO Presence",
        requiredTier = EntitlementTier.PRO,
        description = "Full-featured 3D companion expressions and gestures.",
    ),
    MULTI_STEP_AUTOMATIONS(
        title = "Multi-Step Agent Tasks",
        requiredTier = EntitlementTier.PRO,
        description = "Checkpointed multi-step routines and verification.",
    ),
    MULTI_PROVIDER_ROUTING(
        title = "Multi-Provider Model Routing",
        requiredTier = EntitlementTier.PRO,
        description = "Switch smoothly across future model providers.",
    ),
    ECOSYSTEM_CONNECTORS(
        title = "App Connectors",
        requiredTier = EntitlementTier.PRO,
        description = "YouTube, Instagram, and messaging share workflows.",
    ),
}

data class EntitlementState(
    val tier: EntitlementTier = EntitlementTier.FREE,
    val adsEnabled: Boolean = false,
    val remainingDays: Int? = null,
    val expiresAtMillis: Long? = null,
    val expiresDateLabel: String? = null,
    val activatedCodePreview: String? = null,
    val licenseError: String? = null,
    val freeLiveDailyLimitSeconds: Int = DEFAULT_FREE_LIVE_DAILY_LIMIT_SECONDS,
    val freeLiveSecondsUsedToday: Int = 0,
) {
    val isPro: Boolean get() = tier == EntitlementTier.PRO
    val isPremium: Boolean get() = isPro

    val freeLiveRemainingSeconds: Int
        get() = if (isPro) {
            Int.MAX_VALUE
        } else {
            (freeLiveDailyLimitSeconds - freeLiveSecondsUsedToday).coerceAtLeast(0)
        }

    val hasFreeLiveQuotaRemaining: Boolean
        get() = isPro || freeLiveRemainingSeconds > 0

    fun hasAccess(feature: FeatureGate): Boolean =
        feature.requiredTier == EntitlementTier.FREE || isPro

    companion object {
        const val DEFAULT_FREE_LIVE_DAILY_LIMIT_SECONDS = 300 // 5 minutes/day for Free tier
    }
}

/**
 * Manages Free vs. Premium entitlements using offline Ed25519 signed license codes.
 *
 * Security & policy guarantees:
 * - Zero payment SDKs, zero login requirements, zero ads.
 * - Contains only the Ed25519 public key via [LicenseValidator]; verifies signature and
 *   expiration date completely offline and stores verified codes locally.
 * - Enforces daily Live Voice limits on the Free tier while granting Unlimited Live,
 *   Girlfriend Mode, Screen Reading, and Video/System-Audio Listening on Premium.
 */
class EntitlementManager(
    context: Context? = null,
    private val licenseValidator: LicenseValidator = LicenseValidator(),
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val freeLiveDailyLimitSeconds: Int = EntitlementState.DEFAULT_FREE_LIVE_DAILY_LIMIT_SECONDS,
) {
    private val prefs: SharedPreferences? = context?.applicationContext?.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    @Volatile
    private var cachedVerifiedCode: String? = prefs?.getString(KEY_LICENSE_CODE, null)

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<EntitlementState> = _state.asStateFlow()

    private fun currentDayBucket(): Long = clockMillis() / DAY_MILLIS

    private fun readUsedSecondsToday(): Int {
        val storedDay = prefs?.getLong(KEY_LIVE_DAY_BUCKET, -1L) ?: -1L
        val today = currentDayBucket()
        if (storedDay != today) {
            prefs?.edit()
                ?.putLong(KEY_LIVE_DAY_BUCKET, today)
                ?.putInt(KEY_LIVE_SECONDS_USED, 0)
                ?.apply()
            return 0
        }
        return (prefs?.getInt(KEY_LIVE_SECONDS_USED, 0) ?: 0).coerceAtLeast(0)
    }

    private fun buildInitialState(): EntitlementState {
        val usedToday = readUsedSecondsToday()
        val storedCode = cachedVerifiedCode
        if (storedCode.isNullOrBlank()) {
            return EntitlementState(
                tier = EntitlementTier.FREE,
                adsEnabled = false,
                freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                freeLiveSecondsUsedToday = usedToday,
            )
        }

        return when (val check = licenseValidator.validate(storedCode)) {
            is LicenseValidationResult.Valid -> {
                EntitlementState(
                    tier = EntitlementTier.PRO,
                    adsEnabled = false,
                    remainingDays = check.license.remainingDays,
                    expiresAtMillis = check.license.expiresAtMillis,
                    expiresDateLabel = formatDate(check.license.expiresAtMillis),
                    activatedCodePreview = check.license.maskedCodePreview,
                    freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                    freeLiveSecondsUsedToday = usedToday,
                )
            }
            is LicenseValidationResult.Invalid -> {
                cachedVerifiedCode = null
                if (check.isExpired) {
                    prefs?.edit()?.remove(KEY_LICENSE_CODE)?.apply()
                }
                EntitlementState(
                    tier = EntitlementTier.FREE,
                    adsEnabled = false,
                    licenseError = if (check.isExpired) check.reason else null,
                    freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                    freeLiveSecondsUsedToday = usedToday,
                )
            }
        }
    }

    fun hasAccess(feature: FeatureGate): Boolean {
        refreshEntitlement()
        return _state.value.hasAccess(feature)
    }

    fun activateLicenseCode(rawCode: String): LicenseValidationResult {
        val result = licenseValidator.validate(rawCode)
        val usedToday = readUsedSecondsToday()
        when (result) {
            is LicenseValidationResult.Valid -> {
                val lic = result.license
                cachedVerifiedCode = lic.normalizedCode
                prefs?.edit()?.putString(KEY_LICENSE_CODE, lic.normalizedCode)?.apply()
                _state.value = EntitlementState(
                    tier = EntitlementTier.PRO,
                    adsEnabled = false,
                    remainingDays = lic.remainingDays,
                    expiresAtMillis = lic.expiresAtMillis,
                    expiresDateLabel = formatDate(lic.expiresAtMillis),
                    activatedCodePreview = lic.maskedCodePreview,
                    licenseError = null,
                    freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                    freeLiveSecondsUsedToday = usedToday,
                )
            }
            is LicenseValidationResult.Invalid -> {
                _state.update { it.copy(licenseError = result.reason) }
            }
        }
        return result
    }

    fun clearLicense() {
        cachedVerifiedCode = null
        prefs?.edit()?.remove(KEY_LICENSE_CODE)?.apply()
        val usedToday = readUsedSecondsToday()
        _state.value = EntitlementState(
            tier = EntitlementTier.FREE,
            adsEnabled = false,
            remainingDays = null,
            expiresAtMillis = null,
            expiresDateLabel = null,
            activatedCodePreview = null,
            licenseError = null,
            freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
            freeLiveSecondsUsedToday = usedToday,
        )
    }

    fun clearLicenseError() {
        _state.update { it.copy(licenseError = null) }
    }

    fun refreshEntitlement() {
        val usedToday = readUsedSecondsToday()
        val storedCode = prefs?.getString(KEY_LICENSE_CODE, null) ?: cachedVerifiedCode
        if (storedCode.isNullOrBlank()) {
            _state.update {
                it.copy(
                    tier = EntitlementTier.FREE,
                    remainingDays = null,
                    expiresAtMillis = null,
                    expiresDateLabel = null,
                    activatedCodePreview = null,
                    freeLiveSecondsUsedToday = usedToday,
                )
            }
            return
        }

        when (val result = licenseValidator.validate(storedCode)) {
            is LicenseValidationResult.Valid -> {
                cachedVerifiedCode = result.license.normalizedCode
                _state.update {
                    it.copy(
                        tier = EntitlementTier.PRO,
                        remainingDays = result.license.remainingDays,
                        expiresAtMillis = result.license.expiresAtMillis,
                        expiresDateLabel = formatDate(result.license.expiresAtMillis),
                        activatedCodePreview = result.license.maskedCodePreview,
                        licenseError = null,
                        freeLiveSecondsUsedToday = usedToday,
                    )
                }
            }
            is LicenseValidationResult.Invalid -> {
                cachedVerifiedCode = null
                prefs?.edit()?.remove(KEY_LICENSE_CODE)?.apply()
                _state.update {
                    it.copy(
                        tier = EntitlementTier.FREE,
                        remainingDays = null,
                        expiresAtMillis = null,
                        expiresDateLabel = null,
                        activatedCodePreview = null,
                        licenseError = result.reason,
                        freeLiveSecondsUsedToday = usedToday,
                    )
                }
            }
        }
    }

    fun canStartLiveSession(): Boolean {
        refreshEntitlement()
        return _state.value.hasFreeLiveQuotaRemaining
    }

    /**
     * Records live voice usage seconds for the current calendar day on the Free tier.
     * Returns `true` if the user still has remaining quota (or is Premium), `false` once exhausted.
     */
    fun consumeLiveSeconds(seconds: Int): Boolean {
        refreshEntitlement()
        val snap = _state.value
        if (snap.isPro) return true
        val delta = seconds.coerceAtLeast(0)
        val today = currentDayBucket()
        val updatedUsed = (snap.freeLiveSecondsUsedToday + delta).coerceAtMost(freeLiveDailyLimitSeconds)
        prefs?.edit()
            ?.putLong(KEY_LIVE_DAY_BUCKET, today)
            ?.putInt(KEY_LIVE_SECONDS_USED, updatedUsed)
            ?.apply()
        _state.update {
            it.copy(
                freeLiveSecondsUsedToday = updatedUsed,
            )
        }
        return updatedUsed < freeLiveDailyLimitSeconds
    }

    private fun formatDate(epochMillis: Long): String {
        val fmt = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
        return fmt.format(Date(epochMillis))
    }

    private companion object {
        const val PREFS_NAME = "nexio_entitlement_prefs"
        const val KEY_LICENSE_CODE = "signed_license_code"
        const val KEY_LIVE_DAY_BUCKET = "free_live_day_bucket"
        const val KEY_LIVE_SECONDS_USED = "free_live_seconds_used"
        const val DAY_MILLIS = 86_400_000L
    }
}
