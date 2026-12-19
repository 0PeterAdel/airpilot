package io.airpilot.android.agent

/**
 * Zero-latency, zero-token instant command matcher supporting both English and Arabic.
 * Handles trivial navigation/scrolling locally before calling any cloud or local AI model.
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

    fun match(raw: String): List<AgentAction>? {
        val text = raw.trim().trimEnd('.', '!', '؟', '?').trim()
        if (text.isEmpty() || text.length > 60) return null
        return when {
            SCROLL_DOWN.matches(text) -> listOf(AgentAction.Swipe(500.0, 740.0, 500.0, 260.0, 250L))
            SCROLL_UP.matches(text) -> listOf(AgentAction.Swipe(500.0, 260.0, 500.0, 740.0, 250L))
            GO_BACK.matches(text) -> listOf(AgentAction.PressKey("back"))
            GO_HOME.matches(text) -> listOf(AgentAction.PressKey("home"))
            OPEN_DRAWER.matches(text) -> listOf(AgentAction.PressKey("app_drawer"))
            else -> null
        }
    }
}
