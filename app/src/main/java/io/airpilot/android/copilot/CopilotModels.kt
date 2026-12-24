// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.copilot

/**
 * Pure models shared across AirPilot's Spotlight Command Bar and 1-Tap Screen Copilot.
 */
enum class CopilotAction(val id: String) {
    SUMMARIZE("summarize"),
    TRANSLATE("translate"),
    DRAFT_REPLY("draft_reply"),
    EXTRACT_DATA("extract_data"),
    CUSTOM("custom"),
}

enum class ReplyTone(val id: String) {
    FRIENDLY("friendly"),
    PROFESSIONAL("professional"),
    SHORT("short"),
}

enum class EntityType(val id: String) {
    PHONE("phone"),
    EMAIL("email"),
    URL("url"),
    DATE_TIME("date_time"),
}

data class ExtractedEntity(
    val type: EntityType,
    val value: String,
)

data class ScreenSnapshot(
    val packageName: String = "",
    val appLabel: String = "",
    val readableText: String = "",
    val uiSummary: String = "",
    val hasEditableField: Boolean = false,
    val blockedBySafety: Boolean = false,
    val capturedAtMs: Long = 0L,
) {
    fun hasScreenContext(): Boolean =
        !blockedBySafety && (readableText.isNotBlank() || uiSummary.isNotBlank())
}

data class CopilotTurn(
    val userPrompt: String,
    val assistantReply: String,
)

data class CopilotResult(
    val action: CopilotAction,
    val title: String,
    val body: String,
    val insertableText: String? = null,
    val entities: List<ExtractedEntity> = emptyList(),
    val usedVision: Boolean = false,
    val latencyMs: Long = 0L,
)
