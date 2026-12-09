package com.example.core.entitlement

import android.util.Base64
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class VerifiedLicense(
    val tier: EntitlementTier,
    val expiresAtMillis: Long,
    val remainingDays: Int,
    val normalizedCode: String,
    val maskedCodePreview: String,
)

sealed interface LicenseValidationResult {
    data class Valid(val license: VerifiedLicense) : LicenseValidationResult
    data class Invalid(val reason: String, val isExpired: Boolean = false) : LicenseValidationResult
}

/**
 * Offline Ed25519 signed license verifier for NEXIO AI.
 *
 * Security model:
 * - Contains ONLY the Ed25519 PUBLIC key; the signing private key never exists inside the app.
 * - Accepts codes formatted as `NEXIO1.<base64UrlPayload>.<base64UrlSignature>` (prefix optional),
 *   where the payload UTF-8 bytes are signed with Ed25519 and contain either:
 *   1) JSON: `{"tier":"PREMIUM","exp":"2027-12-31"}` or `{"tier":"PREMIUM","exp":1893456000}`
 *   2) Compact text: `PREMIUM|2027-12-31` or `PREMIUM|1893456000`
 */
class LicenseValidator(
    private val publicKeyBytes: ByteArray = hexToBytes(DEFAULT_PUBLIC_KEY_HEX),
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    fun validate(rawCode: String): LicenseValidationResult {
        val compact = rawCode.trim().replace(Regex("\\s+"), "")
        if (compact.isEmpty()) {
            return LicenseValidationResult.Invalid("Please enter a license code.")
        }

        val body = if (compact.startsWith(CODE_PREFIX, ignoreCase = true)) {
            compact.substring(CODE_PREFIX.length)
        } else {
            compact
        }

        val parts = body.split('.')
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            return LicenseValidationResult.Invalid(
                "Invalid license code format. Expected NEXIO1.<payload>.<signature>.",
            )
        }

        val payloadBytes = decodeBase64Url(parts[0])
            ?: return LicenseValidationResult.Invalid("Unable to decode license payload.")
        val signatureBytes = decodeBase64Url(parts[1])
            ?: return LicenseValidationResult.Invalid("Unable to decode license signature.")

        if (signatureBytes.size != 64) {
            return LicenseValidationResult.Invalid("Invalid Ed25519 signature length.")
        }

        val signatureValid = runCatching {
            Ed25519Verifier.verify(
                message = payloadBytes,
                signature = signatureBytes,
                publicKey = publicKeyBytes,
            )
        }.getOrDefault(false)

        if (!signatureValid) {
            return LicenseValidationResult.Invalid("Invalid license signature.")
        }

        val payloadText = payloadBytes.toString(Charsets.UTF_8).trim()
        val parsed = parsePayload(payloadText)
            ?: return LicenseValidationResult.Invalid("Unrecognized license payload.")

        if (parsed.tier != EntitlementTier.PRO) {
            return LicenseValidationResult.Invalid("License code does not grant Premium access.")
        }

        val now = clockMillis()
        if (now > parsed.expiresAtMillis) {
            return LicenseValidationResult.Invalid(
                reason = "This license code has expired.",
                isExpired = true,
            )
        }

        val remainingDays = computeRemainingDays(now, parsed.expiresAtMillis)
        val normalizedCode = "$CODE_PREFIX${parts[0]}.${parts[1]}"
        return LicenseValidationResult.Valid(
            VerifiedLicense(
                tier = EntitlementTier.PRO,
                expiresAtMillis = parsed.expiresAtMillis,
                remainingDays = remainingDays,
                normalizedCode = normalizedCode,
                maskedCodePreview = maskCode(normalizedCode),
            ),
        )
    }

    private data class ParsedPayload(
        val tier: EntitlementTier,
        val expiresAtMillis: Long,
    )

    private fun parsePayload(text: String): ParsedPayload? {
        if (text.startsWith("{")) {
            val map = runCatching { mapAdapter.fromJson(text) }.getOrNull() ?: return null
            val rawTier = (map["tier"] as? String ?: map["plan"] as? String).orEmpty()
            val tier = parseTier(rawTier) ?: return null
            val expRaw = map["exp"] ?: map["expiresAt"] ?: map["expiry"] ?: return null
            val expiresAtMillis = parseExpiryMillis(expRaw) ?: return null
            return ParsedPayload(tier = tier, expiresAtMillis = expiresAtMillis)
        }

        val pipeParts = text.split('|')
        if (pipeParts.size >= 2) {
            val tier = parseTier(pipeParts[0]) ?: return null
            val expiresAtMillis = parseExpiryMillis(pipeParts[1]) ?: return null
            return ParsedPayload(tier = tier, expiresAtMillis = expiresAtMillis)
        }
        return null
    }

    private fun parseTier(raw: String): EntitlementTier? = when (raw.trim().uppercase(Locale.ROOT)) {
        "PREMIUM", "PRO", "NEXIO_PREMIUM" -> EntitlementTier.PRO
        "FREE" -> EntitlementTier.FREE
        else -> null
    }

    private fun parseExpiryMillis(raw: Any): Long? = when (raw) {
        is Number -> normalizeEpochToMillis(raw.toLong())
        is String -> {
            val trimmed = raw.trim()
            val numeric = trimmed.toLongOrNull()
            if (numeric != null) {
                normalizeEpochToMillis(numeric)
            } else {
                parseIsoDateEndOfDayUtc(trimmed)
            }
        }
        else -> null
    }

    private fun normalizeEpochToMillis(epoch: Long): Long? {
        if (epoch <= 0L) return null
        return if (epoch < 10_000_000_000L) epoch * 1_000L else epoch
    }

    private fun parseIsoDateEndOfDayUtc(dateText: String): Long? {
        val clean = dateText.substringBefore('T').trim()
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val parsed = runCatching { fmt.parse(clean) }.getOrNull() ?: return null
        // Inclusive end of UTC day (23:59:59.999)
        return parsed.time + DAY_MILLIS - 1L
    }

    private fun decodeBase64Url(input: String): ByteArray? = runCatching {
        val normalized = input
            .replace('-', '+')
            .replace('_', '/')
            .let { str ->
                val rem = str.length % 4
                if (rem == 0) str else str + "=".repeat(4 - rem)
            }
        try {
            Base64.decode(normalized, Base64.DEFAULT)
        } catch (_: Throwable) {
            java.util.Base64.getUrlDecoder().decode(input)
        }
    }.getOrNull()

    private fun maskCode(code: String): String {
        if (code.length <= 16) return "NEXIO1••••"
        return "${code.take(12)}••••${code.takeLast(6)}"
    }

    companion object {
        const val CODE_PREFIX = "NEXIO1."
        private const val DAY_MILLIS = 86_400_000L

        /**
         * Embedded Ed25519 PUBLIC key (32 bytes, Curve25519 compressed point).
         * No signing/private key is embedded anywhere in this application.
         */
        const val DEFAULT_PUBLIC_KEY_HEX =
            "7d4d0e7f6153a69b6242b522abbee685fda4420f8834b108c3bdae369ef549fa"

        fun computeRemainingDays(nowMillis: Long, expiresAtMillis: Long): Int {
            val diff = (expiresAtMillis - nowMillis).coerceAtLeast(0L)
            return ((diff + DAY_MILLIS - 1L) / DAY_MILLIS).toInt().coerceAtLeast(1)
        }

        fun hexToBytes(hex: String): ByteArray {
            val clean = hex.trim()
            require(clean.length % 2 == 0) { "Invalid hex length" }
            return ByteArray(clean.length / 2) { idx ->
                clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
        }
    }
}
