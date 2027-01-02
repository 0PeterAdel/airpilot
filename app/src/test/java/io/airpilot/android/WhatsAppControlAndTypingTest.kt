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
}
