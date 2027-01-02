// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import android.view.accessibility.AccessibilityWindowInfo
import io.airpilot.android.accessibility.UiElement
import io.airpilot.android.agent.ActionEvidence
import io.airpilot.android.agent.AgentAction
import io.airpilot.android.agent.AppLauncher
import io.airpilot.android.agent.LiveScreen
import io.airpilot.android.agent.canRunVisualOnly
import io.airpilot.android.input.SafeTextEditor
import io.airpilot.android.service.ControlAccessibilityService
import io.airpilot.android.service.ControlAccessibilityService.TargetWindow
import io.airpilot.android.service.ControlAccessibilityService.WindowCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WhatsAppControlAndTypingTest {

    @Test
    fun selectForegroundAppWindowIgnoresKeyboardOverlayAndSystemBars() {
        val windows = listOf(
            WindowCandidate(1, AccessibilityWindowInfo.TYPE_SYSTEM, "com.android.systemui", isFocused = false, isActive = false, layer = 5, hasRoot = true),
            WindowCandidate(2, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, "io.airpilot.android", isFocused = false, isActive = true, layer = 4, hasRoot = true),
            WindowCandidate(3, AccessibilityWindowInfo.TYPE_INPUT_METHOD, "com.google.android.inputmethod.latin", isFocused = true, isActive = true, layer = 3, hasRoot = true),
            WindowCandidate(4, AccessibilityWindowInfo.TYPE_APPLICATION, "com.whatsapp", isFocused = false, isActive = true, layer = 2, hasRoot = true),
        )
        val picked = ControlAccessibilityService.selectForegroundAppWindow(
            windows = windows,
            ownPackage = "io.airpilot.android",
            fallbackPackage = "com.google.android.inputmethod.latin",
            fallbackWindowId = 3,
            isKeyguardLocked = false,
        )
        assertEquals(4 to "com.whatsapp", picked)
    }

    @Test
    fun selectForegroundAppWindowBlocksSecurityWindowsKeyguardAndOwnApp() {
        val permissionOnTop = listOf(
            WindowCandidate(1, AccessibilityWindowInfo.TYPE_APPLICATION, "com.whatsapp", isFocused = false, isActive = false, layer = 1, hasRoot = true),
            WindowCandidate(2, AccessibilityWindowInfo.TYPE_APPLICATION, "com.android.permissioncontroller", isFocused = true, isActive = true, layer = 2, hasRoot = true),
        )
        assertNull(
            ControlAccessibilityService.selectForegroundAppWindow(
                permissionOnTop, "io.airpilot.android", "com.whatsapp", 1, isKeyguardLocked = false,
            ),
        )

        val whatsappOnly = listOf(
            WindowCandidate(1, AccessibilityWindowInfo.TYPE_APPLICATION, "com.whatsapp", isFocused = true, isActive = true, layer = 1, hasRoot = true),
        )
        assertNull(
            ControlAccessibilityService.selectForegroundAppWindow(
                whatsappOnly, "io.airpilot.android", "com.whatsapp", 1, isKeyguardLocked = true,
            ),
        )

        val ownApp = listOf(
            WindowCandidate(5, AccessibilityWindowInfo.TYPE_APPLICATION, "io.airpilot.android", isFocused = true, isActive = true, layer = 2, hasRoot = true),
        )
        assertNull(
            ControlAccessibilityService.selectForegroundAppWindow(
                ownApp, "io.airpilot.android", null, null, isKeyguardLocked = false,
            ),
        )
    }

    @Test
    fun targetWindowSameWindowIgnoresInputTypeChanges() {
        val before = TargetWindow(windowId = 12, appPackage = "com.whatsapp", inputType = 0)
        val focused = TargetWindow(windowId = 12, appPackage = "com.whatsapp", inputType = 0x00024001)
        val otherWindow = TargetWindow(windowId = 13, appPackage = "com.whatsapp", inputType = 0)
        val otherApp = TargetWindow(windowId = 12, appPackage = "org.telegram.messenger", inputType = 0)
        assertTrue(before.sameWindow(focused))
        assertFalse(before.sameWindow(otherWindow))
        assertFalse(before.sameWindow(otherApp))
        assertFalse(before.sameWindow(null))
    }

    @Test
    fun personalNotesMatchesChatTitleOverAvatarAndHandlesSelfSuffix() {
        val contactPhoto = UiElement(
            id = 1, role = "Image", label = "Personal Notes",
            centerX = 80, centerY = 400, left = 20, top = 340, right = 140, bottom = 460,
            clickable = true, editable = false, scrollable = false, focused = false,
            resource = "contact_photo",
        )
        val chatTitle = UiElement(
            id = 2, role = "Text", label = "Personal Notes (You)",
            centerX = 360, centerY = 390, left = 180, top = 360, right = 540, bottom = 420,
            clickable = false, editable = false, scrollable = false, focused = false,
            resource = "conversations_row_contact_name",
        )
        val matched = AppLauncher.findBestElement("Personal Notes", listOf(contactPhoto, chatTitle))
        assertEquals(chatTitle, matched)

        val screen = LiveScreen("com.whatsapp", 10, listOf(contactPhoto, chatTitle))
        assertEquals(chatTitle, screen.uniqueLabel("Personal Notes"))

        val arSelf = chatTitle.copy(id = 3, label = "ملاحظاتي (أنت)")
        assertEquals("ملاحظاتي", AppLauncher.stripSelfChatSuffix(AppLauncher.normalizeText(arSelf.label)))
        assertEquals(arSelf, LiveScreen("com.whatsapp", 10, listOf(arSelf)).uniqueLabel("ملاحظاتي"))
    }

    @Test
    fun bilingualSynonymsMatchArabicWhatsAppSendAndComposer() {
        val arabicSend = UiElement(
            id = 10, role = "Button", label = "إرسال",
            centerX = 960, centerY = 2100, left = 900, top = 2040, right = 1020, bottom = 2160,
            clickable = true, editable = false, scrollable = false, focused = false,
            resource = "send",
        )
        val arabicMessage = UiElement(
            id = 11, role = "Input", label = "مراسلة",
            centerX = 480, centerY = 2100, left = 120, top = 2040, right = 840, bottom = 2160,
            clickable = true, editable = true, scrollable = false, focused = false,
            resource = "entry",
        )
        assertEquals(arabicSend, AppLauncher.findBestElement("Send", listOf(arabicMessage, arabicSend)))
        assertEquals(arabicMessage, AppLauncher.findBestElement("Message", listOf(arabicSend, arabicMessage)))
    }

    @Test
    fun visibleTableRetainsUnfocusedComposerAndSendInLongChat() {
        val elements = mutableListOf<UiElement>()
        for (i in 1..50) {
            elements += UiElement(
                id = i, role = "Text", label = "This is a long chat message number $i inside WhatsApp",
                centerX = 500, centerY = 100 + i * 28, left = 60, top = 86 + i * 28, right = 940, bottom = 114 + i * 28,
                clickable = false, editable = false, scrollable = false, focused = false,
                resource = "message_text",
            )
        }
        val composer = UiElement(
            id = 51, role = "Input", label = "مراسلة",
            centerX = 460, centerY = 2100, left = 100, top = 2040, right = 820, bottom = 2160,
            clickable = true, editable = true, scrollable = false, focused = false,
            resource = "entry",
        )
        val sendBtn = UiElement(
            id = 52, role = "Button", label = "إرسال",
            centerX = 950, centerY = 2100, left = 890, top = 2040, right = 1010, bottom = 2160,
            clickable = true, editable = false, scrollable = false, focused = false,
            resource = "send",
        )
        elements += composer
        elements += sendBtn

        val compact = LiveScreen("com.whatsapp", 7, elements).visibleTable(expanded = false)
        assertEquals(30, compact.size)
        assertTrue("Composer must survive compact sampling", composer in compact)
        assertTrue("Send button must survive compact sampling", sendBtn in compact)
    }

    @Test
    fun verifyTextAppearedDetectsSilentNoOpsAndAcceptsLongAndArabicMessages() {
        assertFalse(SafeTextEditor.verifyTextAppeared("", "", afterShowingHint = false, typedText = "hello"))
        assertFalse(SafeTextEditor.verifyTextAppeared("", "Message", afterShowingHint = true, typedText = "Message"))
        assertFalse(SafeTextEditor.verifyTextAppeared("old", "old", afterShowingHint = false, typedText = "old"))
        assertTrue(SafeTextEditor.verifyTextAppeared("", "اهلا بيك يا صديقي", afterShowingHint = false, typedText = "أهلاً بيك يا صديقي"))

        val longMsg = "This is a deliberately long message that exceeds eighty characters so UiTreeExtractor truncates the readback label safely."
        val truncatedLabel = longMsg.take(80)
        assertTrue(SafeTextEditor.verifyTextAppeared("", truncatedLabel, afterShowingHint = false, typedText = longMsg))
    }

    @Test
    fun actionEvidenceRecognizesOpenedChatAndLongTypedText() {
        val chatRow = UiElement(
            id = 3, role = "Text", label = "Personal Notes",
            centerX = 400, centerY = 500, left = 160, top = 460, right = 640, bottom = 540,
            clickable = true, editable = false, scrollable = false, focused = false,
            resource = "conversations_row_contact_name",
        )
        val beforeChatList = LiveScreen(
            "com.whatsapp", 5,
            listOf(
                chatRow,
                chatRow.copy(id = 4, label = "Work Group", centerY = 700, top = 660, bottom = 740),
                chatRow.copy(id = 5, label = "Family Chat", centerY = 900, top = 860, bottom = 940),
                chatRow.copy(id = 6, label = "Delivery Alerts", centerY = 1100, top = 1060, bottom = 1140),
            ),
        )
        val composer = UiElement(
            id = 20, role = "Input", label = "Message",
            centerX = 460, centerY = 2100, left = 100, top = 2040, right = 820, bottom = 2160,
            clickable = true, editable = true, scrollable = false, focused = false,
            resource = "entry",
        )
        val insideChat = LiveScreen(
            "com.whatsapp", 5,
            listOf(
                UiElement(1, "Text", "Today", 500, 300, 400, 270, 600, 330, false, false, false, false),
                UiElement(2, "Text", "Buy milk", 500, 500, 300, 470, 700, 530, false, false, false, false),
                composer,
            ),
        )
        assertTrue(ActionEvidence.observed(AgentAction.FindAndTap("Personal Notes"), beforeChatList, insideChat))

        val longMsg = "Testing a very long WhatsApp note exceeding eighty characters to make sure evidence verifies the truncated field text properly."
        val afterTyping = insideChat.copy(
            elements = insideChat.elements.dropLast(1) + composer.copy(label = longMsg.take(80), focused = true),
        )
        assertTrue(ActionEvidence.observed(AgentAction.TypeText(longMsg), insideChat, afterTyping))
    }

    @Test
    fun api33AccessibilityConfigEnablesInputMethodEditorFlag() {
        val file = listOf(
            File("src/main/res/xml-v33/accessibility.xml"),
            File("app/src/main/res/xml-v33/accessibility.xml"),
        ).firstOrNull { it.exists() }
        assertNotNull("Expected res/xml-v33/accessibility.xml to exist", file)
        val xml = file!!.readText(Charsets.UTF_8)
        assertTrue("xml-v33/accessibility.xml must include flagInputMethodEditor", xml.contains("flagInputMethodEditor"))
        assertTrue("xml-v33/accessibility.xml must include typeWindowContentChanged", xml.contains("typeWindowContentChanged"))
        assertTrue("xml-v33/accessibility.xml must include typeViewClicked", xml.contains("typeViewClicked"))
        assertTrue("xml-v33/accessibility.xml must include typeViewScrolled", xml.contains("typeViewScrolled"))
    }

    @Test
    fun openAppRedirectsToVisibleChatOnlyInsideNonLauncherApps() {
        val personalNotes = UiElement(
            id = 14, role = "ViewGroup", label = "Personal notes",
            centerX = 540, centerY = 760, left = 24, top = 670, right = 1056, bottom = 850,
            clickable = true, editable = false, scrollable = false, focused = false,
            resource = "contact_row_container",
        )
        val waScreen = LiveScreen("com.whatsapp", 12, listOf(personalNotes))
        assertEquals(
            AgentAction.TapElement(14),
            waScreen.resolve(AgentAction.OpenApp("Personal Notes"), requested = null),
        )
        assertEquals(
            AgentAction.OpenApp("YouTube"),
            waScreen.resolve(AgentAction.OpenApp("YouTube"), requested = null),
        )
        val homeScreen = LiveScreen("com.miui.home", 2, listOf(personalNotes))
        assertEquals(
            AgentAction.OpenApp("Personal Notes"),
            homeScreen.resolve(AgentAction.OpenApp("Personal Notes"), requested = null),
        )
    }

    @Test
    fun emojiAndCompoundChatTitlesMatchSpokenQueries() {
        val avatar = UiElement(
            id = 1, role = "Image", label = "ShiftCore-Team👾",
            centerX = 110, centerY = 960, left = 40, top = 890, right = 180, bottom = 1030,
            clickable = true, editable = false, scrollable = false, focused = false,
            resource = "contact_photo",
        )
        val row = UiElement(
            id = 2, role = "ViewGroup", label = "ShiftCore-Team👾",
            centerX = 540, centerY = 960, left = 24, top = 870, right = 1056, bottom = 1050,
            clickable = true, editable = false, scrollable = false, focused = false,
            resource = "contact_row_container",
        )
        assertEquals(row, AppLauncher.findBestElement("Shift Core Team", listOf(avatar, row)))
        val screen = LiveScreen("com.whatsapp", 12, listOf(avatar, row))
        assertEquals(row, screen.uniqueLabel("Shift Core Team"))
        assertEquals(
            AgentAction.TapElement(2),
            screen.resolve(AgentAction.OpenApp("Shift Core Team"), requested = null),
        )
    }

    @Test
    fun realisticWhatsAppChatListRetainsAllSevenChatsAfterPrioritizeAndCompactTable() {
        val elements = mutableListOf<UiElement>()
        var id = 1
        fun add(
            role: String,
            label: String,
            top: Int,
            bottom: Int,
            left: Int = 24,
            right: Int = 1056,
            clickable: Boolean = false,
            resource: String = "",
        ): UiElement {
            val el = UiElement(
                id = id++, role = role, label = label,
                centerX = (left + right) / 2, centerY = (top + bottom) / 2,
                left = left, top = top, right = right, bottom = bottom,
                clickable = clickable, editable = false, scrollable = false, focused = false,
                resource = resource,
            )
            elements += el
            return el
        }

        // Top audio bar
        add("Button", "Play voice note", 120, 200, 24, 120, clickable = true, resource = "audio_play")
        add("Text", "Fady Esaam", 120, 200, 140, 860, clickable = false, resource = "audio_title")
        add("Button", "Close", 120, 200, 920, 1040, clickable = true, resource = "audio_close")
        // Search bar
        add("ViewGroup", "Ask Meta AI or Search", 230, 330, clickable = true, resource = "search_bar")
        // 5 filter chips
        listOf("All", "Unread", "Favorites", "Groups", "+").forEachIndexed { i, chip ->
            add("Button", chip, 350, 420, 24 + i * 200, 200 + i * 200, clickable = true, resource = "filter_chip")
        }

        // 7 realistic chats with row container, contact_photo avatar, title, snippet, timestamp
        val chatNames = listOf(
            "Cognitive AI Runtime Platform",
            "Personal notes",
            "ShiftCore-Team👾",
            "Red Nexus Community 3",
            "حاسبات ومعلومات مستوي 4_3",
            "Cs Level 4",
            "HackToLive Academy",
        )
        val chatRows = mutableListOf<UiElement>()
        chatNames.forEachIndexed { idx, name ->
            val top = 460 + idx * 190
            val bottom = top + 170
            add("Image", name, top + 20, top + 140, 30, 150, clickable = true, resource = "contact_photo")
            val title = add("Text", name, top + 20, top + 80, 180, 820, clickable = false, resource = "conversations_row_contact_name")
            add("Text", "Last preview message snippet for chat row $idx", top + 90, top + 145, 180, 820, clickable = false, resource = "single_msg_tv")
            add("Text", "12:0${idx} PM", top + 20, top + 70, 860, 1030, clickable = false, resource = "conversations_row_date")
            chatRows += title
        }

        // Floating Meta AI + New Chat FAB + 4 bottom tabs
        add("Button", "Meta AI", 1780, 1900, 900, 1030, clickable = true, resource = "meta_ai_fab")
        add("Button", "New chat", 1930, 2070, 890, 1040, clickable = true, resource = "fab")
        listOf("Chats", "Updates", "Communities", "Calls").forEachIndexed { i, tab ->
            add("Button", tab, 2120, 2280, i * 270, (i + 1) * 270, clickable = true, resource = "tab_$i")
        }

        val prioritized = io.airpilot.android.accessibility.UiTreeExtractor.prioritize(elements)
        val prioritizedLabels = prioritized.map { it.label }.toSet()
        for (name in chatNames) {
            assertTrue("Expected chat '$name' in prioritized elements", name in prioritizedLabels)
        }

        val compact = LiveScreen("com.whatsapp", 12, prioritized).visibleTable(expanded = false)
        val compactNonAvatarLabels = compact
            .filterNot { io.airpilot.android.accessibility.UiTreeExtractor.isAvatarElement(it) }
            .map { it.label }
            .toSet()
        for (name in chatNames) {
            assertTrue("Expected chat '$name' in compact visibleTable", name in compactNonAvatarLabels)
        }
        assertNotNull(LiveScreen("com.whatsapp", 12, prioritized).uniqueLabel("Shift Core Team"))
    }

    @Test
    fun namedDestinationHandlesArabicChatConnectors() {
        assertEquals("Shift Core Team", ActionEvidence.namedDestination("افتح الشات بتاع Shift Core Team"))
        assertEquals("Personal Notes", ActionEvidence.namedDestination("افتح شات بتاع Personal Notes"))
        assertNull(ActionEvidence.namedDestination("افتح تاني شات"))
    }

    @Test
    fun titleResourceAndTimestampBadgeHelpersClassifyCommonViews() {
        val extractor = io.airpilot.android.accessibility.UiTreeExtractor
        assertTrue(extractor.isTitleResource("conversations_row_contact_name"))
        assertTrue(extractor.isTitleResource("chat_title"))
        assertTrue(extractor.isTitleResource("display_name"))
        assertFalse(extractor.isTitleResource("badge_name"))
        assertFalse(extractor.isTitleResource("contact_photo_name"))
        assertFalse(extractor.isTitleResource("date_time"))

        assertTrue(extractor.looksLikeTimestampOrBadge("5"))
        assertTrue(extractor.looksLikeTimestampOrBadge("99+"))
        assertTrue(extractor.looksLikeTimestampOrBadge("12:08 PM"))
        assertTrue(extractor.looksLikeTimestampOrBadge("23:45"))
        assertTrue(extractor.looksLikeTimestampOrBadge("A"))
        assertFalse(extractor.looksLikeTimestampOrBadge("Personal notes"))
        assertFalse(extractor.looksLikeTimestampOrBadge("ShiftCore-Team👾"))
    }

    @Test
    fun classifyWindowCandidatesAllowsVisualOnlyForUnexposedAppWithThinSystemBars() {
        val xiaomiDump = listOf(
            WindowCandidate(
                windowId = 3450,
                type = AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
                appPackage = null,
                isFocused = false,
                isActive = false,
                layer = 2,
                hasRoot = false,
            ),
            WindowCandidate(
                windowId = 3443,
                type = AccessibilityWindowInfo.TYPE_SYSTEM,
                appPackage = null,
                isFocused = false,
                isActive = false,
                layer = 1,
                hasRoot = false,
                isLargeOverlay = false,
            ),
            WindowCandidate(
                windowId = 3444,
                type = AccessibilityWindowInfo.TYPE_SYSTEM,
                appPackage = null,
                isFocused = false,
                isActive = false,
                layer = 0,
                hasRoot = false,
                isLargeOverlay = false,
            ),
        )
        val result = ControlAccessibilityService.classifyWindowCandidates(
            windows = xiaomiDump,
            ownPackage = "io.airpilot.android.debug",
            fallbackPackage = "io.airpilot.android.debug",
            fallbackWindowId = null,
            isKeyguardLocked = false,
        )
        assertTrue(
            "Expected VisualOnlyWindow for unexposed foreground app dump, got $result",
            result is ControlAccessibilityService.WindowClassification.VisualOnlyWindow,
        )
    }

    @Test
    fun classifyWindowCandidatesBlocksSensitiveAndSystemSurfacesWhileKeepingAccessibleApp() {
        val thinSystemBars = listOf(
            WindowCandidate(1, AccessibilityWindowInfo.TYPE_SYSTEM, null, isFocused = false, isActive = false, layer = 1, hasRoot = false, isLargeOverlay = false),
            WindowCandidate(2, AccessibilityWindowInfo.TYPE_SYSTEM, null, isFocused = false, isActive = false, layer = 0, hasRoot = false, isLargeOverlay = false),
        )

        // Keyguard locked
        assertTrue(
            ControlAccessibilityService.classifyWindowCandidates(
                thinSystemBars, "io.airpilot.android.debug", null, null, isKeyguardLocked = true,
            ) is ControlAccessibilityService.WindowClassification.BlockedWindow,
        )

        // Focused or large TYPE_SYSTEM overlay (notification shade / biometric / power menu)
        val largeShade = listOf(
            WindowCandidate(10, AccessibilityWindowInfo.TYPE_SYSTEM, null, isFocused = false, isActive = false, layer = 3, hasRoot = false, isLargeOverlay = true),
        )
        val focusedSystem = listOf(
            WindowCandidate(11, AccessibilityWindowInfo.TYPE_SYSTEM, null, isFocused = true, isActive = true, layer = 3, hasRoot = false, isLargeOverlay = false),
        )
        assertTrue(
            ControlAccessibilityService.classifyWindowCandidates(
                largeShade, "io.airpilot.android.debug", null, null, isKeyguardLocked = false,
            ) is ControlAccessibilityService.WindowClassification.BlockedWindow,
        )
        assertTrue(
            ControlAccessibilityService.classifyWindowCandidates(
                focusedSystem, "io.airpilot.android.debug", null, null, isKeyguardLocked = false,
            ) is ControlAccessibilityService.WindowClassification.BlockedWindow,
        )

        // Secure password keyboard (Arabic and English titles)
        for (title in listOf("لوحة مفاتيح كلمات المرور", "Password keyboard", "Secure Keyboard")) {
            val secureIme = thinSystemBars + WindowCandidate(
                20, AccessibilityWindowInfo.TYPE_INPUT_METHOD, "com.google.android.inputmethod.latin",
                isFocused = true, isActive = true, layer = 4, hasRoot = false, title = title,
            )
            assertTrue(
                "Expected BlockedWindow for secure keyboard '$title'",
                ControlAccessibilityService.classifyWindowCandidates(
                    secureIme, "io.airpilot.android.debug", null, null, isKeyguardLocked = false,
                ) is ControlAccessibilityService.WindowClassification.BlockedWindow,
            )
        }

        // imeSensitiveOrBlocked flag
        assertTrue(
            ControlAccessibilityService.classifyWindowCandidates(
                thinSystemBars, "io.airpilot.android.debug", null, null, isKeyguardLocked = false, imeSensitiveOrBlocked = true,
            ) is ControlAccessibilityService.WindowClassification.BlockedWindow,
        )

        // Unrooted blocked security package or own app
        for (pkg in listOf("com.android.permissioncontroller", "com.miui.packageinstaller", "io.airpilot.android.debug")) {
            val unrooted = thinSystemBars + WindowCandidate(
                30, AccessibilityWindowInfo.TYPE_APPLICATION, pkg,
                isFocused = false, isActive = false, layer = 2, hasRoot = false,
            )
            assertTrue(
                "Expected BlockedWindow for unrooted app '$pkg'",
                ControlAccessibilityService.classifyWindowCandidates(
                    unrooted, "io.airpilot.android.debug", null, null, isKeyguardLocked = false,
                ) is ControlAccessibilityService.WindowClassification.BlockedWindow,
            )
        }

        // Unrooted blocked system title
        val installerTitle = thinSystemBars + WindowCandidate(
            31, AccessibilityWindowInfo.TYPE_APPLICATION, null,
            isFocused = false, isActive = false, layer = 2, hasRoot = false, title = "Package installer",
        )
        assertTrue(
            ControlAccessibilityService.classifyWindowCandidates(
                installerTitle, "io.airpilot.android.debug", null, null, isKeyguardLocked = false,
            ) is ControlAccessibilityService.WindowClassification.BlockedWindow,
        )

        // Accessible normal app (WhatsApp with root)
        val waAccessible = thinSystemBars + WindowCandidate(
            40, AccessibilityWindowInfo.TYPE_APPLICATION, "com.whatsapp",
            isFocused = true, isActive = true, layer = 2, hasRoot = true,
        )
        val picked = ControlAccessibilityService.classifyWindowCandidates(
            waAccessible, "io.airpilot.android.debug", null, null, isKeyguardLocked = false,
        )
        assertEquals(ControlAccessibilityService.WindowClassification.AccessibleWindow(40, "com.whatsapp"), picked)
    }

    @Test
    fun canRunVisualOnlyAllowsDirectGesturesAndImeTypingOnly() {
        assertTrue(AgentAction.TapPoint(500.0, 400.0).canRunVisualOnly())
        assertTrue(AgentAction.TapPoint(500.0, 400.0, longPress = true).canRunVisualOnly())
        assertTrue(AgentAction.Swipe.scroll("down").canRunVisualOnly())
        assertTrue(AgentAction.TypeText("Hello").canRunVisualOnly())
        assertTrue(
            AgentAction.RunSteps(listOf(AgentAction.TapPoint(500.0, 900.0), AgentAction.TypeText("Hi"))).canRunVisualOnly(),
        )

        assertFalse(AgentAction.FindAndTap("Personal Notes").canRunVisualOnly())
        assertFalse(AgentAction.TapElement(3).canRunVisualOnly())
        assertFalse(AgentAction.TapAndType("Message", "Hi").canRunVisualOnly())
        assertFalse(AgentAction.ScrollToText("Settings").canRunVisualOnly())
        assertFalse(
            AgentAction.RunSteps(listOf(AgentAction.TapPoint(500.0, 500.0), AgentAction.FindAndTap("Send"))).canRunVisualOnly(),
        )
    }
}
