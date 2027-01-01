// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement

// Element IDs are positions in a freshly sorted list. The same ID and label can
// belong to a different post after a scroll, so compare surrounding content too.
internal data class LiveScreen(val app: String, val window: Int, val elements: List<UiElement>) {
    fun allows(
        action: AgentAction,
        previous: LiveScreen?,
        queuedBehindChange: Boolean,
        hasCurrentImage: Boolean,
    ): Boolean {
        if (!action.needsLiveTarget()) return true
        if (window < 0 || queuedBehindChange || (previous != null && previous != this)) return false
        return when (action) {
            is AgentAction.TapElement -> previous != null && elements.take(30).any { it.id == action.elementId }
            is AgentAction.TapPoint -> previous != null && hasCurrentImage
            is AgentAction.TypeText -> elements.any { it.editable && it.focused }
            is AgentAction.FindAndTap -> !ambiguous(action.label)
            is AgentAction.TapAndType -> !ambiguous(action.label)
            else -> true
        }
    }

    private fun ambiguous(query: String): Boolean {
        val best = AppLauncher.findBestElement(query, elements) ?: return false
        val label = AppLauncher.normalizeText(best.label)
        return elements.any {
            it.id != best.id && AppLauncher.normalizeText(it.label) == label &&
                (it.clickable || it.editable || !best.clickable && !best.editable)
        }
    }
}

internal fun AgentAction.needsLiveTarget(): Boolean = when (this) {
    is AgentAction.FindAndTap, is AgentAction.TapAndType, is AgentAction.TapPoint,
    is AgentAction.TapElement, is AgentAction.TypeText, is AgentAction.ScrollToText -> true
    is AgentAction.RunSteps -> steps.any { it.needsLiveTarget() }
    else -> false
}
