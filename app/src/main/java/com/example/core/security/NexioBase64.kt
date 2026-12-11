package com.example.core.security

import android.util.Base64 as AndroidBase64
import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin / Android-safe RFC 4648 Base64 helper compatible with API 24+ and JVM unit tests
 * without touching API-26+ `java.util.Base64`.
 */
object NexioBase64 {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE_TABLE = IntArray(256) { -1 }.apply {
        for (i in ALPHABET.indices) {
            this[ALPHABET[i].code] = i
        }
        this['-'.code] = 62
        this['_'.code] = 63
    }

    fun encode(bytes: ByteArray): String {
        val androidEncoded = runCatching {
            AndroidBase64.encodeToString(bytes, AndroidBase64.NO_WRAP)
        }.getOrNull()
        if (androidEncoded != null) return androidEncoded

        if (bytes.isEmpty()) return ""
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0

            val triplet = (b0 shl 16) or (b1 shl 8) or b2
            out.append(ALPHABET[(triplet shr 18) and 0x3F])
            out.append(ALPHABET[(triplet shr 12) and 0x3F])
            out.append(if (hasB1) ALPHABET[(triplet shr 6) and 0x3F] else '=')
            out.append(if (hasB2) ALPHABET[triplet and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decode(input: String): ByteArray? {
        val cleaned = input.trim()
        if (cleaned.isEmpty()) return ByteArray(0)

        val normalized = cleaned
            .replace('-', '+')
            .replace('_', '/')
            .let { str ->
                val noWs = str.filterNot { it.isWhitespace() }
                val rem = noWs.length % 4
                if (rem == 0) noWs else noWs + "=".repeat(4 - rem)
            }

        val androidDecoded = runCatching {
            AndroidBase64.decode(normalized, AndroidBase64.DEFAULT)
        }.getOrNull()
        if (androidDecoded != null) return androidDecoded

        return decodePureKotlin(normalized)
    }

    private fun decodePureKotlin(normalized: String): ByteArray? {
        if (normalized.length % 4 != 0) return null
        val out = ByteArrayOutputStream((normalized.length * 3) / 4)
        var i = 0
        while (i < normalized.length) {
            val c0 = normalized[i]
            val c1 = normalized[i + 1]
            val c2 = normalized[i + 2]
            val c3 = normalized[i + 3]

            val v0 = if (c0.code < 256) DECODE_TABLE[c0.code] else -1
            val v1 = if (c1.code < 256) DECODE_TABLE[c1.code] else -1
            if (v0 < 0 || v1 < 0) return null

            val v2 = when {
                c2 == '=' -> -2
                c2.code < 256 -> DECODE_TABLE[c2.code]
                else -> -1
            }
            val v3 = when {
                c3 == '=' -> -2
                c3.code < 256 -> DECODE_TABLE[c3.code]
                else -> -1
            }
            if (v2 == -1 || v3 == -1) return null
            if (v2 == -2 && v3 != -2) return null

            val b0 = (v0 shl 2) or (v1 shr 4)
            out.write(b0)
            if (v2 >= 0) {
                val b1 = ((v1 and 0x0F) shl 4) or (v2 shr 2)
                out.write(b1)
                if (v3 >= 0) {
                    val b2 = ((v2 and 0x03) shl 6) or v3
                    out.write(b2)
                }
            }
            i += 4
        }
        return out.toByteArray()
    }
}
