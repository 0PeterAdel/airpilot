// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import io.airpilot.android.accessibility.UiElement

/** A tool can observe its own effect. It cannot infer delivery or completion of a wider task. */
internal object ActionEvidence {
    private val destination = Regex(
        """^(?:(?:ممكن|لو سمحت|عايزك|please|could you|can you)\s+)*(?:ادخل (?:على|علي|ع)|افتح (?:الشات|المحادثة|محادثة|شات)|go to|open (?:the )?(?:chat|conversation)(?: with)?)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    fun namedDestination(text: String): String? {
        val request = text.trim().trimEnd('.', '!', '؟', '?').replace('أ', 'ا')
        if (InstantCommands.asksForInstructions(request)) return null
        val label = destination.matchEntire(request)?.groupValues?.get(1)?.trim() ?: return null
        return label.takeIf { it.length in 2..80 && !InstantCommands.refersToScreen(it) }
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
        if (text != null) return after.app == before.app && text.isNotBlank() &&
            after.elements.any { field -> field.editable && field.focused && text in field.label &&
                before.elements.none { it.editable && it.label == field.label } }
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
        val name = control.label.takeIf { it.isNotBlank() && it != control.resource } ?: return false
        val title = after.uniqueLabel(name) ?: return false
        return title.top < control.top && !title.editable &&
            before.elements.count { old -> after.elements.none { it.label == old.label } } >= 2
    }
}

/** Keep a bounded history for this request only, across label, ID and point tool variants. */
internal class TapHistory {
    private data class Attempt(val view: LiveScreen, val x: Int, val y: Int, val hold: Boolean, val control: UiElement?)
    private val attempts = ArrayDeque<Attempt>()

    fun record(view: LiveScreen, x: Int, y: Int, hold: Boolean, control: UiElement?) {
        if (attempts.size == 8) attempts.removeFirst()
        attempts.addLast(Attempt(view, x, y, hold, control))
    }

    fun repeated(view: LiveScreen, x: Int, y: Int, hold: Boolean) = attempts.any { previous ->
        val el = previous.control
        val nearby = kotlin.math.abs(previous.x - x) <= 12 && kotlin.math.abs(previous.y - y) <= 12
        previous.hold == hold && if (el != null) {
            (nearby || x in el.left..el.right && y in el.top..el.bottom) && previous.view.sameControl(el, view)
        } else nearby && previous.view == view
    }

    fun clear() = attempts.clear()
}
