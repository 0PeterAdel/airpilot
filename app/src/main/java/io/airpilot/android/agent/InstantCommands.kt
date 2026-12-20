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
    private val SETTINGS_WIFI = Regex("^(?:open\\s+wi-?fi|wi-?fi|افتح\\s+(?:ال)?واي\\s*فاي|واي\\s*فاي)$", RegexOption.IGNORE_CASE)
    private val SETTINGS_BT = Regex("^(?:open\\s+bluetooth|bluetooth|افتح\\s+(?:ال)?بلوتوث|بلوتوث)$", RegexOption.IGNORE_CASE)
    private val SETTINGS_BATTERY = Regex("^(?:open\\s+battery|افتح\\s+(?:ال)?بطاري[ةه])$", RegexOption.IGNORE_CASE)
    private val SETTINGS_DISPLAY = Regex("^(?:open\\s+(?:brightness|display)|افتح\\s+(?:ال)?سطوع|افتح\\s+(?:ال)?شاش[ةه])$", RegexOption.IGNORE_CASE)
    private val SETTINGS_SOUND = Regex("^(?:open\\s+(?:sound|volume)|افتح\\s+(?:ال)?صوت)$", RegexOption.IGNORE_CASE)

    private val YT_SEARCH_EN = Regex("^(?:search\\s+youtube\\s+for|youtube\\s+search)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val YT_SEARCH_AR = Regex("^(?:ابحث\\s+(?:في|علي|على)\\s+(?:ال)?يوتيوب\\s+عن|دور\\s+(?:في|على)\\s+(?:ال)?يوتيوب\\s+عن)\\s+(.+)$")
    private val YT_PLAY_AR = Regex("^(?:شغل|شغّل)\\s+(.+?)\\s+(?:على|علي)\\s+(?:ال)?يوتيوب$")

    private val MAPS_EN = Regex("^(?:directions\\s+to|navigate\\s+to)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val MAPS_AR = Regex("^(?:وديني|ودّيني|خرائط|خرايط)\\s+(.+)$")

    private val WEB_SEARCH_EN = Regex("^(?:search\\s+for|google)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val WEB_SEARCH_AR = Regex("^(?:ابحث\\s+عن|دور\\s+على|دوّر\\s+على|دور\\s+علي)\\s+(.+)$")

    private val TIMER_EN = Regex("^set\\s+timer\\s+(?:for\\s+)?(\\d+)\\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours)$", RegexOption.IGNORE_CASE)
    private val TIMER_AR = Regex("^(?:اضبط|اظبط|اعمل)\\s+(?:مؤقت|تايمر)\\s+(\\d+)\\s*(ثانيه|ثانية|ثواني|دقيقه|دقيقة|دقايق|دقائق|ساعه|ساعة|ساعات)$")

    private val ALARM_EN = Regex("^set\\s+alarm\\s+(?:for\\s+)?(\\d{1,2}(?::\\d{2})?)$", RegexOption.IGNORE_CASE)
    private val ALARM_AR = Regex("^(?:اضبط|اظبط|اعمل)\\s+(?:ال)?منبه\\s+(?:الساعة\\s+|الساعه\\s+)?(\\d{1,2}(?::\\d{2})?)$")

    private val MEDIA_PAUSE = Regex("^(?:pause|pause\\s+music|play\\s+music|وقف\\s+(?:ال)?اغني[ةه]|وقف\\s+(?:ال)?موسيقي|وقف\\s+(?:ال)?موسيقى|شغل\\s+(?:ال)?اغني[ةه])$", RegexOption.IGNORE_CASE)
    private val MEDIA_NEXT = Regex("^(?:next\\s+song|next\\s+track|الاغني[ةه]\\s+الجاي[ةه]|الأغني[ةه]\\s+الجاي[ةه])$", RegexOption.IGNORE_CASE)
    private val MEDIA_PREV = Regex("^(?:previous\\s+song|previous\\s+track|الاغني[ةه]\\s+اللي\\s+فاتت|الأغني[ةه]\\s+اللي\\s+فاتت)$", RegexOption.IGNORE_CASE)
    private val VOLUME_UP = Regex("^(?:volume\\s+up|louder|علي\\s+(?:ال)?صوت|علّي\\s+(?:ال)?صوت)$", RegexOption.IGNORE_CASE)
    private val VOLUME_DOWN = Regex("^(?:volume\\s+down|quieter|وطي\\s+(?:ال)?صوت|وطّي\\s+(?:ال)?صوت)$", RegexOption.IGNORE_CASE)
    private val VOLUME_MUTE = Regex("^(?:mute|اكتم\\s+(?:ال)?صوت)$", RegexOption.IGNORE_CASE)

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
        if (text.isEmpty() || text.length > 90) return null

        // Direct device & settings shortcuts (evaluated before generic open_app)
        when {
            SCROLL_DOWN.matches(text) -> return listOf(AgentAction.Swipe(500.0, 740.0, 500.0, 260.0, 200L))
            SCROLL_UP.matches(text) -> return listOf(AgentAction.Swipe(500.0, 260.0, 500.0, 740.0, 200L))
            GO_BACK.matches(text) -> return listOf(AgentAction.PressKey("back"))
            GO_HOME.matches(text) -> return listOf(AgentAction.PressKey("home"))
            OPEN_DRAWER.matches(text) -> return listOf(AgentAction.PressKey("app_drawer"))
            SETTINGS_WIFI.matches(text) -> return listOf(AgentAction.OpenSettings("wifi"))
            SETTINGS_BT.matches(text) -> return listOf(AgentAction.OpenSettings("bluetooth"))
            SETTINGS_BATTERY.matches(text) -> return listOf(AgentAction.OpenSettings("battery"))
            SETTINGS_DISPLAY.matches(text) -> return listOf(AgentAction.OpenSettings("display"))
            SETTINGS_SOUND.matches(text) -> return listOf(AgentAction.OpenSettings("sound"))
            MEDIA_PAUSE.matches(text) -> return listOf(AgentAction.DeviceShortcut("media_control", "play_pause"))
            MEDIA_NEXT.matches(text) -> return listOf(AgentAction.DeviceShortcut("media_control", "next"))
            MEDIA_PREV.matches(text) -> return listOf(AgentAction.DeviceShortcut("media_control", "previous"))
            VOLUME_UP.matches(text) -> return listOf(AgentAction.DeviceShortcut("media_control", "volume_up"))
            VOLUME_DOWN.matches(text) -> return listOf(AgentAction.DeviceShortcut("media_control", "volume_down"))
            VOLUME_MUTE.matches(text) -> return listOf(AgentAction.DeviceShortcut("media_control", "mute"))
        }

        // Deep-link searches & maps
        (YT_SEARCH_EN.matchEntire(text) ?: YT_SEARCH_AR.matchEntire(text) ?: YT_PLAY_AR.matchEntire(text))
            ?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { return listOf(AgentAction.SearchInApp("YouTube", it)) }

        (MAPS_EN.matchEntire(text) ?: MAPS_AR.matchEntire(text))
            ?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { return listOf(AgentAction.SearchInApp("Maps", it)) }

        (WEB_SEARCH_EN.matchEntire(text) ?: WEB_SEARCH_AR.matchEntire(text))
            ?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { return listOf(AgentAction.WebSearch(it)) }

        // Timers & alarms
        (TIMER_EN.matchEntire(text) ?: TIMER_AR.matchEntire(text))?.let { m ->
            val rawDur = "${m.groupValues[1]} ${m.groupValues[2]}"
            val secs = AppLauncher.parseTimerSeconds(rawDur) ?: return null
            return listOf(AgentAction.DeviceShortcut("set_timer", secs.toString()))
        }
        (ALARM_EN.matchEntire(text) ?: ALARM_AR.matchEntire(text))?.let { m ->
            val (h, min) = AppLauncher.parseAlarmTime(m.groupValues[1]) ?: return null
            return listOf(AgentAction.DeviceShortcut("set_alarm", "%02d:%02d".format(h, min)))
        }

        // Generic single-app launch
        return if (!MULTI_STEP_EN.containsMatchIn(text.lowercase())) {
            val en = OPEN_APP_EN.matchEntire(text)?.groupValues?.getOrNull(1)?.trim()
            val ar = OPEN_APP_AR.matchEntire(text)?.groupValues?.getOrNull(1)?.trim()
            val appQuery = en ?: ar
            if (appQuery.isNullOrBlank()) return null
            val words = appQuery.split(Regex("\\s+"))
            val hasMultiStepAr = words.drop(1).any { it == "و" || MULTI_STEP_AR_VERB.matches(it) } || words.size > 3
            if (hasMultiStepAr) null else listOf(AgentAction.OpenApp(appQuery))
        } else {
            null
        }
    }
}
