// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement
import io.airpilot.android.accessibility.UiTreeExtractor

// Element IDs are positions in a freshly sorted list. The same ID and label can
// belong to a different post after a scroll, so compare surrounding content too.
internal data class LiveScreen(val app: String, val window: Int, val elements: List<UiElement>) {
    fun visibleTable(expanded: Boolean): List<UiElement> {
        if (expanded || elements.size <= 30) return elements
        val targetCap = 30
        val reservedIndices = linkedSetOf<Int>()
        for (idx in elements.indices) {
            val el = elements[idx]
            val critical = el.editable || (
                el.clickable && (
                    UiTreeExtractor.isActionPriorityHint(el.label) ||
                        UiTreeExtractor.isActionPriorityHint(el.resource)
                    )
                )
            if (critical && reservedIndices.size < targetCap) {
                reservedIndices += idx
            }
        }
        // Dense headers can fill the entire prefix. Reserve space across the
        // viewport and prefer readable content to unlabeled containers in each band.
        val bandCount = targetCap
        for (band in 0 until bandCount) {
            if (reservedIndices.size >= targetCap) break
            val start = band * elements.size / bandCount
            val end = (band + 1) * elements.size / bandCount
            val bestIdx = (start until end)
                .filterNot { it in reservedIndices }
                .maxByOrNull { idx ->
                    val el = elements[idx]
                    when {
                        el.focused || el.checked != null || el.selected -> 4
                        el.label.isBlank() || el.label == el.resource -> 0
                        el.label.length >= 12 -> 3
                        el.clickable -> 2
                        else -> 1
                    }
                }
            if (bestIdx != null) reservedIndices += bestIdx
        }
        return reservedIndices.sorted().map { elements[it] }
    }

    // IDs are local to a single observation. An exact, unique caption is
    // evidence of overlap only, never proof that a particular button belongs to it.
    fun continuedAnchor(before: LiveScreen, id: Int?): UiElement? {
        if (id == null || window < 0 || before.window != window || before.app != app) return null
        val old = before.elements.find { it.id == id } ?: return null
        if (old.editable || old.scrollable || old.label == old.resource || before.uniqueLabel(old.label) == null) return null
        return uniqueLabel(old.label)?.takeIf { it.role == old.role && !it.editable && !it.scrollable }
    }

    fun changedSince(before: LiveScreen?): Boolean =
        before != null && before.window >= 0 && window >= 0 && before != this

    fun uniqueLabel(query: String): UiElement? {
        val label = AppLauncher.normalizeText(query)
        if (label.isEmpty()) return null
        val nonAvatars = elements.filterNot { UiTreeExtractor.isAvatarElement(it) }
        val pool = nonAvatars.ifEmpty { elements }
        pool.singleOrNull { AppLauncher.normalizeText(it.label) == label }?.let { return it }
        return pool.singleOrNull { AppLauncher.stripSelfChatSuffix(AppLauncher.normalizeText(it.label)) == label }
    }

    // If a row moved between the model observation and the tap, follow its
    // explicit name instead of applying the old positional ID to its replacement.
    fun resolve(action: AgentAction, requested: String?, previous: LiveScreen? = null): AgentAction {
        if (action is AgentAction.Swipe && action.reveal && previous != null) {
            return action.copy(anchorId = continuedAnchor(previous, action.anchorId)?.id)
        }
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
