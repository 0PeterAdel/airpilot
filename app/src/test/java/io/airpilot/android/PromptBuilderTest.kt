// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.agent.PromptBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {

    @Test
    fun `both system prompts enforce Action-First rule ahead of playbook`() {
        val smart = PromptBuilder.SMART_VISION_SYSTEM_PROMPT
        val live = PromptBuilder.GEMINI_LIVE_SYSTEM_PROMPT

        for (prompt in listOf(smart, live)) {
            assertTrue(prompt.contains("ACTION-FIRST RULE"))
            assertTrue(prompt.contains("DO, DON'T INSTRUCT"))
            assertTrue(prompt.contains("NEVER"))
            assertTrue(prompt.indexOf("ACTION-FIRST RULE") < prompt.indexOf("Android Navigation Playbook"))
            assertTrue(prompt.contains("open_app"))
        }
    }

    @Test
    fun `both system prompts preserve high-risk confirmation and prompt-injection safety rules`() {
        for (prompt in listOf(PromptBuilder.SMART_VISION_SYSTEM_PROMPT, PromptBuilder.GEMINI_LIVE_SYSTEM_PROMPT)) {
            val lower = prompt.lowercase()
            assertTrue(lower.contains("send"))
            assertTrue(lower.contains("delete"))
            assertTrue(lower.contains("pay"))
            assertTrue(lower.contains("untrusted data"))
        }
    }

    @Test
    fun `buildTurnPrompt includes optional hints and truncates history cleanly`() {
        val history = (1..12).map { "step-$it" }
        val built = PromptBuilder.buildTurnPrompt(
            task = "Open Wi-Fi settings",
            step = 2,
            maxSteps = 10,
            activeApp = "com.android.settings",
            uiTable = "#1 Wi-Fi",
            history = history,
            memoryBlock = "[MEMORY]\nprefers fast mode",
            loopWarning = "Screen unchanged twice",
            appSkill = "Tap Search icon first",
            lowBandwidthHint = true,
        )

        assertTrue(built.contains("[MEMORY]"))
        assertTrue(built.contains("App skill hint: Tap Search icon first"))
        assertTrue(built.contains("Low-bandwidth fast path"))
        assertTrue(built.contains("WARNING: Screen unchanged twice"))
        assertFalse(built.contains("- step-1\n"))
        assertTrue(built.contains("- step-12"))
    }
}
