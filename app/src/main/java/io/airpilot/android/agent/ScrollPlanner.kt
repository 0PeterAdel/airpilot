// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement
import kotlin.math.roundToInt

internal object ScrollPlanner {
    private val cards = setOf("timeline_post", "feed_item", "feed_post", "post_container", "tweet", "post_header", "feed_header")

    fun plan(
        direction: String,
        distance: String = "normal",
        percent: Int = 0,
        count: Int = 1,
        interval: Int = 0,
        anchorId: Int? = null,
    ): AgentAction.Swipe {
        val reveal = direction == "down" && distance == "reveal" && percent <= 0
        val amount = when {
            reveal -> 16
            percent > 0 -> percent.coerceIn(5, 74)
            distance == "small" -> 11
            distance == "large" -> 60
            else -> 22
        }
        val adaptive = percent <= 0 && distance in setOf("auto", "next_post")
        val start = 500.0 + amount * 5
        val end = 500.0 - amount * 5
        val gesture = when (direction) {
            "up" -> AgentAction.Swipe(840.0, end, 840.0, start)
            "left" -> AgentAction.Swipe(start, 720.0, end, 720.0)
            "right" -> AgentAction.Swipe(end, 720.0, start, 720.0)
            else -> AgentAction.Swipe(840.0, start, 840.0, end)
        }
        return gesture.copy(
            durationMs = (110L + amount * 7L).coerceIn(170L, 490L),
            count = if (reveal) 1 else count.coerceIn(1, 10), measured = true,
            adaptive = adaptive, nextPost = adaptive && distance == "next_post",
            intervalSeconds = if (!reveal && interval > 0) interval.coerceIn(2, 60) else 0,
            reveal = reveal, anchorId = anchorId.takeIf { reveal },
        )
    }

    fun resolve(move: AgentAction.Swipe, elements: List<UiElement>, width: Int, height: Int): AgentAction.Swipe {
        if (!move.measured || move.fromY == move.toY || width <= 0 || height <= 0) return move
        val chosen = if (move.reveal) {
            // Keep the heading below the toolbar when possible. With a clipped
            // heading or an image-only card, preserve substantial visual overlap.
            val anchor = elements.find { it.id == move.anchorId && !it.scrollable }
            val step = anchor?.let { (100.0 * it.top / height - 18).roundToInt().coerceIn(8, 24) } ?: 16
            plan("down", percent = step)
        } else if (move.adaptive && move.fromY > move.toY) {
            // Align the next visible card beneath the toolbar, excluding a clipped current card.
            val next = elements.filter {
                (it.resource in cards || it.label.lowercase() in cards) && it.right - it.left >= width * 0.55
            }.map { it.top * 100.0 / height }.filter { it in 24.0..94.0 }.minOrNull()
            val amount = next?.let { (it - 15).roundToInt() } ?: if (move.nextPost) 34 else 22
            plan("down", percent = amount)
        } else move
        // Prefer the right margin, avoiding a floating button or editor at the touch origin.
        val y = chosen.fromY * height / 1000.0
        val x = listOf(840.0, 160.0, 760.0, 240.0).firstOrNull { lane ->
            val px = lane * width / 1000.0
            elements.none { el ->
                (el.editable || el.clickable && el.right - el.left < width * 0.4) &&
                    px in el.left.toDouble()..el.right.toDouble() && y in el.top.toDouble()..el.bottom.toDouble()
            }
        } ?: 840.0
        return chosen.copy(fromX = x, toX = x)
    }

    fun periodicRequest(text: String): Boolean {
        val lower = text.lowercase()
        return !InstantCommands.asksForInstructions(text) &&
            Regex("""(?:scroll|next post|اسكرول|سكرول|مرر|انزل|بوست|قلب)""").containsMatchIn(lower) &&
            Regex("""(?:every |auto.?scroll|periodically|كل |تلقائي|باستمرار)""").containsMatchIn(lower)
    }
}
