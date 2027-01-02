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
import io.airpilot.android.agent.ActionEvidence
import io.airpilot.android.agent.TapHistory
import io.airpilot.android.agent.LiveActionFeedback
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
        assertFalse((0 until tools.length()).any { tools.getJSONObject(it).getString("name") == "like_post" })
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
    fun stableRowSurvivesAnUnrelatedUpdateButNotAChangedTarget() {
        val label = button.copy(id = 3, label = "Project Notes", clickable = false)
        val clock = button.copy(id = 4, label = "4:23", top = 700, centerY = 710, bottom = 720)
        val old = screen.copy(elements = listOf(post, label, clock))
        val fresh = old.copy(elements = listOf(post, label, clock.copy(label = "4:24")))
        val request = AgentAction.FindAndTap("Project Notes")
        assertTrue(fresh.allows(request, old, false, false))
        assertTrue(fresh.allows(AgentAction.TapElement(3), old, false, false))
        assertFalse(fresh.allows(AgentAction.TapPoint(40.0, 80.0), old, false, true))
        assertFalse(fresh.copy(window = 3).allows(request, old, false, false))
        assertFalse(fresh.copy(elements = listOf(post, label.copy(label = "Other"))).allows(request, old, false, false))
        assertNull(fresh.copy(elements = listOf(label, label.copy(id = 8))).uniqueLabel("Project Notes"))
        assertEquals("Project Notes", ActionEvidence.namedDestination("ادخل على Project Notes"))
        assertEquals("Project Notes", ActionEvidence.namedDestination("open chat Project Notes"))
        assertNull(ActionEvidence.namedDestination("ادخل على اللي قدامي"))
        assertNull(ActionEvidence.namedDestination("ازاي ادخل على Project Notes"))
        assertNull(ActionEvidence.namedDestination("send go to Project Notes"))
        val title = label.copy(centerY = 30, top = 20, bottom = 40)
        assertTrue(ActionEvidence.observed(request, fresh, fresh.copy(elements = listOf(title))))
        assertFalse(ActionEvidence.observed(request, old, fresh))
    }

    @Test
    fun aDispatchedActionOrAnUnrelatedChangeCannotProveSuccess() {
        val control = button.copy(label = "Subscribe", checked = false)
        val old = screen.copy(elements = listOf(post, control))
        val selected = control.copy(checked = true, id = 8)
        val changed = old.copy(elements = listOf(post, selected))
        assertTrue(ActionEvidence.observed(tap, old, changed))
        assertFalse(ActionEvidence.observed(tap, old, old))
        assertFalse(ActionEvidence.observed(tap, old, changed.copy(elements = listOf(post.copy(label = "Another"), selected))))
        assertFalse(ActionEvidence.observed(tap, old, changed.copy(window = 9)))
        assertFalse(ActionEvidence.observed(tap, old, changed.copy(app = "other")))
        assertFalse(ActionEvidence.observed(tap, old, changed.copy(elements = listOf(post, selected.copy(centerX = 88)))))
        assertTrue(ActionEvidence.observed(AgentAction.OpenApp("WhatsApp"), old, changed.copy(app = "com.whatsapp")))
        assertFalse(ActionEvidence.observed(AgentAction.OpenApp("WhatsApp"), old, changed.copy(app = "other")))
    }

    @Test
    fun repeatedTapsAreBlockedAcrossTargetingMethodsWithinARequest() {
        val history = TapHistory()
        history.record(screen, 100, 200, false, button)
        assertTrue(history.repeated(screen, 112, 213, false))
        assertFalse(history.repeated(screen, 100, 200, true))
        assertFalse(history.repeated(screen.copy(window = 20), 100, 200, false))
        history.clear()
        assertFalse(history.repeated(screen, 100, 200, false))
    }

    @Test
    fun speechWaitsForEvidenceAndCannotLeakAcrossRequests() {
        val feedback = LiveActionFeedback()
        feedback.observe("ازاي افتح التطبيق")
        assertFalse(feedback.pending())
        feedback.observe("ادخل على Project Notes")
        val old = feedback.begin()
        assertTrue(feedback.hold("تمام فتحتها"))
        assertNull(feedback.endTurn())
        val attempt = JSONObject().put("ok", true).put("attempted", true)
        assertEquals("ماقدرتش أتأكد من نتيجة الطلب", feedback.finish(old, attempt))
        feedback.reset()
        feedback.observe("اضغط على الزر")
        val verified = attempt.put("effect_observed", true)
        feedback.finish(old, verified)
        assertTrue(feedback.pending())
        feedback.finish(feedback.begin(), verified)
        assertFalse(feedback.hold("Done"))
        assertNull(feedback.endTurn())
        feedback.reset()
        feedback.observe("open Maps and send my location")
        feedback.finish(feedback.begin(), verified.put("action", "open_app"))
        assertTrue(feedback.pending())
    }

    @Test
    fun captureIsOnlyReusedWithinItsOwnRequest() {
        val feedback = LiveActionFeedback()
        feedback.observe("خد screenshot")
        assertTrue(feedback.pending())
        val ticket = feedback.begin()
        assertNull(feedback.endTurn())
        val result = JSONObject().put("effect_observed", true)
        feedback.cache(ticket, result)
        assertEquals(result, feedback.cached(ticket))
        assertNull(feedback.finish(ticket, result))
        feedback.reset()
        assertNull(feedback.cached(ticket))
        assertNull(feedback.cached(feedback.ticket()))
    }

    @Test
    fun longPressAcceptsLabelIdAndCoordinatesWithoutChangingNormalTaps() {
        val id = JSONObject().put("element_id", 2)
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
