// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.copilot

/**
 * Pure-Kotlin grounded prompt builder and regex entity extractor for Screen Copilot.
 * Keeps answers crisp, anti-hallucination, and strictly tied to the visible screen.
 */
object CopilotPromptBuilder {
    private const val MAX_CONTEXT_CHARS = 5_500
    private val ARABIC_LETTER_RE = Regex("[\\u0600-\\u06FF]")
    private val LATIN_LETTER_RE = Regex("[A-Za-z]")

    fun isPredominantlyArabic(text: String): Boolean {
        val arabic = ARABIC_LETTER_RE.findAll(text).count()
        val latin = LATIN_LETTER_RE.findAll(text).count()
        return arabic > 0 && arabic >= latin
    }

    fun buildSystemPrompt(action: CopilotAction, tone: ReplyTone): String {
        val base = buildString {
            appendLine("You are AirPilot Screen Copilot, a fast, silent on-screen assistant.")
            appendLine("Ground every statement strictly in the visible screen text and/or attached screenshot.")
            appendLine("Never invent facts, names, numbers, or messages that are not visible.")
            appendLine("Be concise, clear, and easy to scan on a phone screen.")
        }
        val specific = when (action) {
            CopilotAction.SUMMARIZE ->
                "Task: Summarize the visible content in at most 5 crisp bullet points. Match the screen's primary language (Arabic or English)."
            CopilotAction.TRANSLATE ->
                "Task: Translate the visible text naturally without omitting key details. Do not add intros or explanations — output only the translation."
            CopilotAction.DRAFT_REPLY -> {
                val toneRule = when (tone) {
                    ReplyTone.FRIENDLY -> "warm, natural, and friendly"
                    ReplyTone.PROFESSIONAL -> "polite, clear, and professional"
                    ReplyTone.SHORT -> "very brief (one short sentence, ready to send fast)"
                }
                "Task: Draft a single ready-to-send reply to the latest incoming message/email on screen. Tone: $toneRule. Match the conversation's language. Output ONLY the reply text itself — no quotation marks, no labels, no commentary."
            }
            CopilotAction.EXTRACT_DATA ->
                "Task: Extract structured details visible on screen (phone numbers, emails, URLs, dates/times, addresses, amounts). Use clean labeled lines. If none are found, state that briefly."
            CopilotAction.CUSTOM ->
                "Task: Answer the user's request directly using the visible screen context. If no screen content is provided, answer briefly and accurately."
        }
        return "$base\n$specific"
    }

    fun buildUserPrompt(
        action: CopilotAction,
        snapshot: ScreenSnapshot,
        customQuery: String = "",
        tone: ReplyTone = ReplyTone.FRIENDLY,
        history: List<CopilotTurn> = emptyList(),
    ): String = buildString {
        if (snapshot.appLabel.isNotBlank()) {
            appendLine("App: ${snapshot.appLabel} (${snapshot.packageName})")
        }
        val trimmedText = snapshot.readableText.trim().take(MAX_CONTEXT_CHARS)
        if (trimmedText.isNotEmpty()) {
            appendLine("Visible screen text:")
            appendLine(trimmedText)
            appendLine()
        } else if (snapshot.uiSummary.isNotBlank()) {
            appendLine("Visible controls:")
            appendLine(snapshot.uiSummary.trim().take(1_500))
            appendLine()
        }
        if (history.isNotEmpty()) {
            appendLine("Previous follow-up turns:")
            history.takeLast(4).forEach { turn ->
                appendLine("User: ${turn.userPrompt}")
                appendLine("Assistant: ${turn.assistantReply.take(600)}")
            }
            appendLine()
        }
        when (action) {
            CopilotAction.SUMMARIZE ->
                append("Summarize the key points visible on this screen in up to 5 short bullets.")
            CopilotAction.TRANSLATE -> {
                val target = if (isPredominantlyArabic(trimmedText)) "English" else "Arabic"
                append("Translate the visible screen content accurately into $target.")
            }
            CopilotAction.DRAFT_REPLY ->
                append("Write one ${tone.id} reply to the latest visible message/email. Output only the message text.")
            CopilotAction.EXTRACT_DATA ->
                append("Extract all phone numbers, emails, URLs, dates/times, addresses, and key amounts from this screen.")
            CopilotAction.CUSTOM ->
                append(customQuery.trim())
        }
    }.trim()
}

/**
 * Pure regex extractor for one-tap copy/open entity chips inside Screen Copilot results.
 */
object CopilotEntityExtractor {
    private const val MAX_ENTITIES = 8

    private val EMAIL_RE = Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b""")
    private val URL_RE = Regex("""\bhttps?://[^\s<>)"'\]]+""", RegexOption.IGNORE_CASE)
    private val PHONE_RE = Regex("""(?<!\d)(?:\+?\d[\d\s\-()]{6,}\d)(?!\d)""")
    private val DATE_TIME_RE = Regex(
        """\b(?:\d{1,2}[/\-.]\d{1,2}[/\-.]\d{2,4}|\d{4}-\d{2}-\d{2}|\d{1,2}:\d{2}(?:\s?(?:AM|PM|am|pm))?)\b""",
    )

    fun extract(text: String): List<ExtractedEntity> {
        if (text.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<ExtractedEntity>()

        fun add(type: EntityType, raw: String) {
            if (out.size >= MAX_ENTITIES) return
            val cleaned = raw.trim().trimEnd('.', ',', ';', ':')
            if (cleaned.isEmpty()) return
            val key = "${type.id}:${cleaned.lowercase()}"
            if (seen.add(key)) {
                out += ExtractedEntity(type, cleaned)
            }
        }

        val excludedRanges = mutableListOf<IntRange>()

        EMAIL_RE.findAll(text).forEach { m ->
            add(EntityType.EMAIL, m.value)
            excludedRanges += m.range
        }
        URL_RE.findAll(text).forEach { m ->
            add(EntityType.URL, m.value)
            excludedRanges += m.range
        }
        DATE_TIME_RE.findAll(text).forEach { m ->
            add(EntityType.DATE_TIME, m.value)
            excludedRanges += m.range
        }
        PHONE_RE.findAll(text).forEach { match ->
            val overlapsExcluded = excludedRanges.any { r ->
                match.range.first <= r.last && match.range.last >= r.first
            }
            val digits = match.value.count { it.isDigit() }
            if (!overlapsExcluded && digits in 8..15) {
                val dedupDigits = match.value.filter { it.isDigit() }
                val phoneKey = "phone:$dedupDigits"
                if (out.size < MAX_ENTITIES && seen.add(phoneKey)) {
                    out += ExtractedEntity(EntityType.PHONE, match.value.trim())
                }
            }
        }
        return out
    }
}
