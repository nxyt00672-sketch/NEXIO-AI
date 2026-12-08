package com.example.core.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class StoredKeyMetadata(
    val maskedPreview: String,
    val updatedAtMillis: Long,
    val encryptionStandard: String,
)

interface ApiKeyStore {
    fun saveApiKey(providerId: String, rawKey: String): StoredKeyMetadata
    fun getApiKey(providerId: String): String?
    fun getKeyMetadata(providerId: String): StoredKeyMetadata?
    fun clearApiKey(providerId: String)
    fun hasApiKey(providerId: String): Boolean = getApiKey(providerId) != null
}

/**
 * Hardware-backed Android Keystore (AES-256-GCM) vault for user-entered AI API keys.
 * Keys are encrypted before being persisted in private SharedPreferences and are never
 * logged or bundled into APK resources.
 */
class AndroidKeystoreApiKeyStore(
    context: Context,
) : ApiKeyStore {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    override fun saveApiKey(providerId: String, rawKey: String): StoredKeyMetadata {
        val sanitized = rawKey.trim()
        require(sanitized.isNotEmpty()) { "API key cannot be blank." }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encryptedBytes = cipher.doFinal(sanitized.toByteArray(StandardCharsets.UTF_8))

        val payload = "${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)}"
        val masked = maskApiKey(sanitized)
        val now = System.currentTimeMillis()

        prefs.edit()
            .putString(keyCipher(providerId), payload)
            .putString(keyMask(providerId), masked)
            .putLong(keyTimestamp(providerId), now)
            .apply()

        return StoredKeyMetadata(
            maskedPreview = masked,
            updatedAtMillis = now,
            encryptionStandard = ENCRYPTION_LABEL,
        )
    }

    @Synchronized
    override fun getApiKey(providerId: String): String? {
        val payload = prefs.getString(keyCipher(providerId), null) ?: return null
        val parts = payload.split(":")
        if (parts.size != 2) {
            clearApiKey(providerId)
            return null
        }

        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val key = getExistingSecretKey() ?: run {
                clearApiKey(providerId)
                return null
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            // Key invalidated or corrupted: fail safely without crashing the app.
            clearApiKey(providerId)
            null
        }
    }

    override fun getKeyMetadata(providerId: String): StoredKeyMetadata? {
        if (!prefs.contains(keyCipher(providerId))) return null
        val masked = prefs.getString(keyMask(providerId), null) ?: return null
        val updatedAt = prefs.getLong(keyTimestamp(providerId), 0L)
        return StoredKeyMetadata(
            maskedPreview = masked,
            updatedAtMillis = updatedAt,
            encryptionStandard = ENCRYPTION_LABEL,
        )
    }

    @Synchronized
    override fun clearApiKey(providerId: String) {
        prefs.edit()
            .remove(keyCipher(providerId))
            .remove(keyMask(providerId))
            .remove(keyTimestamp(providerId))
            .apply()
    }

    private fun getExistingSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun keyCipher(providerId: String) = "cipher_$providerId"
    private fun keyMask(providerId: String) = "mask_$providerId"
    private fun keyTimestamp(providerId: String) = "ts_$providerId"

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "nexio_ai_api_key_master_aes256"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val PREFS_NAME = "nexio_secure_api_vault"
        const val ENCRYPTION_LABEL = "Android Keystore · AES-256-GCM"

        fun maskApiKey(rawKey: String): String {
            val trimmed = rawKey.trim()
            if (trimmed.length <= 10) return "••••••"
            val prefix = trimmed.take(6)
            val suffix = trimmed.takeLast(4)
            return "$prefix••••••••$suffix"
        }
    }
}
