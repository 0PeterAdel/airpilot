package io.airpilot.android.input

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import io.airpilot.android.service.ControlAccessibilityService

/**
 * Commits text or editing keys directly to the focused non-sensitive editor
 * without touching the device clipboard. Adapted from Joyride (MIT License).
 */
object SafeTextEditor {
    private const val MAX_TEXT_LENGTH = 8192

    fun navigationAction(key: String, imeOptions: Int): Int? {
        val action = imeOptions and EditorInfo.IME_MASK_ACTION
        return when (key.lowercase()) {
            "tab" -> EditorInfo.IME_ACTION_NEXT.takeIf {
                action == it || (imeOptions and EditorInfo.IME_FLAG_NAVIGATE_NEXT) != 0
            }
            "enter", "return" -> action.takeIf {
                (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0 &&
                    (it == EditorInfo.IME_ACTION_NEXT || it == EditorInfo.IME_ACTION_PREVIOUS)
            }
            else -> null
        }
    }

    fun typeText(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        text: String,
        pressEnter: Boolean = false,
    ): Boolean {
        if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) return false
        val ok = applyEdit(service, target, text = text, key = null)
        if (ok && pressEnter) {
            applyEdit(service, target, text = null, key = "enter")
        }
        return ok
    }

    fun pressKey(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        key: String,
    ): Boolean = applyEdit(service, target, text = null, key = key)

    private fun applyEdit(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        text: String?,
        key: String?,
    ): Boolean {
        if (target.inputBinding != null) {
            val ime = service.inputMethod ?: return false
            val connection = ime.currentInputConnection ?: return false
            if (text != null) {
                connection.commitText(text, 1, null)
                return true
            }
            val info = ime.currentInputEditorInfo ?: return false
            val k = key ?: return false
            if (k.equals("enter", true) || k.equals("return", true)) {
                val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
                if (action in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS) {
                    connection.performEditorAction(action)
                    return true
                }
                sendKey(connection, KeyEvent.KEYCODE_ENTER, 0)
                return true
            }
            val nav = navigationAction(k, info.imeOptions) ?: return false
            connection.performEditorAction(nav)
            return true
        }

        val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (!node.refresh() || node.windowId != target.windowId || !node.isEnabled || !node.isFocused ||
            !node.isEditable || node.isPassword || SystemGuards.isSensitiveInputType(node.inputType)
        ) {
            return false
        }

        val ime = service.inputMethod
        val info = ime?.currentInputEditorInfo
        if (info != null && (info.packageName != node.packageName?.toString() ||
                SystemGuards.isSensitiveInputType(info.inputType))
        ) {
            return false
        }
        val connection = if (info != null && ime.currentInputStarted) ime.currentInputConnection else null
        val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val start = minOf(node.textSelectionStart, node.textSelectionEnd)
        val end = maxOf(node.textSelectionStart, node.textSelectionEnd)

        if (text != null) {
            if (connection != null) {
                connection.commitText(text, 1, null)
                return true
            }
            val safeStart = start.coerceIn(0, existing.length)
            val safeEnd = end.coerceIn(safeStart, existing.length)
            val updated = existing.replaceRange(safeStart, safeEnd, text)
            val ok = node.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
                },
            )
            if (ok && safeEnd < existing.length) {
                val cursor = safeStart + text.length
                node.performAction(
                    AccessibilityNodeInfo.ACTION_SET_SELECTION,
                    Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
                    },
                )
            }
            return ok
        }

        val chord = key ?: return false
        if (chord.equals("ctrl+a", ignoreCase = true)) {
            if (existing.isEmpty()) return false
            if (connection != null) {
                connection.performContextMenuAction(android.R.id.selectAll)
                return true
            }
            return node.performAction(
                AccessibilityNodeInfo.ACTION_SET_SELECTION,
                Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existing.length)
                },
            )
        }

        if (connection == null || info == null) return false
        if (chord.equals("tab", ignoreCase = true)) {
            val action = navigationAction(chord, info.imeOptions) ?: return false
            connection.performEditorAction(action)
            return true
        }

        val base = chord.substringAfterLast('+').lowercase()
        val code = when (base) {
            "backspace" -> KeyEvent.KEYCODE_DEL
            "delete" -> KeyEvent.KEYCODE_FORWARD_DEL
            "left" -> KeyEvent.KEYCODE_DPAD_LEFT
            "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "up" -> KeyEvent.KEYCODE_DPAD_UP
            "down" -> KeyEvent.KEYCODE_DPAD_DOWN
            "home" -> KeyEvent.KEYCODE_MOVE_HOME
            "end" -> KeyEvent.KEYCODE_MOVE_END
            "enter", "return" -> {
                val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
                if (action in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS) {
                    connection.performEditorAction(action)
                    return true
                }
                KeyEvent.KEYCODE_ENTER
            }
            else -> {
                if (!chord.matches(Regex("[a-zA-Z0-9]"))) return false
                connection.commitText(chord, 1, null)
                return true
            }
        }
        val meta = (if ("ctrl+" in chord.lowercase()) KeyEvent.META_CTRL_ON else 0) or
            (if ("shift+" in chord.lowercase()) KeyEvent.META_SHIFT_ON else 0)
        sendKey(connection, code, meta)
        return true
    }

    private fun sendKey(
        connection: android.accessibilityservice.InputMethod.AccessibilityInputConnection,
        code: Int,
        meta: Int,
    ) {
        val now = SystemClock.uptimeMillis()
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
    }
}
