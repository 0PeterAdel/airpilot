package io.airpilot.android.input

import android.accessibilityservice.InputMethod
import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import io.airpilot.android.service.ControlAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Inserts text and sends basic editing keys through the active Accessibility IME
 * connection (with `ACTION_SET_TEXT` fallback), never touching the clipboard and
 * strictly refusing password or sensitive fields.
 */
object SafeTextEditor {
    suspend fun typeText(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        text: String,
        pressEnter: Boolean = false,
    ): Boolean = withContext(Dispatchers.Main) {
        if (text.isEmpty() || SystemGuards.isBlockedPackage(target.appPackage)) return@withContext false
        val root = service.currentRootNode() ?: return@withContext false
        val focused = findEditableNode(root) ?: return@withContext false
        if (isFieldSensitive(focused)) return@withContext false

        val inserted = commitViaIme(service, target, text, pressEnter) ||
            setViaAccessibilityAction(focused, text)
        if (inserted && pressEnter) {
            dispatchEnter(service, target)
        }
        inserted
    }

    fun pressKey(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        rawKey: String,
    ): Boolean {
        if (SystemGuards.isBlockedPackage(target.appPackage)) return false
        val conn = service.activeInputConnection(target) ?: return false
        return when (rawKey.trim().lowercase()) {
            "enter", "return", "submit", "search" -> dispatchEnter(service, target)
            "backspace", "delete" -> {
                conn.deleteSurroundingText(1, 0)
                true
            }
            "tab" -> sendKeyPair(conn, KeyEvent.KEYCODE_TAB)
            "space" -> {
                conn.commitText(" ", 1, null)
                true
            }
            else -> false
        }
    }

    private fun findEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val inputFocus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (inputFocus != null && inputFocus.isEditable) return inputFocus
        if (root.isEditable && root.isFocused) return root
        return null
    }

    private fun isFieldSensitive(node: AccessibilityNodeInfo): Boolean =
        node.isPassword || SystemGuards.isSensitiveInputType(node.inputType)

    private fun commitViaIme(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        text: String,
        pressEnter: Boolean,
    ): Boolean {
        val editor = service.activeEditorInfo(target) ?: return false
        if (SystemGuards.isSensitiveInputType(editor.inputType)) return false
        val conn = service.activeInputConnection(target) ?: return false
        conn.commitText(text, 1, null)
        if (pressEnter) {
            val action = editor.imeOptions and EditorInfo.IME_MASK_ACTION
            if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                conn.performEditorAction(action)
            } else {
                sendKeyPair(conn, KeyEvent.KEYCODE_ENTER)
            }
        }
        return true
    }

    private fun setViaAccessibilityAction(node: AccessibilityNodeInfo, text: String): Boolean {
        val existing = node.text?.toString().orEmpty()
        val isHint = node.isShowingHintText
        val combined = if (isHint || existing.isEmpty()) text else "$existing$text"
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun dispatchEnter(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
    ): Boolean {
        val conn = service.activeInputConnection(target) ?: return false
        val editor = service.activeEditorInfo(target)
        val action = (editor?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_GO || action == EditorInfo.IME_ACTION_SEND) {
            conn.performEditorAction(action)
            return true
        }
        return sendKeyPair(conn, KeyEvent.KEYCODE_ENTER)
    }

    private fun sendKeyPair(
        conn: InputMethod.AccessibilityInputConnection,
        keyCode: Int,
    ): Boolean {
        conn.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        conn.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return true
    }
}
