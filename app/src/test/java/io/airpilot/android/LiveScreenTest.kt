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
import io.airpilot.android.agent.LiveRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import io.airpilot.android.agent.LiveScreen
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
    fun denseHeaderDoesNotHideAnArabicCaptionOrRenumberItsControl() {
        val caption = post.copy(id = 41, label = "افتتاح معرض الكتاب")
        val footer = button.copy(id = 60, checked = false)
        val rows = (1..60).map { button.copy(id = it, label = "") }.toMutableList()
        rows[40] = caption
        rows[59] = footer
        val feed = screen.copy(elements = rows)
        val compact = feed.visibleTable(false)
        assertEquals(30, compact.size)
        assertTrue(caption in compact && footer in compact)
        assertEquals(rows, feed.visibleTable(true))
    }

    @Test
    fun revealTracksTheSameCaptionAcrossIdChangesWithoutGuessingDuplicates() {
        val move = AgentAction.Swipe.scroll("down").copy(reveal = true, anchorId = 1)
        val moved = post.copy(id = 17, top = 12)
        val next = screen.copy(elements = listOf(button.copy(id = 1), moved))
        assertEquals(17, (next.resolve(move, null, screen) as AgentAction.Swipe).anchorId)
        assertEquals(moved, next.continuedAnchor(screen, 1))
        assertNull(next.copy(app = "different").continuedAnchor(screen, 1))
        assertNull(next.copy(window = 8).continuedAnchor(screen, 1))
        assertNull(next.copy(elements = listOf(moved, post)).continuedAnchor(screen, 1))
        assertNull(next.copy(elements = listOf(button)).continuedAnchor(screen, 1))
    }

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
        assertEquals(30, list.visibleTable(false).size)
        assertEquals(44, list.visibleTable(true).last().id)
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
        assertEquals(label, ActionEvidence.target(request, fresh))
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
    fun visibleTitlesAndOrdinalsAreNotAppLaunches() {
        val row = button.copy(label = "Project notes")
        val view = screen.copy(elements = listOf(post, row))
        for (text in listOf("افتحلي الـProject Notes", "افتح Project Notes", "open Project Notes",
            "افتحلي Project Notes اللي هي تاني شات", "ادخل على Project Notes")) {
            assertNull(text, InstantCommands.match(text))
            val label = requireNotNull(ActionEvidence.namedDestination(text)) { text }
            assertEquals(row, view.uniqueLabel(label))
            assertEquals(tap, view.resolve(AgentAction.OpenApp("Project Notes"), label))
            assertEquals(AgentAction.OpenApp("Maps"), view.resolve(AgentAction.OpenApp("Maps"), label))
        }
        for (text in listOf("افتح تاني شات", "افتح الشات اللي قدامك", "open the second chat")) {
            assertNull(text, LiveTranscriptFastPath().tryMatchCandidate(text, true))
            assertNull(text, ActionEvidence.namedDestination(text))
        }
        assertEquals(listOf(AgentAction.OpenApp("WhatsApp")), InstantCommands.match("open WhatsApp"))
    }

    @Test
    fun aMovedNamedRowIsRetargetedWithoutRejectingTheTap() {
        val row = button.copy(label = "\u200eProject Notes\u200f")
        val before = screen.copy(elements = listOf(post, row))
        val after = screen.copy(elements = listOf(post, button, row.copy(id = 3, centerY = 470)))
        assertEquals(AgentAction.TapElement(3), after.resolve(tap, "Project Notes", before))
        assertEquals(AgentAction.TapElement(3, true), after.resolve(tap.copy(longPress = true), "Project Notes", before))
        assertEquals(tap, after.resolve(tap, null, before))
        val point = AgentAction.TapPoint(320.0, 410.0)
        assertEquals(point, after.resolve(point, null))
        assertEquals(point, after.resolve(point, null, before))
        assertEquals(tap, after.resolve(tap, null))
    }

    @Test
    fun modelToolsTakePrecedenceAndCanRetry() {
        val request = LiveRequest()
        val ticket = request.ticket()
        request.remember(ticket, "open Project Notes")
        assertNull(request.onTool(ticket, "inspect_screen"))
        assertNull(request.onTool(ticket, "find_and_tap"))
        assertNull(request.onTool(ticket, "find_and_tap"))
        assertNull(request.takeFallback(ticket))
        request.reset()
        val next = request.ticket()
        request.remember(next, "open Project Notes")
        assertNull(request.onTool(next, "inspect_screen"))
        assertNull(request.takeFallback(ticket))
        assertEquals("open Project Notes", request.takeFallback(next))
        assertNull(request.takeFallback(next))
    }

    @Test
    fun captureEchoDoesNotReplaceAnUnrelatedAction() {
        val request = LiveRequest()
        val ticket = request.ticket()
        val result = JSONObject().put("action", "take_screenshot")
        request.cacheCapture(ticket, result)
        assertNull(request.onTool(ticket, "tap_element"))
        assertNull(request.onTool(ticket, "start_screen_recording"))
        assertEquals(result, request.onTool(ticket, "take_screenshot"))
        request.reset()
        assertNull(request.onTool(request.ticket(), "take_screenshot"))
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
}
