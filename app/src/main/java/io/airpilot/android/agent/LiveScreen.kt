// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement

// Element IDs are positions in a freshly sorted list. The same ID and label can
// belong to a different post after a scroll, so compare surrounding content too.
internal data class LiveScreen(val app: String, val window: Int, val elements: List<UiElement>) {
    fun visibleTable(expanded: Boolean) = if (expanded) elements else elements.take(30)

    fun changedSince(before: LiveScreen?): Boolean =
        before != null && before.window >= 0 && window >= 0 && before != this

    fun uniqueLabel(query: String): UiElement? {
        val label = AppLauncher.normalizeText(query)
        if (label.isEmpty()) return null
        return elements.singleOrNull { AppLauncher.normalizeText(it.label) == label }
    }

    // If a row moved between the model observation and the tap, follow its
    // explicit name instead of applying the old positional ID to its replacement.
    fun resolve(action: AgentAction, requested: String?, previous: LiveScreen? = null): AgentAction {
        if (window < 0 || requested == null) return action
        val label = when (action) {
            is AgentAction.OpenApp -> action.query
            is AgentAction.TapElement -> {
                if (previous == null || previous.app != app || previous.window != window) return action
                previous.elements.find { it.id == action.elementId }?.label ?: return action
            }
            else -> return action
        }
        if (AppLauncher.normalizeText(label) != AppLauncher.normalizeText(requested)) return action
        val row = uniqueLabel(requested) ?: return action
        if (row.editable || row.scrollable || row.checked != null) return action
        return AgentAction.TapElement(row.id, (action as? AgentAction.TapElement)?.longPress == true)
    }

    // Include the nearest text above an icon (e.g. card title) and other text in
    // its own row. Ignore list-wide containers and positional IDs.
    private fun context(target: UiElement): List<String> {
        val labels = elements.filter { it.id != target.id && it.label.isNotBlank() &&
            it.label != it.resource && !it.scrollable && !it.editable }
        val row = labels.filter { it.centerY in target.top..target.bottom }
        val above = labels.filter { it.centerY < target.top }.maxByOrNull { it.centerY }
        return (row + listOfNotNull(above)).map { it.label }
    }

    fun sameControl(target: UiElement, next: LiveScreen): Boolean {
        if (window < 0 || window != next.window || app != next.app) return false
        val candidate = next.elements.singleOrNull {
            it.role == target.role && it.resource == target.resource &&
                it.centerX == target.centerX && it.centerY == target.centerY
        } ?: return false
        return (candidate.label == target.label || target.resource.isNotBlank()) &&
            context(target) == next.context(candidate)
    }
}

internal fun AgentAction.needsLiveTarget(): Boolean = when (this) {
    is AgentAction.FindAndTap, is AgentAction.TapAndType, is AgentAction.TapPoint,
    is AgentAction.TapElement, is AgentAction.TypeText, is AgentAction.ScrollToText -> true
    is AgentAction.RunSteps -> steps.any { it.needsLiveTarget() }
    else -> false
}
