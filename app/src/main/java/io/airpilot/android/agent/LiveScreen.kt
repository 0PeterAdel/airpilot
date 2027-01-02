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
        if (window < 0 || queuedBehindChange) return false
        if (previous != null && previous != this) {
            if (app != previous.app || window != previous.window) return false
            // A live clock or a preview in a different row must not invalidate a stable
            // target. Coordinates still require the entire original screen and image.
            val target = when (action) {
                is AgentAction.TapElement -> previous.visibleTable(expandedTable).find { it.id == action.elementId }
                is AgentAction.FindAndTap -> previous.uniqueLabel(action.label)
                is AgentAction.TapAndType -> previous.uniqueLabel(action.label)
                is AgentAction.TypeText -> previous.elements.singleOrNull { it.editable && it.focused }
                else -> null
            } ?: return false
            val current = when (action) {
                is AgentAction.FindAndTap -> uniqueLabel(action.label)
                is AgentAction.TapAndType -> uniqueLabel(action.label)
                else -> elements.find { it.id == target.id }
            } ?: return false
            if (current.copy(id = target.id) != target || context(current) != previous.context(target)) return false
        }
        return when (action) {
            is AgentAction.TapElement -> previous != null && visibleTable(expandedTable).any { it.id == action.elementId }
            is AgentAction.TapPoint -> previous != null && hasCurrentImage
            is AgentAction.TypeText -> elements.any { it.editable && it.focused }
            is AgentAction.FindAndTap -> !ambiguous(action.label)
            is AgentAction.TapAndType -> !ambiguous(action.label)
            else -> true
        }
    }

    fun uniqueLabel(query: String): UiElement? {
        val label = AppLauncher.normalizeText(query)
        if (label.isEmpty()) return null
        return elements.singleOrNull { AppLauncher.normalizeText(it.label) == label }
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

    fun sameTarget(target: UiElement, next: LiveScreen): Boolean {
        if (app != next.app || window != next.window || window < 0) return false
        val match = next.elements.singleOrNull { it.copy(id = target.id) == target } ?: return false
        return context(target) == next.context(match)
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
