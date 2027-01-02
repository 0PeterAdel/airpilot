// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import org.json.JSONObject

/** The socket can emit speech before a tool, or finish a turn while Android is working. */
internal class LiveActionFeedback {
    private var generation = 0L
    private var waiting = false
    private var running = 0
    private var arabic = false
    private var directResult: JSONObject? = null
    private var ended = false
    private var request = ""
    private val transcript = StringBuilder()

    @Synchronized fun ticket() = generation
    @Synchronized fun pending() = waiting || running > 0

    @Synchronized fun reset() {
        generation++
        waiting = false
        running = 0
        ended = false
        request = ""
        directResult = null
        transcript.clear()
    }

    @Synchronized fun observe(text: String) {
        if (text.isBlank()) return
        request = text
        arabic = text.any { it in 'ء'..'ي' }
        waiting = InstantCommands.requestsOperation(text) || ActionEvidence.namedDestination(text) != null
    }

    @Synchronized fun hold(text: String): Boolean {
        if (!pending()) return false
        if (transcript.length < 250) transcript.append(text.take(250 - transcript.length))
        return true
    }

    @Synchronized fun begin(): Long {
        running++
        return generation
    }

    @Synchronized fun cached(ticket: Long): JSONObject? = if (ticket == generation) directResult else null

    @Synchronized fun cache(ticket: Long, result: JSONObject) {
        if (ticket == generation) directResult = result
    }

    @Synchronized fun finish(ticket: Long, result: JSONObject?): String? {
        if (ticket != generation) return null
        running = (running - 1).coerceAtLeast(0)
        if (result != null) {
            val observed = result.optBoolean("effect_observed")
            val openingOnly = result.optString("action") == "open_app" && InstantCommands.match(request)?.singleOrNull() !is AgentAction.OpenApp
            if (observed && !openingOnly) {
                waiting = false
                transcript.clear()
            } else if (result.optBoolean("attempted") || result.optBoolean("recheck_target")) {
                waiting = true
            }
        }
        return if (ended && running == 0) fallback() else null
    }

    @Synchronized fun endTurn(): String? {
        ended = true
        return if (running == 0) fallback() else null
    }

    private fun fallback(): String? {
        if (!waiting || directResult != null) return null
        val words = transcript.toString().trim()
        transcript.clear()
        return when {
            words.startsWith("تقصد") || words.startsWith("Which ", ignoreCase = true) -> words
            arabic -> "ماقدرتش أتأكد من نتيجة الطلب"
            else -> "I couldn't verify the result."
        }
    }
}
