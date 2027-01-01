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
import io.airpilot.android.agent.PostReaction
import io.airpilot.android.agent.LikeReplyGate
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
    fun spokenLikeSuccessRequiresEvidenceFromTheCurrentTurn() {
        val gate = LikeReplyGate()
        gate.observe("I would like to open Maps")
        assertFalse(gate.pending)
        gate.observe("اعمل لايك للبوست ده")
        val old = gate.ticket()
        assertTrue(gate.pending)
        assertTrue(gate.hold("عملت اللايك"))
        assertEquals("مش قادر أتأكد إن اللايك اتعمل", gate.endTurn())
        gate.observe("like this post")
        gate.verified(old)
        assertTrue(gate.pending)
        gate.verified(gate.ticket())
        assertFalse(gate.hold("Liked"))
        assertNull(gate.endTurn())
        gate.observe("اعمل لايك")
        gate.reset()
        assertFalse(gate.pending)
    }

    @Test
    fun likesRequireAnActiveControlOnTheSamePost() {
        val like = button.copy(label = "Like", checked = false)
        val before = screen.copy(elements = listOf(post, like))
        fun matches(control: UiElement) = PostReaction.verified(before, like, before.copy(elements = listOf(post, control)))
        assertTrue(matches(like.copy(selected = true)))
        assertTrue(matches(like.copy(checked = true)))
        assertTrue(matches(like.copy(label = "Unlike", id = 22)))
        assertTrue(matches(like.copy(label = "إلغاء الإعجاب")))
        assertFalse(matches(like))
        val missing = before.copy(elements = listOf(like))
        assertFalse(PostReaction.verified(missing, like, missing.copy(elements = listOf(like.copy(selected = true)))))
        assertFalse(matches(like.copy(label = "12 likes")))
        assertFalse(matches(like.copy(label = "Unlike", centerY = 870)))
        assertFalse(PostReaction.verified(before, like, before.copy(elements = listOf(post.copy(label = "Other"), like.copy(selected = true)))))
        assertFalse(PostReaction.verified(before, like, before.copy(window = 23, elements = listOf(post, like.copy(selected = true)))))
    }

    @Test
    fun longPressAcceptsLabelIdAndCoordinatesWithoutChangingNormalTaps() {
        val id = JSONObject().put("element_id", 2)
        assertEquals(AgentAction.TapElement(2, likePost = true), ActionParser.parseToolCall("like_post", id))
        assertEquals(tap, ActionParser.parseToolCall("tap_element", id))
        assertEquals(AgentAction.TapElement(2, longPress = true), ActionParser.parseToolCall("long_press", id))
        assertEquals(AgentAction.FindAndTap("Photo", true), ActionParser.parseToolCall("long_press", JSONObject().put("label", "Photo")))
        assertEquals(AgentAction.TapPoint(20.0, 80.0, true), ActionParser.parseToolCall("long_press", JSONObject().put("x", 20).put("y", 80)))
        assertNull(ActionParser.parseToolCall("long_press", JSONObject()))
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
