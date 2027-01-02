// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import org.json.JSONObject

/** Keep shortcuts scoped to one user turn. An inspection must neither execute nor
 * consume a pending navigation request. A model action takes precedence over fallback. */
internal class LiveRequest {
    private var generation = 0L
    private var capture: JSONObject? = null
    private var fallback: String? = null
    private var acted = false

    @Synchronized fun ticket() = generation

    @Synchronized fun reset() {
        generation++
        capture = null
        fallback = null
        acted = false
    }

    @Synchronized fun remember(ticket: Long, text: String) {
        if (ticket == generation && !acted && text.isNotBlank()) fallback = text
    }

    @Synchronized fun takeFallback(ticket: Long): String? {
        if (ticket != generation || acted) return null
        return fallback.also { fallback = null }
    }

    @Synchronized fun cacheCapture(ticket: Long, response: JSONObject) {
        if (ticket == generation && response.optString("action") in CaptureCommands.kinds) capture = response
    }

    @Synchronized fun onTool(ticket: Long, name: String): JSONObject? {
        if (ticket != generation) return null
        if (name !in setOf("inspect_screen", "wait", "show_answer", "say", "done")) {
            acted = true
            fallback = null
        }
        return capture?.takeIf { name == it.optString("action") }
    }
}
