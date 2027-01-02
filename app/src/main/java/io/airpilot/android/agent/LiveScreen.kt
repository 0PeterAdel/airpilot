// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement
import io.airpilot.android.accessibility.UiTreeExtractor

// Element IDs are positions in a freshly sorted list. The same ID and label can
// belong to a different post after a scroll, so compare surrounding content too.
internal data class LiveScreen(
    val app: String,
    val window: Int,
    val elements: List<UiElement>,
    val visualOnly: Boolean = false,
) {
    companion object {
        private val LAUNCHER_PACKAGES = setOf(
            "com.miui.home",
            "com.mi.android.globallauncher",
            "com.poco.home",
            "com.google.android.apps.nexuslauncher",
            "com.android.launcher3",
            "com.android.launcher",
            "com.sec.android.app.launcher",
            "com.oneplus.launcher",
            "com.oppo.launcher",
            "com.huawei.android.launcher",
            "ch.deletescape.lawnchair.plah",
            "app.lawnchair",
            "com.teslacoilsw.launcher",
            "ginlemon.flowerfree",
            "bitpit.launcher",
        )

        internal fun isHomeLauncherPackage(pkg: String): Boolean {
            val lower = pkg.trim().lowercase()
            if (lower.isEmpty() || lower == "unknown") return true
            if (lower in LAUNCHER_PACKAGES) return true
            return lower.endsWith(".launcher") ||
                lower.contains("nexuslauncher") ||
                lower.contains("quickstep") ||
                lower.contains("trebuchet") ||
                lower.contains("lawnchair") ||
                lower.contains("novalauncher") ||
                lower.contains("smartlauncher") ||
                lower.contains("niagara") ||
                lower.contains("miui.home") ||
                lower.contains("poco.home") ||
                lower.contains("launcher")
        }
    }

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
                        UiTreeExtractor.isAvatarElement(el) -> 0
                        el.focused || el.checked != null || el.selected -> 5
                        el.label.isBlank() || el.label == el.resource -> 0
                        el.clickable && el.label.length >= 2 -> 4
                        el.label.length >= 12 -> 3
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

        val exact = pool.filter { AppLauncher.normalizeText(it.label) == label }
        if (exact.isNotEmpty()) return exact.singleOrNull()

        val noSelf = pool.filter {
            AppLauncher.stripSelfChatSuffix(AppLauncher.normalizeText(it.label)) == label
        }
        if (noSelf.isNotEmpty()) return noSelf.singleOrNull()

        val cleanTarget = AppLauncher.stripNonWordSymbols(AppLauncher.stripSelfChatSuffix(label))
        if (cleanTarget.length >= 2) {
            val cleanMatches = pool.filter {
                AppLauncher.stripNonWordSymbols(
                    AppLauncher.stripSelfChatSuffix(AppLauncher.normalizeText(it.label)),
                ) == cleanTarget
            }
            if (cleanMatches.isNotEmpty()) return cleanMatches.singleOrNull()
        }

        val compactTarget = AppLauncher.compactWordKey(label)
        if (compactTarget.length >= 3) {
            val compactMatches = pool.filter {
                AppLauncher.compactWordKey(AppLauncher.normalizeText(it.label)) == compactTarget
            }
            if (compactMatches.isNotEmpty()) return compactMatches.singleOrNull()
        }
        return null
    }

    internal fun matchVisibleTarget(query: String): UiElement? {
        uniqueLabel(query)
            ?.takeIf { !it.editable && !it.scrollable && it.checked == null }
            ?.let { return it }
        val candidates = elements.filter {
            !it.editable && !it.scrollable && it.checked == null && !UiTreeExtractor.isAvatarElement(it)
        }
        return AppLauncher.findBestElementScored(query, candidates)
            ?.takeIf { it.second >= 82 }
            ?.first
    }

    // If a row moved between the model observation and the tap, follow its
    // explicit name instead of applying the old positional ID to its replacement.
    fun resolve(action: AgentAction, requested: String?, previous: LiveScreen? = null): AgentAction {
        if (action is AgentAction.Swipe && action.reveal && previous != null) {
            return action.copy(anchorId = continuedAnchor(previous, action.anchorId)?.id)
        }
        if (window < 0) return action
        if (action is AgentAction.OpenApp) {
            if (requested != null && AppLauncher.normalizeText(action.query) == AppLauncher.normalizeText(requested)) {
                val row = uniqueLabel(requested)
                if (row != null && !row.editable && !row.scrollable && row.checked == null) {
                    return AgentAction.TapElement(row.id)
                }
            }
            if (!isHomeLauncherPackage(app) && AppLauncher.resolveFastPackages(action.query).isEmpty()) {
                matchVisibleTarget(action.query)?.let { row ->
                    return AgentAction.TapElement(row.id)
                }
            }
            return action
        }
        if (requested == null) return action
        val label = when (action) {
            is AgentAction.TapElement -> {
                if (previous == null || previous.app != app || previous.window != window) return action
                previous.elements.find { it.id == action.elementId }?.label ?: return action
            }
            else -> return action
        }
        if (AppLauncher.normalizeText(label) != AppLauncher.normalizeText(requested)) return action
        val row = uniqueLabel(requested) ?: return action
        if (row.editable || row.scrollable || row.checked != null) return action
        return AgentAction.TapElement(row.id, action.longPress)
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

internal fun AgentAction.canRunVisualOnly(): Boolean = when (this) {
    is AgentAction.TapPoint, is AgentAction.Swipe, is AgentAction.TypeText -> true
    is AgentAction.RunSteps -> steps.all { !it.needsLiveTarget() || it.canRunVisualOnly() }
    else -> false
}
