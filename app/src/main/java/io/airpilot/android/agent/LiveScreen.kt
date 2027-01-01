// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement

// Element IDs are positions in a freshly sorted list. The same ID and label can
// belong to a different post after a scroll, so compare surrounding content too.
internal data class LiveScreen(val app: String, val window: Int, val elements: List<UiElement>) {
    // Only IDs actually delivered in the last tool response can be used for taps.
    fun visibleTable(expanded: Boolean) = if (expanded) elements else elements.take(30)

    fun changedSince(before: LiveScreen?): Boolean =
        before != null && before.window >= 0 && window >= 0 && before != this

    fun allows(
        action: AgentAction,
        previous: LiveScreen?,
        queuedBehindChange: Boolean,
        hasCurrentImage: Boolean,
        expandedTable: Boolean = false,
    ): Boolean {
        if (!action.needsLiveTarget()) return true
        if (window < 0 || queuedBehindChange || (previous != null && previous != this)) return false
        return when (action) {
            is AgentAction.TapElement -> previous != null && visibleTable(expandedTable).any { it.id == action.elementId }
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
