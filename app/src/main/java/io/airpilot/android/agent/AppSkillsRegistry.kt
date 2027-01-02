// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

/**
 * Modular, per-app Android navigation micro-skills injected lazily ONLY for the
 * active foreground package (45–70 tokens each), keeping the global system prompt
 * fast while making the agent expert across popular apps and OEM skins.
 */
object AppSkillsRegistry {
    fun skillFor(packageName: String?): String? {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return null
        return when {
            pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b" ->
                "WhatsApp: Tap a visible chat title or its row directly (avoid the profile photo; if missing from the UI table, tap(x, y) on its visible title center). Count pinned chats, skip filters and headers. Only for an offscreen chat use search_in_app(\"WhatsApp\", contact) or find_and_tap(\"Search\"/\"بحث\"). Use tap_and_type(\"Message\", text, false) or type_text(text, false) to compose — it auto-focuses both English and Arabic (\"مراسلة\") inputs. Enter in WhatsApp adds a newline, so when asked to send, check the chat header and tap \"Send\"/\"إرسال\" directly (or its visible icon center). Never ask the user to tap the input box or Send button."
            pkg == "com.google.android.youtube" ->
                "YouTube: Always prefer search_in_app(\"YouTube\", query) deep-link over manual typing. Tap \"Skip\"/\"تخطي\" on ads. Swipe up/down inside Shorts."
            pkg == "com.google.android.apps.maps" ->
                "Maps: Prefer search_in_app(\"Maps\", place) deep-link first, then find_and_tap(\"Directions\"/\"الاتجاهات\") and \"Start\"/\"بدء\"."
            pkg in BROWSER_PACKAGES ->
                "Browser: Prefer web_search(query) or open_url(url) directly instead of typing manually. Address bar is url_bar / \"Search or type URL\"."
            pkg == "com.android.settings" || pkg == "com.miui.securitycenter" ->
                "Settings: Prefer open_settings(section) first. Inside Settings use top search (\"Search settings\"/\"البحث في الإعدادات\") via tap_and_type instead of long scrolling."
            pkg == "org.telegram.messenger" || pkg == "org.telegram.messenger.web" ->
                "Telegram: Tap a visible conversation directly. Otherwise use search_in_app(\"Telegram\", query) or the Search icon to jump straight to chats/channels. Check the chat header. Send only when requested."
            pkg == "com.twitter.android" || pkg == "com.twitter.android.lite" ->
                "X: timeline_post opens a feed item. Match author and text, distinguish a quoted post from its parent. Expand Show more if needed. For a reply use Reply on that item, verify the handle and submit once only if asked. Post starts a new thread."
            pkg == "com.google.android.gm" ->
                "Gmail: Search by sender and subject. Check the account and latest message. Reply to the sender unless Reply all was requested. Verify recipients and attachments before a requested send."
            pkg == "com.google.android.calendar" ->
                "Calendar: Resolve relative dates in the device time zone. Check the account, date, time and recurrence. Look for an existing event before creating one. Add guests only if requested."
            pkg == "com.instagram.android" ->
                "Instagram: Use the Search tab (\"Search\"/\"بحث\") or scroll_to_text instead of long feed scrolling. Verify the account. Post or send a DM only when requested."
            pkg == "com.zhiliaoapp.musically" || pkg == "com.ss.android.ugc.trill" ->
                "TikTok: Use top-right Search icon (\"Search\"/\"بحث\") via tap_and_type. Swipe up for the next video."
            pkg == "com.facebook.katana" || pkg == "com.facebook.lite" ->
                "Facebook: Separate the stories carousel from the feed below it. Match the post author, first line and media. Reveal the footer of a clipped post before selecting its control. Open Comment/تعليق on that post or Reply/رد on the exact comment. Recheck the parent after the sheet opens. Post only when requested."
            pkg == "com.facebook.orca" ->
                "Messenger: Search by name. Distinguish groups from personal chats and verify the header. Draft without Enter. Send once only if requested."
            pkg == "com.android.vending" ->
                "Play Store: Prefer search_in_app(\"Play Store\", query) deep-link. Tap \"Install\"/\"تثبيت\" only when explicitly requested."
            pkg.contains("clock") || pkg.contains("deskclock") || pkg.contains("alarm") ->
                "Clock: Prefer device_shortcut(\"set_timer\", seconds) or device_shortcut(\"set_alarm\", \"HH:MM\") over manual picker taps."
            pkg.contains("contacts") || pkg.contains("dialer") ->
                "Contacts/Dialer: Prefer device_shortcut(\"open_dialer\", number) to prefill a phone number. Verify the number and tap Call only for an explicit call request."
            pkg.contains("files") || pkg.contains("documentsui") || pkg.contains("filemanager") || pkg.contains("gallery") ->
                "Files/Gallery: Use the in-app Search bar via tap_and_type to locate items instead of scrolling long grids."
            else -> null
        }
    }

    fun oemHint(manufacturer: String?): String = when (manufacturer?.trim()?.lowercase().orEmpty()) {
        "xiaomi", "redmi", "poco" ->
            "Device OEM: Xiaomi HyperOS/MIUI (Settings has top search bar; back gesture works from screen edges)."
        "samsung" ->
            "Device OEM: Samsung OneUI (Settings search icon is top-right; quick actions appear in OneUI headers)."
        "google" ->
            "Device OEM: Google Pixel Android (Settings search bar is at top; launch apps directly via open_app)."
        "oppo", "oneplus", "realme" ->
            "Device OEM: ColorOS/OxygenOS (Settings has top search bar)."
        else -> ""
    }

    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "org.mozilla.firefox",
        "com.microsoft.emmx",
        "com.sec.android.app.sbrowser",
    )
}
