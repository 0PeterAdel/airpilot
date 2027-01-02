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
        "^(scroll(?:\\s+down)?|swipe\\s+up|page\\s+down|اسكرول|سكرول|اسكرول\\s+لتحت|سكرول\\s+لتحت|انزل(\\s+لتحت|\\s+تحت|\\s+شوية)?|مرر\\s+للأسفل|مرر\\s+لاسفل)$",
        RegexOption.IGNORE_CASE,
    )
    private val SCROLL_UP = Regex(
        "^(scroll\\s+up|swipe\\s+down|page\\s+up|اسكرول\\s+لفوق|سكرول\\s+لفوق|اطلع(\\s+لفوق|\\s+فوق|\\s+شوية)?|مرر\\s+للأعلى|مرر\\s+لاعلى)$",
        RegexOption.IGNORE_CASE,
    )
    private val REPEATED_SCROLL_EN = Regex(
        "^(?:scroll|swipe)\\s*(down|up)?\\s+(\\d+|once|twice|one|two|three|four|five|six|seven|eight|nine|ten)(?:\\s+times?)?$",
        RegexOption.IGNORE_CASE,
    )
    private val REPEATED_SCROLL_AR = Regex(
        "^(اسكرول|سكرول|انزل|اطلع|مرر)(?:\\s+(لتحت|تحت|للأسفل|لاسفل|لفوق|فوق|للأعلى|لاعلى))?\\s+(مرتين|مرة|مره|(?:\\d+|تلات|تلاته|تلاتة|ثلاث|ثلاثه|ثلاثة|اربع|أربع|اربعه|اربعة|أربعه|أربعة|خمس|خمسه|خمسة|ست|سته|ستة|سبع|سبعه|سبعة|تمن|تمنيه|ثمان|ثماني|ثمانيه|ثمانية|تسع|تسعه|تسعة|عشر|عشره|عشرة)(?:\\s+مرات)?)$",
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

    private val MEDIA_PAUSE = Regex("^(?:pause|pause\\s+music|play\\s+music|وقف\\s+(?:ال)?[اأ]غني[ةه]|وقف\\s+(?:ال)?موسيقي|وقف\\s+(?:ال)?موسيقى|شغل\\s+(?:ال)?[اأ]غني[ةه])$", RegexOption.IGNORE_CASE)
    private val MEDIA_NEXT = Regex("^(?:next\\s+song|next\\s+track|(?:ال)?[اأ]غني[ةه]\\s+الجاي[ةه])$", RegexOption.IGNORE_CASE)
    private val MEDIA_PREV = Regex("^(?:previous\\s+song|previous\\s+track|(?:ال)?[اأ]غني[ةه]\\s+اللي\\s+فاتت)$", RegexOption.IGNORE_CASE)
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

    // Do not interpret a trailing Egyptian "إزاي" as part of an app name.
    private val HOW_TO = Regex(
        """^(?:(?:ممكن\s+)?(?:(?:ت?قولي|قول[يى]|اشرحلي|وريني)\s+)?(?:[اإ]زا[ىي]|كيف)|(?:please\s+)?(?:how (?:do i|can i|to)|explain how to))\s""",
        RegexOption.IGNORE_CASE,
    )
    private val HOW_TO_SUFFIX = Regex("""\s+(?:[اإ]زا[ىي]|كيف|how|how to)$""", RegexOption.IGNORE_CASE)

    internal fun asksForInstructions(raw: String): Boolean {
        val text = raw.trim().trimEnd('.', '!', '؟', '?').trim()
        return HOW_TO.containsMatchIn(text) ||
            (HOW_TO_SUFFIX.containsMatchIn(text) && (OPEN_APP_AR.matches(text) || OPEN_APP_EN.matches(text)))
    }

    // References to visible content need the screen, even if the phrase resembles an app launch.
    private val SCREEN_REFERENCE = Regex(
        """(?:^|\s)(?:ده|دة|دي|دا|دول|هنا|اللي|قدامى|قدامي|قدامك|الشاشة|الشاشه|البوست|التعليق|الرسالة|الرابط|الصورة|الزرار|الفيديو|this|that|these|those|it|here|visible|on[- ]screen|the (?:post|link|photo|video|message|comment|button|first|second|last))(?:\s|$|[،,.!?؟])""",
        RegexOption.IGNORE_CASE,
    )

    private val OPERATION = Regex(
        """^(?:(?:please|can you|could you|ممكن|لو سمحت|عايزك)\s+)*(?:open|go to|tap|press|send|post|write|reply|delete|scroll|switch|turn|share|set|select|choose|start|stop|save|enable|disable|like|unlike|record|ادخل|أدخل|خش|اعمل|أعمل|دوس|اختار|اختر|خذ|خد|ابدأ|ابدا|سجل|وقف|انزل|ت?(?:افتح|فتح|ابعت|بعت|ارسل|أرسل|اضغط|ضغط|رد|اكتب|كتب|انشر|نشر|امسح|مسح|شغل|اقفل|قفل|غير|غيّر))(?=\s|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val COMPLETED = Regex(
        """(?:^|[\s،,.!])(?:done|sent|posted|opened|deleted|completed|successfully|تم|تمام|خلصت|نفذت|فتحت|بعت|بعتها|بعته|مسحت|كتبت|نشرت|اتعمل|اتفتح|اتبعت)(?:[\s،,.!]|$)""",
        RegexOption.IGNORE_CASE,
    )

    internal fun requestsOperation(raw: String) = !asksForInstructions(raw) &&
        (OPERATION.containsMatchIn(raw.trim()) || CaptureCommands.match(raw) != null)

    internal fun claimsCompletion(action: AgentAction): Boolean = COMPLETED.containsMatchIn(
        when (action) {
            is AgentAction.Done -> action.summary
            is AgentAction.Say -> action.message
            is AgentAction.ShowAnswer -> action.text
            else -> ""
        },
    )

    internal fun refersToScreen(raw: String): Boolean = SCREEN_REFERENCE.containsMatchIn(raw)

    fun match(raw: String): List<AgentAction>? {
        val text = raw.trim().trimEnd('.', '!', '؟', '?').trim()
        if (text.isEmpty() || text.length > 90 || asksForInstructions(text) || refersToScreen(text)) return null

        val sized = Regex("""^(?:scroll(?: down)?|انزل|اسكرول|سكرول)\s+(large|big|كبير|كتير|small|شوية|[0-9]{1,2}\s*[%٪])$""",
            RegexOption.IGNORE_CASE).matchEntire(normalizeDigits(text))
        if (sized != null) {
            val size = sized.groupValues[1].lowercase()
            val percent = size.takeWhile { it.isDigit() }.toIntOrNull()
            if (percent == 0) return null
            return listOf(ScrollPlanner.plan("down", if (size in setOf("small", "شوية")) "small" else "large", percent ?: 0))
        }
        // Direct device & settings shortcuts (evaluated before generic open_app)
        matchRepeatedScroll(text)?.let { return listOf(it) }
        when {
            SCROLL_DOWN.matches(text) -> return listOf(ScrollPlanner.plan("down", if (text.endsWith("شوية")) "small" else "auto"))
            SCROLL_UP.matches(text) -> return listOf(AgentAction.Swipe.scroll("up", small = text.endsWith("شوية")))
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

    internal fun matchRepeatedScroll(raw: String): AgentAction.Swipe? {
        val normalized = normalizeDigits(raw.trim())
        REPEATED_SCROLL_EN.matchEntire(normalized)?.let { m ->
            val dirRaw = m.groupValues[1].lowercase()
            val count = parseRepeatCount(m.groupValues[2]) ?: return null
            val isSwipe = normalized.lowercase().startsWith("swipe")
            val isUp = if (isSwipe) dirRaw == "down" else dirRaw == "up"
            return AgentAction.Swipe.scroll(if (isUp) "up" else "down", count)
        }
        REPEATED_SCROLL_AR.matchEntire(normalized)?.let { m ->
            val verb = m.groupValues[1]
            val dirWord = m.groupValues[2]
            val countToken = m.groupValues[3].replace(Regex("\\s+مرات$"), "").trim()
            val count = parseRepeatCount(countToken) ?: return null
            val isUp = verb == "اطلع" || dirWord in setOf("لفوق", "فوق", "للأعلى", "لاعلى")
            return AgentAction.Swipe.scroll(if (isUp) "up" else "down", count)
        }
        return null
    }

    private fun normalizeDigits(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                in '٠'..'٩' -> append('0' + (ch - '٠'))
                in '۰'..'۹' -> append('0' + (ch - '۰'))
                else -> append(ch)
            }
        }
    }

    internal fun parseRepeatCount(token: String?): Int? {
        val t = normalizeDigits(token.orEmpty()).trim().lowercase()
        if (t.isEmpty()) return null
        t.toIntOrNull()?.let { return it.coerceIn(1, 10) }
        return when (t) {
            "once", "one", "مرة", "مره" -> 1
            "twice", "two", "مرتين" -> 2
            "three", "تلات", "تلاته", "تلاتة", "ثلاث", "ثلاثه", "ثلاثة" -> 3
            "four", "اربع", "أربع", "اربعه", "اربعة", "أربعه", "أربعة" -> 4
            "five", "خمس", "خمسه", "خمسة" -> 5
            "six", "ست", "سته", "ستة" -> 6
            "seven", "سبع", "سبعه", "سبعة" -> 7
            "eight", "تمن", "تمنيه", "ثمان", "ثماني", "ثمانيه", "ثمانية" -> 8
            "nine", "تسع", "تسعه", "تسعة" -> 9
            "ten", "عشر", "عشره", "عشرة" -> 10
            else -> null
        }
    }
}
