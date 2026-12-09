package com.example.core.entitlement

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class EntitlementTier(val displayName: String) {
    FREE("Free"),
    PRO("Pro"),
}

enum class ProSource {
    NONE,
    FIREBASE,
    OFFLINE_GRACE,
    OFFLINE_LICENSE,
    DEBUG_PREVIEW,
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
        title = "Extended Voice & Presence",
        requiredTier = EntitlementTier.PRO,
        description = "Full-featured live voice companion experience.",
    ),
    MULTI_STEP_AUTOMATIONS(
        title = "Multi-Step Agent Tasks",
        requiredTier = EntitlementTier.PRO,
        description = "Checkpointed multi-step routines and verification.",
    ),
    MULTI_PROVIDER_ROUTING(
        title = "Multi-Provider Model Routing",
        requiredTier = EntitlementTier.PRO,
        description = "Switch smoothly across supported AI models.",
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
    val accountUid: String? = null,
    val accountEmail: String? = null,
    val isSignedIn: Boolean = false,
    val authBusy: Boolean = false,
    val authError: String? = null,
    val redeemBusy: Boolean = false,
    val syncBusy: Boolean = false,
    val proSource: ProSource = ProSource.NONE,
    val proEndedNeedsRenew: Boolean = false,
    val deviceLimitReached: Boolean = false,
    val linkedDevicesCount: Int = 0,
    val debugProPreviewEnabled: Boolean = false,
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
        const val OFFLINE_GRACE_DAYS = 3
        const val OFFLINE_GRACE_MILLIS = OFFLINE_GRACE_DAYS * 86_400_000L
    }
}

/**
 * Manages Free vs. 30-Day Pro entitlements:
 * - Free tier requires NO sign-in.
 * - Cloud Pro verification (`entitlements/{uid}` + `codes/{code}`): evaluated strictly against
 *   Firestore server time (`serverNowMillis`), cached locally with a tamper-resistant 3-day offline grace,
 *   and automatically drops to Free with `"Pro ended - renew"` once expired.
 * - Preserves offline Ed25519 signed license validation (`LicenseValidator`) for offline codes & unit tests.
 * - Keeps debug-only `Pro Preview` strictly behind [isDebugBuild] (`BuildConfig.DEBUG`).
 */
class EntitlementManager(
    context: Context? = null,
    private val licenseValidator: LicenseValidator = LicenseValidator(),
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val freeLiveDailyLimitSeconds: Int = EntitlementState.DEFAULT_FREE_LIVE_DAILY_LIMIT_SECONDS,
    private val elapsedRealtimeMillis: () -> Long = {
        runCatching { SystemClock.elapsedRealtime() }.getOrElse { clockMillis() }
    },
    private val isDebugBuild: Boolean = runCatching { BuildConfig.DEBUG }.getOrDefault(false),
) {
    private val prefs: SharedPreferences? = context?.applicationContext?.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    @Volatile
    private var cachedVerifiedCode: String? = prefs?.getString(KEY_LICENSE_CODE, null)

    @Volatile
    private var debugProPreviewFlag: Boolean =
        if (isDebugBuild) (prefs?.getBoolean(KEY_DEBUG_PRO_PREVIEW, false) ?: false) else false

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<EntitlementState> = _state.asStateFlow()

    fun getOrCreateDeviceId(): String {
        val existing = prefs?.getString(KEY_INSTALL_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "dev-${UUID.randomUUID().toString().take(16)}"
        prefs?.edit()?.putString(KEY_INSTALL_DEVICE_ID, created)?.apply()
        return created
    }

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
        return evaluateEntitlementState(
            usedToday = readUsedSecondsToday(),
            currentAccountUid = prefs?.getString(KEY_ACCOUNT_UID, null),
            currentAccountEmail = prefs?.getString(KEY_ACCOUNT_EMAIL, null),
            authBusy = false,
            authError = null,
            redeemBusy = false,
            syncBusy = false,
            existingLicenseError = null,
            deviceLimitReached = false,
        )
    }

    private fun evaluateEntitlementState(
        usedToday: Int,
        currentAccountUid: String?,
        currentAccountEmail: String?,
        authBusy: Boolean,
        authError: String?,
        redeemBusy: Boolean,
        syncBusy: Boolean,
        existingLicenseError: String?,
        deviceLimitReached: Boolean,
    ): EntitlementState {
        val proEndedFlag = prefs?.getBoolean(KEY_PRO_ENDED_NEEDS_RENEW, false) ?: false

        // 1. Debug-only Pro Preview (never enabled in release builds)
        if (isDebugBuild && debugProPreviewFlag) {
            return EntitlementState(
                tier = EntitlementTier.PRO,
                adsEnabled = false,
                remainingDays = 30,
                expiresAtMillis = null,
                expiresDateLabel = "Debug Preview",
                activatedCodePreview = "DEBUG-PREVIEW",
                licenseError = null,
                freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                freeLiveSecondsUsedToday = usedToday,
                accountUid = currentAccountUid,
                accountEmail = currentAccountEmail,
                isSignedIn = !currentAccountUid.isNullOrBlank(),
                authBusy = authBusy,
                authError = authError,
                redeemBusy = redeemBusy,
                syncBusy = syncBusy,
                proSource = ProSource.DEBUG_PREVIEW,
                proEndedNeedsRenew = false,
                deviceLimitReached = false,
                linkedDevicesCount = 1,
                debugProPreviewEnabled = true,
            )
        }

        // 2. Server-verified Firebase Pro cache with tamper-resistant 3-day offline grace
        val cachedServerUid = prefs?.getString(KEY_SERVER_PRO_UID, null)
        val cachedExpiresAtMs = prefs?.getLong(KEY_SERVER_PRO_EXPIRES_MS, 0L) ?: 0L
        val verifiedServerMs = prefs?.getLong(KEY_SERVER_VERIFIED_SERVER_MS, 0L) ?: 0L
        val verifiedElapsedMs = prefs?.getLong(KEY_SERVER_VERIFIED_ELAPSED_MS, -1L) ?: -1L
        val verifiedWallMs = prefs?.getLong(KEY_SERVER_VERIFIED_WALL_MS, 0L) ?: 0L
        val cachedCodePreview = prefs?.getString(KEY_SERVER_LAST_CODE, null)
        val cachedDeviceCount = prefs?.getInt(KEY_SERVER_DEVICE_COUNT, 0) ?: 0

        if (!cachedServerUid.isNullOrBlank() &&
            (currentAccountUid == null || currentAccountUid == cachedServerUid) &&
            cachedExpiresAtMs > 0L &&
            verifiedServerMs > 0L
        ) {
            val nowWall = clockMillis()
            val nowElapsed = elapsedRealtimeMillis()
            val wallRewound = verifiedWallMs > 0L && (nowWall + CLOCK_REWIND_TOLERANCE_MILLIS < verifiedWallMs)

            val offlineElapsedMs = when {
                wallRewound -> Long.MAX_VALUE // Reject backward phone clock tampering
                verifiedElapsedMs >= 0L && nowElapsed >= verifiedElapsedMs -> nowElapsed - verifiedElapsedMs
                verifiedWallMs > 0L -> (nowWall - verifiedWallMs).coerceAtLeast(0L)
                else -> Long.MAX_VALUE
            }

            val effectiveServerNowMs = if (offlineElapsedMs == Long.MAX_VALUE) {
                Long.MAX_VALUE
            } else {
                verifiedServerMs + offlineElapsedMs
            }

            if (effectiveServerNowMs < cachedExpiresAtMs && offlineElapsedMs <= EntitlementState.OFFLINE_GRACE_MILLIS) {
                val remainingDays = computeRemainingDays(cachedExpiresAtMs, effectiveServerNowMs)
                val source = if (offlineElapsedMs <= ONLINE_FRESHNESS_MILLIS) {
                    ProSource.FIREBASE
                } else {
                    ProSource.OFFLINE_GRACE
                }
                return EntitlementState(
                    tier = EntitlementTier.PRO,
                    adsEnabled = false,
                    remainingDays = remainingDays,
                    expiresAtMillis = cachedExpiresAtMs,
                    expiresDateLabel = formatDate(cachedExpiresAtMs),
                    activatedCodePreview = cachedCodePreview?.let { maskCode(it) },
                    licenseError = existingLicenseError,
                    freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                    freeLiveSecondsUsedToday = usedToday,
                    accountUid = currentAccountUid ?: cachedServerUid,
                    accountEmail = currentAccountEmail,
                    isSignedIn = !(currentAccountUid ?: cachedServerUid).isNullOrBlank(),
                    authBusy = authBusy,
                    authError = authError,
                    redeemBusy = redeemBusy,
                    syncBusy = syncBusy,
                    proSource = source,
                    proEndedNeedsRenew = false,
                    deviceLimitReached = false,
                    linkedDevicesCount = cachedDeviceCount,
                    debugProPreviewEnabled = false,
                )
            } else if (!wallRewound && effectiveServerNowMs >= cachedExpiresAtMs) {
                // Past server expiration even during offline period -> auto-drop to Free + mark ended
                clearServerProCache(markEndedNeedsRenew = true)
            } else if (offlineElapsedMs > EntitlementState.OFFLINE_GRACE_MILLIS) {
                // 3-day offline grace exceeded without server re-verification
                return EntitlementState(
                    tier = EntitlementTier.FREE,
                    adsEnabled = false,
                    licenseError = existingLicenseError ?: if (wallRewound) {
                        "Device clock changed. Connect to verify Pro status."
                    } else {
                        "3-day offline grace ended. Connect to verify Pro."
                    },
                    freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                    freeLiveSecondsUsedToday = usedToday,
                    accountUid = currentAccountUid,
                    accountEmail = currentAccountEmail,
                    isSignedIn = !currentAccountUid.isNullOrBlank(),
                    authBusy = authBusy,
                    authError = authError,
                    redeemBusy = redeemBusy,
                    syncBusy = syncBusy,
                    proSource = ProSource.NONE,
                    proEndedNeedsRenew = proEndedFlag,
                    deviceLimitReached = deviceLimitReached,
                    linkedDevicesCount = cachedDeviceCount,
                    debugProPreviewEnabled = false,
                )
            }
        }

        // 3. Offline signed Ed25519 license fallback (unit tests & legacy offline codes)
        val storedCode = cachedVerifiedCode
        if (!storedCode.isNullOrBlank()) {
            when (val check = licenseValidator.validate(storedCode)) {
                is LicenseValidationResult.Valid -> {
                    return EntitlementState(
                        tier = EntitlementTier.PRO,
                        adsEnabled = false,
                        remainingDays = check.license.remainingDays,
                        expiresAtMillis = check.license.expiresAtMillis,
                        expiresDateLabel = formatDate(check.license.expiresAtMillis),
                        activatedCodePreview = check.license.maskedCodePreview,
                        licenseError = existingLicenseError,
                        freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                        freeLiveSecondsUsedToday = usedToday,
                        accountUid = currentAccountUid,
                        accountEmail = currentAccountEmail,
                        isSignedIn = !currentAccountUid.isNullOrBlank(),
                        authBusy = authBusy,
                        authError = authError,
                        redeemBusy = redeemBusy,
                        syncBusy = syncBusy,
                        proSource = ProSource.OFFLINE_LICENSE,
                        proEndedNeedsRenew = false,
                        deviceLimitReached = false,
                        linkedDevicesCount = 1,
                        debugProPreviewEnabled = false,
                    )
                }
                is LicenseValidationResult.Invalid -> {
                    cachedVerifiedCode = null
                    if (check.isExpired) {
                        prefs?.edit()
                            ?.remove(KEY_LICENSE_CODE)
                            ?.putBoolean(KEY_PRO_ENDED_NEEDS_RENEW, true)
                            ?.apply()
                    }
                    return EntitlementState(
                        tier = EntitlementTier.FREE,
                        adsEnabled = false,
                        licenseError = if (check.isExpired) check.reason else existingLicenseError,
                        freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                        freeLiveSecondsUsedToday = usedToday,
                        accountUid = currentAccountUid,
                        accountEmail = currentAccountEmail,
                        isSignedIn = !currentAccountUid.isNullOrBlank(),
                        authBusy = authBusy,
                        authError = authError,
                        redeemBusy = redeemBusy,
                        syncBusy = syncBusy,
                        proSource = ProSource.NONE,
                        proEndedNeedsRenew = check.isExpired || proEndedFlag,
                        deviceLimitReached = deviceLimitReached,
                        debugProPreviewEnabled = false,
                    )
                }
            }
        }

        val effectiveEnded = prefs?.getBoolean(KEY_PRO_ENDED_NEEDS_RENEW, false) ?: proEndedFlag
        return EntitlementState(
            tier = EntitlementTier.FREE,
            adsEnabled = false,
            licenseError = existingLicenseError,
            freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
            freeLiveSecondsUsedToday = usedToday,
            accountUid = currentAccountUid,
            accountEmail = currentAccountEmail,
            isSignedIn = !currentAccountUid.isNullOrBlank(),
            authBusy = authBusy,
            authError = authError,
            redeemBusy = redeemBusy,
            syncBusy = syncBusy,
            proSource = ProSource.NONE,
            proEndedNeedsRenew = effectiveEnded,
            deviceLimitReached = deviceLimitReached,
            debugProPreviewEnabled = false,
        )
    }

    fun hasAccess(feature: FeatureGate): Boolean {
        refreshEntitlement()
        return _state.value.hasAccess(feature)
    }

    fun updateSignedInAccount(uid: String?, email: String?) {
        val previousUid = _state.value.accountUid
        prefs?.edit()?.apply {
            if (uid.isNullOrBlank()) {
                remove(KEY_ACCOUNT_UID)
                remove(KEY_ACCOUNT_EMAIL)
            } else {
                putString(KEY_ACCOUNT_UID, uid)
                putString(KEY_ACCOUNT_EMAIL, email.orEmpty())
            }
            apply()
        }
        if (uid.isNullOrBlank() && !previousUid.isNullOrBlank()) {
            // Signing out drops cached Firebase account Pro cleanly without deleting local Free state
            clearServerProCache(markEndedNeedsRenew = false)
        }
        refreshEntitlement(
            overrideAccountUid = uid,
            overrideAccountEmail = email,
            clearAuthError = true,
        )
    }

    fun setAuthBusy(busy: Boolean, error: String? = null) {
        _state.update { it.copy(authBusy = busy, authError = error) }
    }

    fun setRedeemBusy(busy: Boolean, error: String? = null) {
        _state.update {
            it.copy(
                redeemBusy = busy,
                licenseError = if (busy) null else error,
            )
        }
    }

    fun setSyncBusy(busy: Boolean) {
        _state.update { it.copy(syncBusy = busy) }
    }

    fun applyServerEntitlement(
        uid: String,
        email: String?,
        serverNowMillis: Long,
        expiresAtMillis: Long,
        deviceIds: List<String>,
        lastCode: String?,
    ) {
        if (expiresAtMillis <= serverNowMillis) {
            markServerProExpired(uid = uid, email = email)
            return
        }
        prefs?.edit()
            ?.putString(KEY_ACCOUNT_UID, uid)
            ?.putString(KEY_ACCOUNT_EMAIL, email.orEmpty())
            ?.putString(KEY_SERVER_PRO_UID, uid)
            ?.putLong(KEY_SERVER_PRO_EXPIRES_MS, expiresAtMillis)
            ?.putLong(KEY_SERVER_VERIFIED_SERVER_MS, serverNowMillis)
            ?.putLong(KEY_SERVER_VERIFIED_ELAPSED_MS, elapsedRealtimeMillis())
            ?.putLong(KEY_SERVER_VERIFIED_WALL_MS, clockMillis())
            ?.putInt(KEY_SERVER_DEVICE_COUNT, deviceIds.size)
            ?.putString(KEY_SERVER_LAST_CODE, lastCode.orEmpty())
            ?.putBoolean(KEY_PRO_ENDED_NEEDS_RENEW, false)
            ?.apply()

        _state.value = evaluateEntitlementState(
            usedToday = readUsedSecondsToday(),
            currentAccountUid = uid,
            currentAccountEmail = email ?: _state.value.accountEmail,
            authBusy = false,
            authError = null,
            redeemBusy = false,
            syncBusy = false,
            existingLicenseError = null,
            deviceLimitReached = false,
        )
    }

    fun markServerProExpired(uid: String? = _state.value.accountUid, email: String? = _state.value.accountEmail) {
        clearServerProCache(markEndedNeedsRenew = true)
        _state.value = evaluateEntitlementState(
            usedToday = readUsedSecondsToday(),
            currentAccountUid = uid,
            currentAccountEmail = email,
            authBusy = false,
            authError = null,
            redeemBusy = false,
            syncBusy = false,
            existingLicenseError = null,
            deviceLimitReached = false,
        )
    }

    fun markServerNoEntitlement(uid: String? = _state.value.accountUid, email: String? = _state.value.accountEmail) {
        val hadActiveBefore = !prefs?.getString(KEY_SERVER_PRO_UID, null).isNullOrBlank()
        clearServerProCache(markEndedNeedsRenew = hadActiveBefore)
        _state.value = evaluateEntitlementState(
            usedToday = readUsedSecondsToday(),
            currentAccountUid = uid,
            currentAccountEmail = email,
            authBusy = false,
            authError = null,
            redeemBusy = false,
            syncBusy = false,
            existingLicenseError = null,
            deviceLimitReached = false,
        )
    }

    fun markDeviceLimitReached() {
        clearServerProCache(markEndedNeedsRenew = false)
        _state.value = evaluateEntitlementState(
            usedToday = readUsedSecondsToday(),
            currentAccountUid = _state.value.accountUid,
            currentAccountEmail = _state.value.accountEmail,
            authBusy = false,
            authError = null,
            redeemBusy = false,
            syncBusy = false,
            existingLicenseError = "Pro active on max 2 devices already.",
            deviceLimitReached = true,
        )
    }

    fun setDebugProPreview(enabled: Boolean) {
        if (!isDebugBuild) {
            debugProPreviewFlag = false
            return
        }
        debugProPreviewFlag = enabled
        prefs?.edit()?.putBoolean(KEY_DEBUG_PRO_PREVIEW, enabled)?.apply()
        refreshEntitlement()
    }

    fun activateLicenseCode(rawCode: String): LicenseValidationResult {
        val result = licenseValidator.validate(rawCode)
        val usedToday = readUsedSecondsToday()
        when (result) {
            is LicenseValidationResult.Valid -> {
                val lic = result.license
                cachedVerifiedCode = lic.normalizedCode
                prefs?.edit()
                    ?.putString(KEY_LICENSE_CODE, lic.normalizedCode)
                    ?.putBoolean(KEY_PRO_ENDED_NEEDS_RENEW, false)
                    ?.apply()
                _state.update { current ->
                    current.copy(
                        tier = EntitlementTier.PRO,
                        adsEnabled = false,
                        remainingDays = lic.remainingDays,
                        expiresAtMillis = lic.expiresAtMillis,
                        expiresDateLabel = formatDate(lic.expiresAtMillis),
                        activatedCodePreview = lic.maskedCodePreview,
                        licenseError = null,
                        freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                        freeLiveSecondsUsedToday = usedToday,
                        proSource = ProSource.OFFLINE_LICENSE,
                        proEndedNeedsRenew = false,
                        deviceLimitReached = false,
                    )
                }
            }
            is LicenseValidationResult.Invalid -> {
                _state.update { it.copy(licenseError = result.reason) }
            }
        }
        return result
    }

    fun clearLicense() {
        cachedVerifiedCode = null
        debugProPreviewFlag = false
        clearServerProCache(markEndedNeedsRenew = false)
        prefs?.edit()
            ?.remove(KEY_LICENSE_CODE)
            ?.remove(KEY_DEBUG_PRO_PREVIEW)
            ?.remove(KEY_PRO_ENDED_NEEDS_RENEW)
            ?.apply()
        val usedToday = readUsedSecondsToday()
        _state.update { current ->
            EntitlementState(
                tier = EntitlementTier.FREE,
                adsEnabled = false,
                freeLiveDailyLimitSeconds = freeLiveDailyLimitSeconds,
                freeLiveSecondsUsedToday = usedToday,
                accountUid = current.accountUid,
                accountEmail = current.accountEmail,
                isSignedIn = current.isSignedIn,
            )
        }
    }

    fun clearLicenseError() {
        _state.update { it.copy(licenseError = null, authError = null) }
    }

    fun refreshEntitlement() {
        refreshEntitlement(
            overrideAccountUid = _state.value.accountUid,
            overrideAccountEmail = _state.value.accountEmail,
            clearAuthError = false,
        )
    }

    private fun refreshEntitlement(
        overrideAccountUid: String?,
        overrideAccountEmail: String?,
        clearAuthError: Boolean,
    ) {
        val current = _state.value
        val usedToday = readUsedSecondsToday()
        _state.value = evaluateEntitlementState(
            usedToday = usedToday,
            currentAccountUid = overrideAccountUid,
            currentAccountEmail = overrideAccountEmail,
            authBusy = current.authBusy,
            authError = if (clearAuthError) null else current.authError,
            redeemBusy = current.redeemBusy,
            syncBusy = current.syncBusy,
            existingLicenseError = current.licenseError,
            deviceLimitReached = current.deviceLimitReached,
        )
    }

    fun canStartLiveSession(): Boolean {
        refreshEntitlement()
        return _state.value.hasFreeLiveQuotaRemaining
    }

    /**
     * Records live voice usage seconds for the current calendar day on the Free tier.
     * Returns `true` if the user still has remaining quota (or is Pro), `false` once exhausted.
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

    private fun clearServerProCache(markEndedNeedsRenew: Boolean) {
        prefs?.edit()?.apply {
            remove(KEY_SERVER_PRO_UID)
            remove(KEY_SERVER_PRO_EXPIRES_MS)
            remove(KEY_SERVER_VERIFIED_SERVER_MS)
            remove(KEY_SERVER_VERIFIED_ELAPSED_MS)
            remove(KEY_SERVER_VERIFIED_WALL_MS)
            remove(KEY_SERVER_DEVICE_COUNT)
            remove(KEY_SERVER_LAST_CODE)
            if (markEndedNeedsRenew) {
                putBoolean(KEY_PRO_ENDED_NEEDS_RENEW, true)
            } else {
                remove(KEY_PRO_ENDED_NEEDS_RENEW)
            }
            apply()
        }
    }

    private fun computeRemainingDays(expiresAtMs: Long, nowMs: Long): Int {
        val diff = (expiresAtMs - nowMs).coerceAtLeast(0L)
        return ((diff + DAY_MILLIS - 1L) / DAY_MILLIS).toInt().coerceAtLeast(1)
    }

    private fun maskCode(raw: String): String {
        val clean = raw.trim()
        if (clean.length <= 4) return "••••$clean"
        return "${clean.take(3)}•••${clean.takeLast(3)}"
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
        const val KEY_INSTALL_DEVICE_ID = "install_device_id"
        const val KEY_ACCOUNT_UID = "auth_uid"
        const val KEY_ACCOUNT_EMAIL = "auth_email"
        const val KEY_SERVER_PRO_UID = "server_pro_uid"
        const val KEY_SERVER_PRO_EXPIRES_MS = "server_pro_expires_ms"
        const val KEY_SERVER_VERIFIED_SERVER_MS = "server_verified_server_ms"
        const val KEY_SERVER_VERIFIED_ELAPSED_MS = "server_verified_elapsed_ms"
        const val KEY_SERVER_VERIFIED_WALL_MS = "server_verified_wall_ms"
        const val KEY_SERVER_DEVICE_COUNT = "server_device_count"
        const val KEY_SERVER_LAST_CODE = "server_last_code"
        const val KEY_PRO_ENDED_NEEDS_RENEW = "pro_ended_needs_renew"
        const val KEY_DEBUG_PRO_PREVIEW = "debug_pro_preview"

        const val DAY_MILLIS = 86_400_000L
        const val ONLINE_FRESHNESS_MILLIS = 5 * 60_000L
        const val CLOCK_REWIND_TOLERANCE_MILLIS = 60_000L
    }
}
