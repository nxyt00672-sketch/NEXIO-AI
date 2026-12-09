package com.example.modules.voice

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

data class VoiceCandidateMeta(
    val name: String,
    val localeTag: String,
    val isNetworkConnectionRequired: Boolean,
    val quality: Int,
    val features: Set<String> = emptySet(),
)

/**
 * Helper for selecting a natural, warm female voice on Android TextToSpeech
 * and sanitizing chat/live responses so speech sounds human-like across Hindi, English, and Hinglish.
 */
object NexioVoiceTtsHelper {

    const val NATURAL_FEMALE_PITCH = 1.03f
    const val NATURAL_FEMALE_SPEECH_RATE = 0.97f

    private val FEMALE_NAME_HINTS = listOf(
        "female", "#female", "_f_", "-f-", "woman", "girl", "natural", "neural",
        "neerja", "swara", "heera", "veena", "lekha", "samantha", "karen", "aria", "jenny",
        // Google TTS & standard Android female voice identifiers (en-US, en-IN, hi-IN)
        "x-sfg", "x-tpf", "x-iob", "x-iom", "x-ena", "x-enc", "x-hia", "x-hie", "sfg", "tpf", "iob", "ena", "enc", "hia", "hie",
    )

    private val MALE_NAME_HINTS = listOf(
        "male", "#male", "_m_", "-m-", "man", "boy",
        "prabhat", "madhur", "rishi", "daniel", "guy",
        // Google TTS known male voice identifiers
        "x-tpd", "x-iol", "x-ene", "x-end", "x-hid", "tpd", "iol", "ene", "hid",
    )

    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\(([^)]+)\)""")
    private val SINGLE_EMPHASIS_REGEX = Regex("""\*([^*\n]+)\*""")
    private val URL_REGEX = Regex("""https?://\S+""")
    private val BULLET_PREFIX_REGEX = Regex("""(?m)^\s*[-*•#>]+\s+""")
    private val CODE_FENCE_REGEX = Regex("""```[a-zA-Z0-9_-]*""")

    /**
     * Picks the best available female Voice from [TextToSpeech.getVoices] for [targetLocale].
     */
    fun selectBestFemaleVoice(voices: Set<Voice>?, targetLocale: Locale): Voice? {
        if (voices.isNullOrEmpty()) return null
        val ordered = voices.toList()
        val candidates = ordered.map { voice ->
            VoiceCandidateMeta(
                name = voice.name.orEmpty(),
                localeTag = runCatching { voice.locale?.toLanguageTag().orEmpty() }.getOrDefault(""),
                isNetworkConnectionRequired = voice.isNetworkConnectionRequired,
                quality = voice.quality,
                features = runCatching { voice.features ?: emptySet() }.getOrDefault(emptySet()),
            )
        }
        val bestIndex = selectBestFemaleVoiceIndex(candidates, targetLocale.toLanguageTag())
        return if (bestIndex != null && bestIndex in ordered.indices) ordered[bestIndex] else null
    }

    /**
     * Pure deterministic scorer for unit tests & Android runtime voice selection.
     */
    fun selectBestFemaleVoiceIndex(
        candidates: List<VoiceCandidateMeta>,
        targetLanguageTag: String,
    ): Int? {
        if (candidates.isEmpty()) return null
        val normalizedTarget = targetLanguageTag.lowercase(Locale.ROOT).replace('_', '-')
        val targetLang = normalizedTarget.substringBefore('-')

        var bestIndex: Int? = null
        var bestScore = Int.MIN_VALUE

        candidates.forEachIndexed { index, candidate ->
            val score = scoreCandidate(candidate, normalizedTarget, targetLang)
            if (score > bestScore) {
                bestScore = score
                bestIndex = index
            }
        }
        return if (bestScore > 0) bestIndex else null
    }

    internal fun scoreCandidate(
        candidate: VoiceCandidateMeta,
        normalizedTargetTag: String,
        targetLang: String,
    ): Int {
        val candidateLocale = candidate.localeTag.lowercase(Locale.ROOT).replace('_', '-')
        val candidateLang = candidateLocale.substringBefore('-')

        var score = 0
        when {
            candidateLocale == normalizedTargetTag -> score += 85
            candidateLang == targetLang && targetLang.isNotBlank() -> score += 50
            candidateLang == "en" -> score += 12
            else -> score -= 40
        }

        val lowerName = candidate.name.lowercase(Locale.ROOT)
        val joinedFeatures = candidate.features.joinToString(" ").lowercase(Locale.ROOT)
        val combined = "$lowerName $joinedFeatures"

        val hasMaleMarker = MALE_NAME_HINTS.any { hint ->
            when {
                hint == "male" -> Regex("""\bmale\b""").containsMatchIn(combined)
                hint == "man" -> Regex("""\bman\b""").containsMatchIn(combined)
                else -> combined.contains(hint)
            }
        }
        val hasFemaleMarker = FEMALE_NAME_HINTS.any { combined.contains(it) }

        if (hasFemaleMarker) score += 65
        if (hasMaleMarker && !hasFemaleMarker) score -= 70

        if (candidate.quality >= Voice.QUALITY_HIGH) score += 16
        if (!candidate.isNetworkConnectionRequired) score += 10
        if (lowerName.contains("local")) score += 6

        return score
    }

    /**
     * Configures balanced pitch, speech rate, and best female voice cleanly on [TextToSpeech].
     */
    fun applyNaturalFemaleProfile(tts: TextToSpeech?, targetLocale: Locale): String? {
        if (tts == null) return null
        runCatching { tts.language = targetLocale }
        runCatching { tts.setPitch(NATURAL_FEMALE_PITCH) }
        runCatching { tts.setSpeechRate(NATURAL_FEMALE_SPEECH_RATE) }

        val bestVoice = runCatching {
            selectBestFemaleVoice(tts.voices, targetLocale)
        }.getOrNull()

        if (bestVoice != null) {
            runCatching { tts.voice = bestVoice }
        }
        return bestVoice?.name
    }

    /**
     * Cleans markdown tokens, bullet punctuation, and raw URLs so chat & live replies sound natural when spoken.
     */
    fun prepareTextForNaturalSpeech(rawText: String): String {
        var cleaned = rawText.trim()
        if (cleaned.isEmpty()) return ""

        cleaned = CODE_FENCE_REGEX.replace(cleaned, " ")
        cleaned = MARKDOWN_LINK_REGEX.replace(cleaned, "$1")
        cleaned = URL_REGEX.replace(cleaned, "link")
        cleaned = BULLET_PREFIX_REGEX.replace(cleaned, "")
        cleaned = cleaned
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
        cleaned = SINGLE_EMPHASIS_REGEX.replace(cleaned, "$1")
        cleaned = cleaned
            .replace("\r\n", ". ")
            .replace("\n", ". ")
            .replace(Regex("""\s*\.\s*\.+"""), ". ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

        return cleaned
    }
}
