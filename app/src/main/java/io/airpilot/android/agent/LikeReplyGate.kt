// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

/**
 * A native Live audio chunk may arrive before its transcript. For explicit Like requests
 * only, withhold speech until Android verifies the control. Never replay guessed audio.
 */
internal class LikeReplyGate {
    private var generation = 0L
    @Volatile var pending = false
        private set
    private var arabic = false
    private val transcript = StringBuilder()

    @Synchronized fun observe(text: String) {
        if (!pending && PostReaction.requested(text)) {
            pending = true
            arabic = text.any { it in 'ء'..'ي' }
        }
    }

    @Synchronized fun ticket(): Long = generation

    @Synchronized fun verified(ticket: Long) {
        if (ticket == generation) reset()
    }

    @Synchronized fun hold(text: String): Boolean {
        if (!pending) return false
        if (transcript.length < 280) transcript.append(text.take(280 - transcript.length))
        return true
    }

    @Synchronized fun endTurn(): String? {
        if (!pending) return null
        val words = transcript.toString().trim()
        val response = when {
            words.startsWith("تقصد") || words.startsWith("Which ", ignoreCase = true) -> words
            arabic -> "مش قادر أتأكد إن اللايك اتعمل"
            else -> "I couldn't verify the Like."
        }
        reset()
        return response
    }

    @Synchronized fun reset() {
        generation++
        pending = false
        transcript.clear()
    }
}
