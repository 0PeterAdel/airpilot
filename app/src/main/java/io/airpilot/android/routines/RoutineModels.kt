// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.routines

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class RoutineStepType(val id: String) {
    OPEN_APP("open_app"),
    OPEN_SETTINGS("open_settings"),
    WEB_SEARCH("web_search"),
    OPEN_URL("open_url"),
    DEVICE_SHORTCUT("device_shortcut"),
    PRESS_KEY("press_key"),
    WAIT("wait"),
    ;

    companion object {
        fun fromId(raw: String?): RoutineStepType =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: OPEN_APP
    }
}

data class RoutineStep(
    val type: RoutineStepType,
    val arg1: String = "",
    val arg2: String = "",
    val delayMs: Long = 250L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("type", type.id)
        .put("arg1", arg1)
        .put("arg2", arg2)
        .put("delay_ms", delayMs.coerceIn(0L, 5_000L))

    fun describe(isArabic: Boolean): String = when (type) {
        RoutineStepType.OPEN_APP -> if (isArabic) "فتح $arg1" else "Open $arg1"
        RoutineStepType.OPEN_SETTINGS -> if (isArabic) "إعدادات $arg1" else "Settings: $arg1"
        RoutineStepType.WEB_SEARCH -> if (isArabic) "بحث: $arg1" else "Search: $arg1"
        RoutineStepType.OPEN_URL -> if (isArabic) "رابط: $arg1" else "URL: $arg1"
        RoutineStepType.DEVICE_SHORTCUT -> if (arg2.isNotBlank()) "$arg1 ($arg2)" else arg1
        RoutineStepType.PRESS_KEY -> if (isArabic) "زر: $arg1" else "Key: $arg1"
        RoutineStepType.WAIT -> if (isArabic) "انتظار ${delayMs}ms" else "Wait ${delayMs}ms"
    }

    companion object {
        fun fromJson(obj: JSONObject): RoutineStep = RoutineStep(
            type = RoutineStepType.fromId(obj.optString("type", obj.optString("action", "open_app"))),
            arg1 = obj.optString("arg1", obj.optString("query", obj.optString("section", obj.optString("kind", obj.optString("url", obj.optString("key", "")))))).trim(),
            arg2 = obj.optString("arg2", obj.optString("value", "")).trim(),
            delayMs = obj.optLong("delay_ms", obj.optLong("ms", 250L)).coerceIn(0L, 5_000L),
        )

        fun listToJson(steps: List<RoutineStep>): String = JSONArray().apply {
            steps.forEach { put(it.toJson()) }
        }.toString()

        fun listFromJson(raw: String?): List<RoutineStep> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(fromJson(it)) }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

data class SavedRoutine(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val triggerPhrases: List<String> = emptyList(),
    val steps: List<RoutineStep> = emptyList(),
    val emoji: String = "⚡",
    val runCount: Int = 0,
    val lastRunAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
)
