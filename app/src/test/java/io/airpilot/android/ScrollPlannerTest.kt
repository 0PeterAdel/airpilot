// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.accessibility.UiElement
import io.airpilot.android.agent.ActionParser
import io.airpilot.android.agent.AgentAction
import io.airpilot.android.agent.InstantCommands
import io.airpilot.android.agent.ScrollPlanner
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollPlannerTest {
    private val card = UiElement(1, "View", "Post", 500, 800, 0, 650, 1000, 950,
        true, false, false, false, resource = "timeline_post")

    @Test
    fun revealPreservesTheCurrentCardEvenWithAnotherHeaderOnScreen() {
        val move = ActionParser.parseToolCall("scroll", JSONObject()
            .put("distance", "reveal").put("direction", "down").put("anchor_id", 1)
            .put("interval_seconds", 3).put("count", 4)) as AgentAction.Swipe
        assertTrue(move.reveal)
        assertEquals(1, move.count)
        assertEquals(0, move.intervalSeconds)
        val next = card.copy(id = 2, top = 860)
        for ((top, expected) in listOf(100 to 80, 340 to 160, 490 to 240, 800 to 240)) {
            val gesture = ScrollPlanner.resolve(move, listOf(card.copy(top = top), next), 1000, 1000)
            assertEquals(expected.toDouble(), gesture.fromY - gesture.toY, 0.0)
            assertTrue(gesture.fromX > 700 || gesture.fromX < 300)
        }
        val imageOnly = ScrollPlanner.resolve(move, emptyList(), 1000, 1000)
        assertEquals(160.0, imageOnly.fromY - imageOnly.toY, 0.0)
        assertFalse(ScrollPlanner.plan("down", "reveal", percent = 40).reveal)
    }

    @Test
    fun nextPostUsesVisibleCardAndAvoidsFloatingButton() {
        val request = ScrollPlanner.plan("down", "next_post")
        val button = card.copy(id = 2, resource = "", left = 780, right = 880)
        val move = ScrollPlanner.resolve(request, listOf(card.copy(top = 0), card, button), 1000, 1000)
        assertEquals(500.0, move.fromY - move.toY, 0.0)
        assertEquals(160.0, move.fromX, 0.0)
        val fallback = ScrollPlanner.resolve(request, emptyList(), 1000, 1000)
        assertEquals(340.0, fallback.fromY - fallback.toY, 0.0)
    }

    @Test
    fun oneLargeOrPercentageSwipeIsNotARepeat() {
        val large = ActionParser.parseToolCall("scroll", JSONObject().put("distance", "large")) as AgentAction.Swipe
        assertEquals(1, large.count)
        assertEquals(600.0, large.fromY - large.toY, 0.0)
        val custom = InstantCommands.match("انزل ٤٠٪")?.single() as AgentAction.Swipe
        assertEquals(400.0, custom.fromY - custom.toY, 0.0)
        assertEquals(1, custom.count)
        assertTrue(custom.fromX > 700)
        assertEquals(custom, ScrollPlanner.resolve(custom, listOf(card), 1000, 1000))
    }

    @Test
    fun periodicModeHasExplicitIntentAndBounds() {
        assertTrue(ScrollPlanner.periodicRequest("انزل للبوست اللي بعده كل شوية"))
        assertFalse(ScrollPlanner.periodicRequest("انزل شوية"))
        assertFalse(ScrollPlanner.periodicRequest("how do I scroll every 3 seconds"))
        val periodic = ActionParser.parseToolCall("scroll", JSONObject().put("interval_seconds", 1)) as AgentAction.Swipe
        assertEquals(2, periodic.intervalSeconds)
        assertEquals(10, periodic.count)
        assertEquals(0, ScrollPlanner.plan("down").intervalSeconds)
    }
}
