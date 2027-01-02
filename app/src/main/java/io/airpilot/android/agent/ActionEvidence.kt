// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement
import io.airpilot.android.safety.OnDeviceSafetyGate

/** A tool can observe its own effect. It cannot infer delivery or completion of a wider task. */
internal object ActionEvidence {
    private val destination = Regex(
        """^(?:(?:ممكن|لو سمحت|عايزك|please|could you|can you)\s+)*(?:(?:ادخل|خش) (?:على|علي|ع)|افتح(?:لي| لي)?(?: (?:(?:الشات|المحادثة|محادثة|شات)(?: (?:بتاع|بتاعة|مع))?))?|go to|open(?: (?:the )?(?:chat|conversation)(?: with)?)?)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val ordinal = Regex("""(?:اول|أول|تاني|ثاني|تالت|ثالث|اولاني|first|second|third|[0-9٠-٩]+)\s+(?:شات|محادثة|صف|عنصر|chat|row|item)""", RegexOption.IGNORE_CASE)

    fun namedDestination(text: String): String? {
        val request = text.trim().trimEnd('.', '!', '؟', '?').replace('أ', 'ا')
        if (InstantCommands.asksForInstructions(request) || InstantCommands.match(request) != null) return null
        val raw = destination.matchEntire(request)?.groupValues?.get(1)?.trim() ?: return null
        val label = raw
            .replace(Regex("""^(?:بتاع|بتاعة|مع|with)\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^الـ*\s*(?=[A-Za-z])"""), "")
            .replace(Regex("""\s+اللي (?:هي|هو) (?:تاني|ثاني|اول|تالت) (?:شات|محادثة|صف|عنصر)$"""), "")
        return label.takeIf { it.length in 2..80 && !InstantCommands.refersToScreen(it) && !ordinal.matches(it) }
    }

    fun target(action: AgentAction, screen: LiveScreen): UiElement? = when (action) {
        is AgentAction.FindAndTap -> AppLauncher.findBestElement(action.label, screen.elements)
        is AgentAction.TapElement -> screen.elements.find { it.id == action.elementId }
        else -> null
    }

    fun observed(action: AgentAction, before: LiveScreen, after: LiveScreen, control: UiElement? = target(action, before)): Boolean {
        if (after.window < 0) return false
        if (action is AgentAction.OpenApp) return after.app in AppLauncher.resolveFastPackages(action.query)
        if (!after.changedSince(before)) return false
        val text = when (action) {
            is AgentAction.TypeText -> action.text
            is AgentAction.TapAndType -> action.text
            else -> null
        }
        if (text != null) {
            val typedNorm = AppLauncher.normalizeText(text).take(48)
            val rawNeedle = text.trim().take(48)
            return after.app == before.app && text.isNotBlank() &&
                after.elements.any { field ->
                    if (!field.editable || !field.focused) return@any false
                    val fieldNorm = AppLauncher.normalizeText(field.label)
                    val matched = if (typedNorm.isNotEmpty()) {
                        fieldNorm.contains(typedNorm)
                    } else {
                        field.label.contains(rawNeedle)
                    }
                    matched && before.elements.none { it.editable && it.label == field.label }
                }
        }
        if (action is AgentAction.Swipe) return after.app == before.app &&
            before.elements.any { item -> item.label.isNotBlank() && item.label != item.resource &&
                before.uniqueLabel(item.label) != null && after.elements.any {
                it.label == item.label && it.role == item.role &&
                    (kotlin.math.abs(it.centerY - item.centerY) > 8 || kotlin.math.abs(it.centerX - item.centerX) > 8)
            } }
        if (control == null || before.app != after.app) return false
        val current = after.elements.singleOrNull {
            it.role == control.role && it.resource == control.resource &&
                it.centerX == control.centerX && it.centerY == control.centerY
        }
        if (current != null && before.window == after.window) {
            val stateChanged = (control.checked != null && current.checked != null && current.checked != control.checked) ||
                control.selected != current.selected || (control.editable && !control.focused && current.focused)
            if (stateChanged && before.sameControl(control, after)) return true
        }
        // A named row moving into the title of a new view is evidence of navigation.
        val name = control.label.takeIf { it.isNotBlank() && it != control.resource }
        if (name != null) {
            val targetNorm = AppLauncher.stripSelfChatSuffix(AppLauncher.normalizeText(name))
            val targetCompact = AppLauncher.compactWordKey(targetNorm)
            val topMatch = after.elements
                .filter { !it.editable && it.label.isNotBlank() && it.label != it.resource }
                .filter {
                    val elNorm = AppLauncher.stripSelfChatSuffix(AppLauncher.normalizeText(it.label))
                    (targetNorm.isNotEmpty() && elNorm == targetNorm) ||
                        (targetCompact.length >= 3 && targetCompact == AppLauncher.compactWordKey(elNorm))
                }
                .minByOrNull { it.top }
            if (topMatch != null && topMatch.top < control.top &&
                before.elements.count { old -> after.elements.none { it.label == old.label } } >= 2
            ) {
                return true
            }
        }
        // For non-checkable navigation taps (like opening a chat row), a new composer
        // or a major screen turnover (>=60% replaced) also proves navigation occurred.
        if (control.checked == null && !OnDeviceSafetyGate.isRiskyText(control.label)) {
            val appearedComposer = after.elements.any { el ->
                el.editable && before.elements.none { old ->
                    old.editable && old.resource == el.resource &&
                        kotlin.math.abs(old.centerY - el.centerY) < 40
                }
            }
            if (appearedComposer && current == null) return true

            val beforeLabels = before.elements
                .map { it.label.trim() }
                .filter { it.length >= 2 }
                .distinct()
            val afterLabels = after.elements
                .map { it.label.trim() }
                .filter { it.length >= 2 }
                .toSet()
            if (beforeLabels.size >= 4 && current == null) {
                val goneCount = beforeLabels.count { it !in afterLabels }
                val newCount = afterLabels.count { it !in beforeLabels }
                if (goneCount * 5 >= beforeLabels.size * 3 && newCount >= 2) {
                    return true
                }
            }
        }
        return false
    }
}
