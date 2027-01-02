// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

/** Only an explicit, complete user command may authorize capture. Never search within a message. */
internal object CaptureCommands {
    const val SCREENSHOT = "take_screenshot"
    const val START = "start_screen_recording"
    const val STOP = "stop_screen_recording"
    val kinds = setOf(SCREENSHOT, START, STOP)

    private const val PHOTO = "(?:screen ?shot|سكرين ?شوت|لقطه (?:للشاشه|الشاشه|شاشه))"
    private const val VIDEO = "(?:screen ?record(?:ing)?|سكرين ?(?:ريكورد|ريكرد)(?:ينج|نج)?|تسجيل (?:الشاشه|شاشه))"
    private val screenshot = Regex("(?:(?:take|capture|save|خد|خذ|تاخد|تعمل|اعمل|التقط|صور) ?(?:لي|me)? )?(?:a )?$PHOTO|صور الشاشه")
    private val start = Regex("(?:(?:start|begin|ابدا|شغل|فعل|اعمل|تعمل|تبدا|تشغل) ?(?:لي|me)? )?(?:a )?$VIDEO|(?:start )?record(?:ing)? (?:my |the )?screen|(?:سجل|تسجل)(?:لي)? الشاشه")
    private val stop = Regex("(?:stop|end|وقف|اوقف|اقفل|انهي) (?:the |ال)?(?:$VIDEO|تسجيل|recording)")

    fun match(text: String): String? {
        val command = text.trim().lowercase().trimEnd('!', '.', '؟', '?', '،', ',')
            .replace(Regex("[ً-ْـ]"), "").replace('أ', 'ا').replace('إ', 'ا').replace('ة', 'ه')
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""^(?:please |can you |could you |لو سمحت |ممكن |عايزك )+"""), "")
            .removeSuffix(" please").removeSuffix(" لو سمحت")
        return when {
            screenshot.matches(command) -> SCREENSHOT
            start.matches(command) -> START
            stop.matches(command) -> STOP
            else -> null
        }
    }
}
