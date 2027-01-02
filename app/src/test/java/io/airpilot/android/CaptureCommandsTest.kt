// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.agent.ActionParser
import io.airpilot.android.agent.AgentAction
import io.airpilot.android.agent.CaptureCommands
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureCommandsTest {
    @Test
    fun onlyDirectCaptureRequestsMatch() {
        for (text in listOf("خد سكرين شوت", "خد screenshot", "اعمل لي screen shot.", "خدلي سكرينشوت", "ممكن تاخد سكرينشوت؟", "take a screenshot", "التقط لقطة للشاشة")) {
            assertEquals(text, CaptureCommands.SCREENSHOT, CaptureCommands.match(text))
        }
        for (text in listOf("ابدأ تسجيل الشاشة", "اعمل screen record", "ممكن تعمل لي سكرين ريكورد؟", "screen record", "فعل سكرين ريكورد", "سجّل الشاشة", "Start screen recording")) {
            assertEquals(text, CaptureCommands.START, CaptureCommands.match(text))
        }
        for (text in listOf("stop recording", "وقف screen record", "وقف التسجيل", "أوقف تسجيل الشاشة")) {
            assertEquals(text, CaptureCommands.STOP, CaptureCommands.match(text))
        }
        for (text in listOf("how do I record my screen?", "do not take a screenshot", "متسجلش الشاشة",
            "ابعت لمريم سجل الشاشة", "show a screenshot", "خد screenshot وابعتها", "ازاي اعمل screen record", "مش عايزك تسجل الشاشة", "inspect_screen", "اقرأ اللي على الشاشة")) {
            assertNull(text, CaptureCommands.match(text))
        }
    }

    @Test
    fun liveToolsAreDistinctFromScreenInspection() {
        val tools = ActionParser.liveToolDeclarations()
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
        for (kind in CaptureCommands.kinds) {
            assertEquals(AgentAction.DeviceShortcut(kind), ActionParser.parseToolCall(kind, JSONObject()))
            assertTrue(kind in names)
        }
        assertTrue("long_press" in names)
        assertEquals(AgentAction.Wait(0L), ActionParser.parseToolCall("inspect_screen", JSONObject()))
    }
}
