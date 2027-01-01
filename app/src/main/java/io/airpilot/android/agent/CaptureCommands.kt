// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

/** Only user requests, never screen content, memory, or model arguments, can authorize capture. */
internal object CaptureCommands {
    const val SCREENSHOT = "take_screenshot"
    const val START = "start_screen_recording"
    const val STOP = "stop_screen_recording"
    val kinds = setOf(SCREENSHOT, START, STOP)

    fun match(text: String): String? {
        val command = text.trim().lowercase().trimEnd('!', '.', '؟', '?')
            .replace(Regex("[ً-ْـ]"), "").replace('أ', 'ا').replace('إ', 'ا').replace('ة', 'ه')
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""^(?:please |can you |could you |لو سمحت |ممكن |عايزك )+"""), "")
            .removeSuffix(" please").removeSuffix(" لو سمحت")
        return when {
            Regex("""(?:take |capture |save )?(?:a )?screen ?shot|(?:(?:خد|خذ|تاخد|تعمل|اعمل|التقط|صور)(?:لي)? )?(?:سكرين ?شوت|لقطه (?:للشاشه|الشاشه)|لقطه شاشه)|صور الشاشه""").matches(command) -> SCREENSHOT
            Regex("""(?:start |begin )?(?:a )?screen recording|(?:start )?record(?:ing)? (?:my |the )?screen|(?:ابدا |شغل |فعل |اعمل |ابدالي |تبدا |تشغل )?(?:تسجيل الشاشه|سكرين ?ريكورد)|(?:سجل|تسجل)(?:لي)? الشاشه""").matches(command) -> START
            Regex("""(?:stop|end) (?:the )?(?:screen )?recording|(?:وقف|اوقف|اقفل|انهي) (?:تسجيل الشاشه|التسجيل|السكرين ?ريكورد|سكرين ?ريكورد)""").matches(command) -> STOP
            else -> null
        }
    }
}
