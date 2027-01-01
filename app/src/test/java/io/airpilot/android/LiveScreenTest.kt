// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.accessibility.UiElement
import io.airpilot.android.agent.ActionParser
import io.airpilot.android.agent.AgentAction
import io.airpilot.android.agent.AgentPlan
import io.airpilot.android.agent.InstantCommands
import io.airpilot.android.agent.LiveTranscriptFastPath
import io.airpilot.android.agent.PromptBuilder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import io.airpilot.android.agent.LiveScreen
import io.airpilot.android.agent.needsLiveTarget
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveScreenTest {
    private val button = UiElement(
        2, "button", "Comment", 100, 200, 80, 180, 120, 220,
        clickable = true, editable = false, scrollable = false, focused = false,
    )
    private val post = button.copy(id = 1, label = "First post", centerY = 50, clickable = false)
    private val screen = LiveScreen("example.feed", 7, listOf(post, button))
    private val tap = AgentAction.TapElement(2)

    @Test
    fun screenReferencesDoNotLaunchAppsOrSearchForLiteralPronouns() {
        for (task in listOf("افتح ده", "افتح البوست ده", "افتح اللي قدامي", "open this", "open the first photo", "search for that")) {
            assertTrue(task, InstantCommands.refersToScreen(task))
            assertNull(task, InstantCommands.match(task))
            assertNull(task, LiveTranscriptFastPath().tryMatchCandidate(task, isFinal = false))
        }
        assertNull(LiveTranscriptFastPath().tryMatchCandidate("open the", isFinal = false))
        assertEquals(listOf(AgentAction.OpenApp("Maps")), InstantCommands.match("open Maps"))
    }

    @Test
    fun inspectReadsWithoutTouchingAndExposesOnlyReturnedIds() {
        assertEquals(AgentAction.Wait(0L), ActionParser.parseToolCall("inspect_screen", JSONObject()))
        val tools = ActionParser.liveToolDeclarations()
        assertTrue((0 until tools.length()).any { tools.getJSONObject(it).getString("name") == "inspect_screen" })
        val list = screen.copy(elements = (1..44).map { button.copy(id = it) })
        val last = AgentAction.TapElement(44)
        assertFalse(list.allows(last, list, false, false))
        assertTrue(list.allows(last, list, false, false, expandedTable = true))
        assertFalse(list.allows(last, list, true, false, expandedTable = true))
        assertFalse(list.changedSince(null))
        assertFalse(list.changedSince(list))
        assertTrue(list.changedSince(screen))
    }

    @Test
    fun responseCannotPrecedeOrCoexistWithAnUnverifiedAction() {
        val done = AgentAction.Done("Done")
        val say = AgentAction.Say("بعتها")
        val card = AgentAction.ShowAnswer("Status", "Sent")
        val plan = AgentPlan(actions = listOf(say, tap, card, done))
        assertEquals(listOf(tap), plan.beforeNextObservation())
        assertEquals(listOf(done), AgentPlan(actions = listOf(done)).beforeNextObservation())
        assertTrue(InstantCommands.requestsOperation("ابعت لمريم"))
        assertFalse(InstantCommands.requestsOperation("إزاي أفتح واتساب؟"))
        for (reply in listOf(done, say, card)) assertTrue(InstantCommands.claimsCompletion(reply))
        assertFalse(InstantCommands.claimsCompletion(AgentAction.Done("مش متأكد من النتيجة")))
        for (prompt in listOf(PromptBuilder.GEMINI_LIVE_SYSTEM_PROMPT, PromptBuilder.SMART_VISION_SYSTEM_PROMPT)) {
            assertTrue(prompt.contains("Read the current screen FIRST"))
            assertTrue(prompt.contains("Remain silent until"))
        }
    }

    @Test
    fun changedPostCannotReuseIdenticalButtonIdOrLabel() {
        val changed = screen.copy(elements = listOf(post.copy(label = "Second post"), button))
        assertFalse(changed.allows(tap, screen, false, true))
        assertFalse(changed.allows(AgentAction.FindAndTap("Comment"), screen, false, true))
        assertFalse(changed.allows(AgentAction.TapAndType("Comment", "draft"), screen, false, true))
        assertTrue(changed.allows(tap, changed, false, true))
    }

    @Test
    fun changedWindowMovedButtonAndQueuedTapsNeedNewTargets() {
        assertFalse(screen.copy(window = 8).allows(tap, screen, false, true))
        assertFalse(screen.copy(app = "other").allows(tap, screen, false, true))
        assertFalse(screen.copy(elements = listOf(post, button.copy(centerY = 400))).allows(tap, screen, false, true))
        assertFalse(screen.allows(tap, screen, true, true))
        assertFalse(screen.allows(tap, null, false, true))
        assertTrue(AgentAction.RunSteps(listOf(AgentAction.OpenApp("Feed"), tap)).needsLiveTarget())
        assertFalse(AgentAction.OpenApp("Feed").needsLiveTarget())
    }

    @Test
    fun ambiguousLabelNeedsAnExplicitCurrentId() {
        val feed = screen.copy(elements = screen.elements + button.copy(id = 3, centerY = 500))
        assertFalse(feed.allows(AgentAction.FindAndTap("Comment"), feed, false, true))
        assertTrue(feed.allows(tap, feed, false, false))
        assertTrue(screen.allows(AgentAction.FindAndTap("Comment"), screen, false, false))
    }

    @Test
    fun coordinateRequiresAnImageAndTypingRequiresFocus() {
        val point = AgentAction.TapPoint(120.0, 100.0)
        assertFalse(screen.allows(point, screen, false, false))
        assertTrue(screen.allows(point, screen, false, true))
        val type = AgentAction.TypeText("draft")
        assertFalse(screen.allows(type, screen, false, true))
        val focused = screen.copy(elements = listOf(button.copy(editable = true, focused = true)))
        assertTrue(focused.allows(type, focused, false, false))
        assertFalse(focused.allows(type, screen, false, true))
    }
}
