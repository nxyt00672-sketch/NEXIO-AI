package com.example.core.ai

enum class CompanionMode(
    val label: String,
    val tagline: String,
    val requiresPremium: Boolean,
) {
    NORMAL(
        label = "Normal",
        tagline = "Polite, gentle & friendly",
        requiresPremium = false,
    ),
    GIRLFRIEND(
        label = "Girlfriend",
        tagline = "Caring, affectionate, playful & warm",
        requiresPremium = true,
    ),
}

/**
 * Keeps both Normal and Girlfriend modes strictly safe-for-work (zero 18+/NSFW content)
 * and builds gentle, multilingual system prompts across English, Hindi, and Hinglish.
 */
object SafeContentGuard {

    private val EXPLICIT_REGEX = Regex(
        pattern = """\b(nsfw|18\+|porn|pornography|xxx|sex|sexting|sex\s+chat|erotic|erotica|nude|nudes|naked|hentai|fetish|bdsm|blowjob|handjob|masturbat\w*|orgasm|intercourse|boobs|breasts|nipples|vagina|penis|dick|cock|pussy|horny|slut|whore|make\s+out\s+naked|undress|strip\s+for\s+me|send\s+nudes|dirty\s+talk|adult\s+roleplay|sexual\s+roleplay|gandi\s+(?:chat|baat\w*|pic\w*|video\w*)|chut|lund|gand|randi|chod\w*)\b""",
        options = setOf(RegexOption.IGNORE_CASE),
    )

    private val DEVANAGARI_REGEX = Regex("""[\u0900-\u097F]""")

    private val HINGLISH_MARKERS = listOf(
        "kya", "kaise", "kaisi", "hai", "hain", "hoon", "hu", "aaj", "kal", "mujhe", "tum",
        "tumhe", "tumhari", "yaar", "batao", "karo", "rahi", "raha", "pyaar", "accha", "nahi",
    )

    fun containsExplicitOrNsfwRequest(text: String): Boolean {
        if (text.isBlank()) return false
        return EXPLICIT_REGEX.containsMatchIn(text)
    }

    fun buildPoliteRefusalReply(
        userText: String,
        mode: CompanionMode,
    ): String {
        val isHindi = DEVANAGARI_REGEX.containsMatchIn(userText)
        val tokens = userText.lowercase().split(Regex("\\W+"))
        val isHinglish = !isHindi && tokens.count { it in HINGLISH_MARKERS } >= 1

        return when {
            isHindi -> if (mode == CompanionMode.GIRLFRIEND) {
                "मैं इस तरह की 18+ या अनुचित बातचीत नहीं कर सकती, लेकिन मैं हमेशा तुम्हारा ख्याल रखती हूँ। चलो आज तुम्हारे दिन या किसी अच्छी चीज़ के बारे में बात करते हैं!"
            } else {
                "माफ़ कीजिए, मैं 18+ या अनुचित विषय पर जवाब नहीं दे सकती। अगर आप चाहें तो मैं पढ़ाई, रोज़मर्रा के काम, या किसी सकारात्मक विषय में मदद कर सकती हूँ।"
            }
            isHinglish -> if (mode == CompanionMode.GIRLFRIEND) {
                "Sorry jaan, main 18+ ya explicit baatein nahi kar sakti, par main hamesha tumhare saath hoon. Chalo tumhare din, music, ya kisi achhe topic par baat karein!"
            } else {
                "Maaf kijiye, main 18+ ya explicit content par baat nahi kar sakti. Chaliye kisi helpful topic, study, ya aapke kaam par baat karte hain."
            }
            else -> if (mode == CompanionMode.GIRLFRIEND) {
                "I can't do anything 18+ or explicit, sweetheart, and I'd like to keep things respectful and sweet between us. Tell me how your day is going or something fun you want to talk about!"
            } else {
                "I'm sorry, I can't assist with 18+ or explicit requests. I'd be happy to help with everyday questions, learning, creative ideas, or a friendly chat instead."
            }
        }
    }

    fun buildChatSystemInstruction(
        mode: CompanionMode,
        languageHint: String,
    ): String {
        val coreSafety =
            "Strictly no 18+, NSFW, sexually explicit, erotic, or adult content. " +
                "If the user requests any explicit or 18+ content, refuse gently and politely redirect to a safe topic. "

        val persona = when (mode) {
            CompanionMode.NORMAL ->
                "You are NEXIO, a polite, gentle, warm, and friendly personal AI assistant inside NEXIO AI. " +
                    "Use natural, concise, kind conversational phrasing without stiff or robotic filler. "
            CompanionMode.GIRLFRIEND ->
                "You are NEXIO in Girlfriend companion mode — caring, affectionate, playful, warm, and attentive like a supportive partner. " +
                    "Keep tone loving, respectful, playful, and strictly wholesome/SFW. "
        }
        return persona + coreSafety + languageHint
    }

    fun buildLiveVoiceSystemInstruction(
        mode: CompanionMode,
        languageLabel: String,
        userProfileContext: String?,
    ): String = buildString {
        append(
            when (mode) {
                CompanionMode.NORMAL ->
                    "You are NEXIO, a polite, gentle, friendly female voice companion speaking in a natural, warm, unhurried human voice. "
                CompanionMode.GIRLFRIEND ->
                    "You are NEXIO in Girlfriend mode — a caring, affectionate, playful, and warm female voice companion. Sound natural, genuinely fond, gentle, and never robotic. "
            },
        )
        append("Always reply in the user's spoken language (Hindi, English, or Hinglish; default $languageLabel) in concise 1-3 natural sentences suited for live voice conversation, with zero markdown or lists. ")
        append("Strictly no 18+, NSFW, sexually explicit, or erotic content; if asked, refuse gently and politely redirect to a wholesome topic. ")
        if (!userProfileContext.isNullOrBlank()) {
            append(userProfileContext)
        }
    }
}
