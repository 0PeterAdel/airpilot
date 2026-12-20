// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

/**
 * Zero-latency, zero-token instant command matcher supporting both English and Arabic.
 * Handles trivial navigation, scrolling, and direct single-app launches locally
 * before calling any cloud or local AI model.
 */
object InstantCommands {
    private val SCROLL_DOWN = Regex(
        "^(scroll\\s+down|swipe\\s+up|page\\s+down|انزل(\\s+لتحت|\\s+تحت|\\s+شوية)?|مرر\\s+للأسفل|مرر\\s+لاسفل)$",
        RegexOption.IGNORE_CASE,
    )
    private val SCROLL_UP = Regex(
        "^(scroll\\s+up|swipe\\s+down|page\\s+up|اطلع(\\s+لفوق|\\s+فوق|\\s+شوية)?|مرر\\s+للأعلى|مرر\\s+لاعلى)$",
        RegexOption.IGNORE_CASE,
    )
    private val GO_BACK = Regex(
        "^(go\\s+back|back|ارجع(\\s+لورا|\\s+ورا)?|رجوع|للخلف)$",
        RegexOption.IGNORE_CASE,
    )
    private val GO_HOME = Regex(
        "^(go\\s+home|home|home\\s+screen|الصفحة\\s+الرئيسية|الشاشة\\s+الرئيسية|الرئيسية|اطلع\\s+برة)$",
        RegexOption.IGNORE_CASE,
    )
    private val OPEN_DRAWER = Regex(
        "^(open\\s+app\\s+drawer|all\\s+apps|apps|افتح\\s+التطبيقات|كل\\s+التطبيقات|التطبيقات)$",
        RegexOption.IGNORE_CASE,
    )
    private val OPEN_APP_EN = Regex(
        "^(?:open|launch)\\s+([A-Za-z0-9][A-Za-z0-9 ._-]{1,28})$",
        RegexOption.IGNORE_CASE,
    )
    private val OPEN_APP_AR = Regex(
        "^(?:افتح|شغل|شغّل)\\s+(?:تطبيق\\s+|برنامج\\s+)?([\\p{L}0-9][\\p{L}0-9 ._-]{1,28})$",
    )
    private val MULTI_STEP_EN = Regex("\\b(and|then|search|send|play|message|call)\\b")
    private val MULTI_STEP_AR_VERB = Regex("^(?:ثم|و(?:غير|غيّر|عدل|عدّل|ابحث|ابعت|ارسل|أرسل|اكتب|شغل|شغّل|افتح|اعمل|دور|دوّر|اتصل|كلم|كلّم))$")

    fun match(raw: String): List<AgentAction>? {
        val text = raw.trim().trimEnd('.', '!', '؟', '?').trim()
        if (text.isEmpty() || text.length > 60) return null
        return when {
            SCROLL_DOWN.matches(text) -> listOf(AgentAction.Swipe(500.0, 740.0, 500.0, 260.0, 220L))
            SCROLL_UP.matches(text) -> listOf(AgentAction.Swipe(500.0, 260.0, 500.0, 740.0, 220L))
            GO_BACK.matches(text) -> listOf(AgentAction.PressKey("back"))
            GO_HOME.matches(text) -> listOf(AgentAction.PressKey("home"))
            OPEN_DRAWER.matches(text) -> listOf(AgentAction.PressKey("app_drawer"))
            !MULTI_STEP_EN.containsMatchIn(text.lowercase()) -> {
                val en = OPEN_APP_EN.matchEntire(text)?.groupValues?.getOrNull(1)?.trim()
                val ar = OPEN_APP_AR.matchEntire(text)?.groupValues?.getOrNull(1)?.trim()
                val appQuery = en ?: ar
                if (appQuery.isNullOrBlank()) return null
                val words = appQuery.split(Regex("\\s+"))
                val hasMultiStepAr = words.drop(1).any { it == "و" || MULTI_STEP_AR_VERB.matches(it) } || words.size > 3
                if (hasMultiStepAr) null else listOf(AgentAction.OpenApp(appQuery))
            }
            else -> null
        }
    }
}
