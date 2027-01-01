// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.agent.ActionParser
import io.airpilot.android.agent.AgentAction
import io.airpilot.android.agent.AppSkillsRegistry
import io.airpilot.android.agent.InstantCommands
import io.airpilot.android.agent.LiveTranscriptFastPath
import io.airpilot.android.agent.PromptBuilder
import io.airpilot.android.notifications.CapturedNotification
import io.airpilot.android.notifications.NotificationBuffer
import io.airpilot.android.providers.ProviderConfig
import io.airpilot.android.safety.OnDeviceSafetyGate
import io.airpilot.android.safety.OnDeviceSafetyGate.Decision
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectActionsTest {
    @Test
    fun directModeSkipsAirPilotDialogsButStillBlocksPermissionWindows() {
        val direct = ProviderConfig(confirmationsEnabled = false).forSession(unattended = false)
        fun verdict(action: String, label: String, pkg: String = "com.example.chat") =
            OnDeviceSafetyGate.evaluate(action, pkg, label, "Hi\n", direct.confirmationsEnabled).decision
        for (label in listOf("Send", "إرسال", "Delete", "ادفع", "Submit")) {
            assertEquals(Decision.ALLOW, verdict("tap_element", label))
        }
        assertEquals(Decision.ALLOW, verdict("reply_notification", "Reply"))
        assertEquals(Decision.ALLOW, verdict("type_text", "Message"))
        assertEquals(Decision.DENY, verdict("tap", "Allow", "com.android.permissioncontroller"))
    }

    @Test
    fun unattendedSessionsRetainConfirmationsWithoutOverwritingThePreference() {
        assertFalse(ProviderConfig().forSession(unattended = false).confirmationsEnabled)
        assertTrue(ProviderConfig(confirmationsEnabled = true).forSession(unattended = false).confirmationsEnabled)
        val stored = ProviderConfig(confirmationsEnabled = false)
        assertTrue(stored.forSession(unattended = true).confirmationsEnabled)
        assertFalse(stored.forSession(unattended = false).confirmationsEnabled)
    }

    @Test
    fun sessionContextAndChatHintsDoNotRequestDuplicateConfirmation() {
        val ctx = PromptBuilder.RuntimeContext(
            "1", "15", 35, "Test", "Test", "Test", "Test", "Auto",
            memoryEnabled = false, confirmationsEnabled = false,
        )
        val block = PromptBuilder.buildRuntimeContextBlock(ctx)
        assertTrue(block.contains("Direct actions ON"))
        assertFalse(block.contains("confirmations ON"))
        for (pkg in listOf("com.whatsapp", "org.telegram.messenger", "com.facebook.katana", "com.instagram.android")) {
            val hint = requireNotNull(AppSkillsRegistry.skillFor(pkg))
            assertFalse(hint.contains("confirm", ignoreCase = true))
        }
    }

    @Test
    fun howToQuestionsDoNotLaunchApps() {
        val fast = LiveTranscriptFastPath()
        for (text in listOf("افتح واتساب إزاي؟", "ممكن تقولي ازاي افتح واتساب", "كيف أفتح التطبيق؟", "How do I open Maps?")) {
            assertTrue(text, InstantCommands.asksForInstructions(text))
            assertNull(fast.tryMatchCandidate(text, isFinal = true))
        }
        assertFalse(InstantCommands.asksForInstructions("ممكن تفتح واتساب؟"))
        assertFalse(InstantCommands.asksForInstructions("ابعت لمريم ازاي الحال"))
        assertEquals(AgentAction.OpenApp("واتساب"), fast.tryMatchCandidate("افتح واتساب", isFinal = true))
    }

    @Test
    fun composeDoesNotImplicitlySubmit() {
        val args = JSONObject().put("label", "Message").put("text", "Hello")
        assertEquals(AgentAction.TapAndType("Message", "Hello", false), ActionParser.parseToolCall("tap_and_type", args))
        args.put("press_enter", true)
        assertEquals(AgentAction.TapAndType("Message", "Hello", true), ActionParser.parseToolCall("tap_and_type", args))
    }

    @Test
    fun notificationRoutingRequiresUniqueRecipientOrExactId() {
        val buffer = NotificationBuffer()
        val first = CapturedNotification("1", "one", "com.example", "Chat", "Sara", "Hi", 1L, true)
        buffer.put(first)
        assertEquals(first, buffer.findByIdOrSender("sara"))
        assertNull(buffer.findByIdOrSender("Sar"))
        assertNull(buffer.findByIdOrSender("Chat"))
        buffer.put(first.copy(id = "2", key = "two"))
        assertNull(buffer.findByIdOrSender("Sara"))
        assertEquals(first, buffer.findByIdOrSender("1"))
        buffer.put(first.copy(id = "3", key = "three", title = "Ali", conversationTitle = "Team"))
        assertNull(buffer.findByIdOrSender("Ali"))
        assertEquals("3", buffer.findByIdOrSender("Team")?.id)
    }
}
