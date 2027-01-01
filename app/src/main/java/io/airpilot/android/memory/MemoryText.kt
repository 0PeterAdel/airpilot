// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.memory

import java.util.UUID

/** Text utilities for memory: tokenizing (Arabic + Latin), similarity, privacy redaction. */
object MemoryText {
    private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}]+")
    private val ARABIC_MARKS = Regex("[ـً-ْٰ]")
    private val APP_NAMES = mapOf(
        Regex("(?<!\\p{L})واتس\\s*اب(?!\\p{L})") to "whatsapp",
        Regex("(?<!\\p{L})فيس\\s*بوك(?!\\p{L})") to "facebook",
        Regex("(?<!\\p{L})ت[ي]?ل[ي]?جرام(?!\\p{L})") to "telegram",
    )
    private val STOPWORDS = setOf(
        "the", "a", "an", "to", "of", "in", "on", "and", "or", "for", "with", "my", "me", "please", "and",
        "is", "it", "this", "that", "then", "now", "open", "go", "can", "you", "i",
        "في", "من", "على", "الى", "إلى", "عن", "و", "يا", "لو", "سمحت", "ممكن", "عايز", "عاوز", "اريد", "أريد",
        "افتح", "ال", "دي", "ده", "هذا", "هذه", "انا", "أنا",
    )

    private val OTP_HINT = Regex(
        "(otp|one[- ]time|verification code|passcode|2fa|كود التحقق|رمز التحقق|رمز التفعيل|كود التفعيل)",
        RegexOption.IGNORE_CASE,
    )
    private val SECRET_HINT = Regex(
        "(password|passwd|pin code|\\bpin\\b|cvv|cvc|iban|seed phrase|private key|api key|كلمة السر|كلمة المرور|الباسورد|الرقم السري)",
        RegexOption.IGNORE_CASE,
    )
    private val LONG_DIGITS = Regex("\\p{Nd}[\\p{Nd}\\s-]{5,}\\p{Nd}")
    private val SECRET_TOKEN = Regex("\\b(sk|gsk|AIza|ghp|xox[bp])[-_A-Za-z0-9]{12,}\\b")
    private val SENSITIVE_PACKAGE_HINTS = listOf(
        "bank", "wallet", "pay", "finance", "authenticator", "authy", "1password", "bitwarden", "lastpass",
        "keepass", "dashlane", "crypto", "binance", "coinbase", "instapay", "vodafone.cash", "fawry",
    )
    private val FENCE = Regex("<{2,}|>{2,}")
    private val REMEMBER = Regex(
        "^(?:please\\s+)?(?:remember|note|keep in mind|don't forget)(?:\\s+that)?[:,]?\\s+(.{3,})$" +
            "|^(?:افتكر|إفتكر|اتذكر|تذكر|تفكر|خليك فاكر|احفظ|إحفظ)(?:\\s+(?:إن|ان|أن))?[:،,]?\\s+(.{3,})$",
        RegexOption.IGNORE_CASE,
    )

    fun newId(): String = UUID.randomUUID().toString().substring(0, 12)

    fun tokens(text: String): Set<String> =
        APP_NAMES.entries.fold(text.lowercase().replace(ARABIC_MARKS, "").replace('أ', 'ا').replace('آ', 'ا')) { value, (pattern, app) ->
            value.replace(pattern, app)
        }
            .replace('إ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
            .split(TOKEN_SPLIT)
            .map { it.removePrefix("ال").ifEmpty { it } }
            .filter { it.length >= 2 && it !in STOPWORDS }
            .toSet()

    /** Overlap coefficient in 0..1: shared tokens / smaller set size. */
    fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val shared = a.count { it in b }
        return shared.toDouble() / minOf(a.size, b.size)
    }

    fun isSensitiveText(text: String): Boolean {
        val plain = text.replace(ARABIC_MARKS, "")
        return OTP_HINT.containsMatchIn(plain) || SECRET_HINT.containsMatchIn(plain) || SECRET_TOKEN.containsMatchIn(plain)
    }

    fun isSensitivePackage(pkg: String?): Boolean {
        val p = pkg?.lowercase() ?: return false
        return SENSITIVE_PACKAGE_HINTS.any { it in p }
    }

    /** Masks long digit runs (phones, cards, OTPs) and API-key-like tokens. */
    fun redact(text: String): String =
        text.replace(SECRET_TOKEN, "[secret]").replace(LONG_DIGITS, "[#]")

    /** Removes fence markers and control characters so stored text can never break out of the memory block. */
    fun sanitize(text: String, maxLen: Int): String =
        text.replace(FENCE, "")
            .replace(Regex("[\\p{Cntrl}&&[^\\n]]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxLen)

    /** Returns the fact body for "remember that …" / "افتكر إن …" commands, or null. */
    fun parseRememberCommand(raw: String): String? {
        val m = REMEMBER.find(raw.trim()) ?: return null
        val body = (m.groups[1]?.value ?: m.groups[2]?.value)?.trim()?.trimEnd('.', '!') ?: return null
        return body.takeIf { it.length >= 3 }
    }
}
