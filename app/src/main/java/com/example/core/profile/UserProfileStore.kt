package com.example.core.profile

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException

data class UserProfileState(
    val preferredName: String = "",
    val age: Int? = null,
    val onboardingCompleted: Boolean = false,
    val isLoaded: Boolean = false,
)

/**
 * Local DataStore-backed user profile store for NEXIO AI.
 * Stores the user's preferred name, age, and onboarding completion state strictly on-device.
 */
class UserProfileStore(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> },
    ),
) {
    private val _state = MutableStateFlow(UserProfileState())
    val state: StateFlow<UserProfileState> = _state.asStateFlow()

    init {
        scope.launch {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) {
                        emit(emptyPreferences())
                    } else {
                        throw exception
                    }
                }
                .collect { prefs ->
                    _state.value = mapPreferences(prefs)
                }
        }
    }

    suspend fun awaitLoaded(): UserProfileState {
        if (_state.value.isLoaded) return _state.value
        val prefs = runCatching {
            dataStore.data
                .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
                .first()
        }.getOrElse { emptyPreferences() }
        return mapPreferences(prefs).also { _state.value = it }
    }

    suspend fun saveProfile(
        preferredName: String,
        ageInput: String?,
        markOnboardingCompleted: Boolean = false,
    ): UserProfileState {
        val cleanedName = sanitizeName(preferredName)
        val parsedAge = parseSafeAge(ageInput)
        val updatedPrefs = dataStore.edit { prefs ->
            if (cleanedName.isNotEmpty()) {
                prefs[KEY_PREFERRED_NAME] = cleanedName
            } else {
                prefs.remove(KEY_PREFERRED_NAME)
            }
            if (parsedAge != null) {
                prefs[KEY_AGE] = parsedAge
            } else {
                prefs.remove(KEY_AGE)
            }
            if (markOnboardingCompleted) {
                prefs[KEY_ONBOARDING_COMPLETED] = true
            }
        }
        return mapPreferences(updatedPrefs).also { _state.value = it }
    }

    fun saveProfileAsync(
        preferredName: String,
        ageInput: String?,
        markOnboardingCompleted: Boolean = false,
    ) {
        scope.launch {
            saveProfile(
                preferredName = preferredName,
                ageInput = ageInput,
                markOnboardingCompleted = markOnboardingCompleted,
            )
        }
    }

    suspend fun completeOnboarding(): UserProfileState {
        val updatedPrefs = dataStore.edit { prefs ->
            prefs[KEY_ONBOARDING_COMPLETED] = true
        }
        return mapPreferences(updatedPrefs).also { _state.value = it }
    }

    fun completeOnboardingAsync() {
        scope.launch {
            completeOnboarding()
        }
    }

    fun buildSystemContextNote(): String? {
        val current = _state.value
        val name = current.preferredName.trim()
        val age = current.age?.takeIf { it in 1..120 }
        if (name.isEmpty() && age == null) return null

        return buildString {
            if (name.isNotEmpty()) {
                append("User preferred name: \"$name\". Address the user naturally by this name when greeting or replying.")
            }
            if (age != null) {
                if (isNotEmpty()) append(' ')
                append("User age: $age (keep all guidance helpful, respectful, and strictly SFW).")
            }
        }
    }

    private fun mapPreferences(prefs: Preferences): UserProfileState {
        val rawName = prefs[KEY_PREFERRED_NAME].orEmpty()
        val rawAge = prefs[KEY_AGE]?.takeIf { it in 1..120 }
        val completed = prefs[KEY_ONBOARDING_COMPLETED] ?: false
        return UserProfileState(
            preferredName = rawName,
            age = rawAge,
            onboardingCompleted = completed,
            isLoaded = true,
        )
    }

    companion object {
        private val KEY_PREFERRED_NAME = stringPreferencesKey("preferred_name")
        private val KEY_AGE = intPreferencesKey("user_age")
        private val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")

        fun sanitizeName(raw: String): String =
            raw.trim()
                .replace(Regex("\\s+"), " ")
                .take(40)

        fun parseSafeAge(raw: String?): Int? =
            raw?.trim()?.toIntOrNull()?.takeIf { it in 1..120 }

        fun create(context: Context): UserProfileStore {
            val appCtx = context.applicationContext
            val store = PreferenceDataStoreFactory.create(
                produceFile = { appCtx.preferencesDataStoreFile("nexio_user_profile") },
            )
            return UserProfileStore(dataStore = store)
        }
    }
}
