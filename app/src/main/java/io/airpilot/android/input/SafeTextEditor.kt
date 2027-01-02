// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.input

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import io.airpilot.android.agent.AppLauncher
import io.airpilot.android.service.ControlAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Inserts text and sends basic editing keys through the active Accessibility IME
 * bridge on Android 13+ (API 33+), falling back cleanly to `ACTION_SET_TEXT` and
 * `ACTION_IME_ENTER` on Android 11–12 (API 30–32) or whenever IME commit doesn't
 * visibly update the field. Autonomously focuses visible editable fields, verifies
 * readback before claiming success, never touches the clipboard, and strictly
 * refuses password or sensitive fields.
 */
object SafeTextEditor {
    private const val MAX_SCAN_NODES = 1200

    data class TypeResult(
        val ok: Boolean,
        val verified: Boolean,
        val detail: String,
    )

    suspend fun typeText(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        text: String,
        pressEnter: Boolean = false,
    ): Boolean = typeTextVerified(service, target, text, pressEnter).ok

    suspend fun typeTextVerified(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        text: String,
        pressEnter: Boolean = false,
        preferredBounds: Rect? = null,
        alreadyTapped: Boolean = false,
        tapToFocus: (suspend (Float, Float) -> Boolean)? = null,
    ): TypeResult {
        if (text.isEmpty() || SystemGuards.isBlockedPackage(target.appPackage)) {
            return TypeResult(false, false, "Text is empty or window is blocked")
        }

        val initial = withContext(Dispatchers.Main) {
            val root = service.currentRootNode() ?: return@withContext null
            findEditableNode(root, preferredBounds)
        } ?: return TypeResult(false, false, "No editable text field found on screen")

        if (isFieldSensitive(initial)) {
            return TypeResult(false, false, "Blocked sensitive input field")
        }

        val initialBounds = Rect().also { runCatching { initial.getBoundsInScreen(it) } }
        val focusBounds = initialBounds.takeIf { it.width() > 4 && it.height() > 4 } ?: preferredBounds

        // Step 1: ensure focus autonomously without asking the user to tap.
        var usedHardwareTap = alreadyTapped
        val alreadyFocused = withContext(Dispatchers.Main) {
            val root = service.currentRootNode()
            val cur = root?.let { findEditableNode(it, focusBounds) } ?: return@withContext false
            cur.isFocused && service.activeEditorInfo(target) != null
        }

        if (!alreadyFocused) {
            var ready = false
            if (!alreadyTapped && tapToFocus != null) {
                val tapCoords = withContext(Dispatchers.Main) {
                    val root = service.currentRootNode()
                    val cur = root?.let { findEditableNode(it, focusBounds) } ?: return@withContext null
                    if (isFieldSensitive(cur)) return@withContext null
                    val b = Rect().also { cur.getBoundsInScreen(it) }
                    if (b.width() > 4 && b.height() > 4) b.exactCenterX() to b.exactCenterY() else null
                }
                if (tapCoords != null) {
                    usedHardwareTap = tapToFocus(tapCoords.first, tapCoords.second)
                    ready = pollForFocus(service, target, focusBounds, attempts = 6, stepMs = 45L)
                }
            }
            if (!ready) {
                withContext(Dispatchers.Main) {
                    val root = service.currentRootNode()
                    val cur = root?.let { findEditableNode(it, focusBounds) }
                    if (cur != null && !isFieldSensitive(cur) && !cur.isFocused) {
                        cur.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        if (!alreadyTapped) {
                            cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        }
                    }
                }
                ready = pollForFocus(service, target, focusBounds, attempts = 3, stepMs = 40L)
            }
            if (!ready && !target.sameWindow(service.currentTarget())) {
                return TypeResult(false, false, "Target window changed while focusing input field")
            }
        }

        // Snapshot text before typing so readback verification catches silent no-ops.
        val snap = readEditorSnapshot(service, focusBounds)
            ?: return TypeResult(false, false, "Lost editable text field before typing")
        if (snap.sensitive) {
            return TypeResult(false, false, "Blocked sensitive input field")
        }

        // Attempt 1: IME commit -> verify -> ACTION_SET_TEXT -> verify.
        val firstAttempt = attemptInsertAndVerify(
            service = service,
            target = target,
            focusBounds = focusBounds,
            beforeText = snap.text,
            text = text,
            readable = snap.readable,
        )
        if (firstAttempt != null) {
            if (pressEnter) dispatchEnterKey(service, target, focusBounds)
            return firstAttempt
        }

        // Attempt 2: one retry after a real hardware touch on the editable node.
        if (!usedHardwareTap && tapToFocus != null) {
            val tapCoords = withContext(Dispatchers.Main) {
                val root = service.currentRootNode()
                val cur = root?.let { findEditableNode(it, focusBounds) } ?: return@withContext null
                if (isFieldSensitive(cur)) return@withContext null
                val b = Rect().also { cur.getBoundsInScreen(it) }
                if (b.width() > 4 && b.height() > 4) b.exactCenterX() to b.exactCenterY() else null
            }
            if (tapCoords != null && tapToFocus(tapCoords.first, tapCoords.second)) {
                delay(240L)
                val retrySnap = readEditorSnapshot(service, focusBounds)
                if (retrySnap != null && !retrySnap.sensitive) {
                    val secondAttempt = attemptInsertAndVerify(
                        service = service,
                        target = target,
                        focusBounds = focusBounds,
                        beforeText = retrySnap.text,
                        text = text,
                        readable = retrySnap.readable,
                    )
                    if (secondAttempt != null) {
                        if (pressEnter) dispatchEnterKey(service, target, focusBounds)
                        return secondAttempt
                    }
                }
            }
        }

        return TypeResult(false, false, "Text did not appear in the input field")
    }

    private data class EditorSnapshot(
        val text: String,
        val readable: Boolean,
        val sensitive: Boolean,
    )

    private suspend fun readEditorSnapshot(
        service: ControlAccessibilityService,
        focusBounds: Rect?,
    ): EditorSnapshot? = withContext(Dispatchers.Main) {
        val root = service.currentRootNode() ?: return@withContext null
        val node = findEditableNode(root, focusBounds) ?: return@withContext null
        val sensitive = isFieldSensitive(node)
        val raw = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        EditorSnapshot(text = raw, readable = isTextReadableField(node), sensitive = sensitive)
    }

    private suspend fun pollForFocus(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        focusBounds: Rect?,
        attempts: Int,
        stepMs: Long,
    ): Boolean {
        repeat(attempts) {
            val focused = withContext(Dispatchers.Main) {
                val root = service.currentRootNode() ?: return@withContext false
                val cur = findEditableNode(root, focusBounds) ?: return@withContext false
                if (isFieldSensitive(cur)) return@withContext false
                cur.isFocused || service.activeEditorInfo(target) != null
            }
            if (focused) return true
            delay(stepMs)
        }
        return false
    }

    private suspend fun attemptInsertAndVerify(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        focusBounds: Rect?,
        beforeText: String,
        text: String,
        readable: Boolean,
    ): TypeResult? {
        // Strategy 1: Android 13+ Accessibility IME bridge.
        val imeCommitted = withContext(Dispatchers.Main) {
            if (!target.sameWindow(service.currentTarget())) return@withContext false
            val root = service.currentRootNode() ?: return@withContext false
            val node = findEditableNode(root, focusBounds) ?: return@withContext false
            if (isFieldSensitive(node)) return@withContext false
            service.commitImeText(target, text, pressEnter = false)
        }
        if (imeCommitted) {
            delay(90L)
            val verified = verifyFromLiveField(service, focusBounds, beforeText, text)
            if (verified) {
                return TypeResult(ok = true, verified = true, detail = "Typed and verified text in input field")
            }
            if (!readable) {
                return TypeResult(ok = true, verified = false, detail = "Dispatched text to custom input")
            }
        }

        // Strategy 2: ACTION_SET_TEXT fallback (also catches IME calls that returned true without mutating the field).
        val setAccepted = withContext(Dispatchers.Main) {
            if (!target.sameWindow(service.currentTarget())) return@withContext false
            val root = service.currentRootNode() ?: return@withContext false
            val node = findEditableNode(root, focusBounds) ?: return@withContext false
            if (isFieldSensitive(node)) return@withContext false
            setViaAccessibilityAction(node, text)
        }
        if (setAccepted) {
            delay(90L)
            if (verifyFromLiveField(service, focusBounds, beforeText, text)) {
                return TypeResult(ok = true, verified = true, detail = "Typed and verified text in input field")
            }
        }
        return null
    }

    private suspend fun verifyFromLiveField(
        service: ControlAccessibilityService,
        focusBounds: Rect?,
        beforeText: String,
        typedText: String,
    ): Boolean = withContext(Dispatchers.Main) {
        val root = service.currentRootNode() ?: return@withContext false
        val node = findEditableNode(root, focusBounds) ?: return@withContext false
        if (isFieldSensitive(node)) return@withContext false
        verifyTextAppeared(
            beforeText = beforeText,
            afterText = node.text?.toString().orEmpty(),
            afterShowingHint = node.isShowingHintText,
            typedText = typedText,
        )
    }

    private suspend fun dispatchEnterKey(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        focusBounds: Rect?,
    ) {
        withContext(Dispatchers.Main) {
            if (!target.sameWindow(service.currentTarget())) return@withContext
            if (service.performImeKey(target, "enter")) return@withContext
            val root = service.currentRootNode() ?: return@withContext
            val node = findEditableNode(root, focusBounds) ?: return@withContext
            if (isFieldSensitive(node)) return@withContext
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
    }

    fun pressKey(
        service: ControlAccessibilityService,
        target: ControlAccessibilityService.TargetWindow,
        rawKey: String,
    ): Boolean {
        if (SystemGuards.isBlockedPackage(target.appPackage)) return false
        val key = rawKey.trim().lowercase()
        if (service.performImeKey(target, key)) return true

        val root = service.currentRootNode() ?: return false
        val focused = findEditableNode(root) ?: return false
        if (isFieldSensitive(focused)) return false

        return when (key) {
            "enter", "return", "submit", "search" ->
                focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            "backspace", "delete" -> {
                val updated = computeBackspacedText(
                    existing = focused.text?.toString().orEmpty(),
                    isShowingHint = focused.isShowingHintText,
                ) ?: return false
                setExactText(focused, updated)
            }
            "space" -> setViaAccessibilityAction(focused, " ")
            else -> false
        }
    }

    internal fun verifyTextAppeared(
        beforeText: String,
        afterText: String,
        afterShowingHint: Boolean,
        typedText: String,
    ): Boolean {
        if (afterShowingHint || typedText.isBlank()) return false
        val beforeNorm = AppLauncher.normalizeText(beforeText)
        val afterNorm = AppLauncher.normalizeText(afterText)
        val typedNorm = AppLauncher.normalizeText(typedText)
        if (typedNorm.isEmpty()) {
            val rawNeedle = typedText.trim().take(48)
            return afterText.trim() != beforeText.trim() && afterText.contains(rawNeedle)
        }
        val needle = typedNorm.take(48)
        return afterNorm != beforeNorm && afterNorm.contains(needle)
    }

    internal fun computeAppendedText(existing: String, isShowingHint: Boolean, addition: String): String =
        if (isShowingHint || existing.isEmpty()) addition else "$existing$addition"

    internal fun computeBackspacedText(existing: String, isShowingHint: Boolean): String? {
        if (isShowingHint || existing.isEmpty()) return null
        val trimCount = if (existing.length >= 2 && Character.isLowSurrogate(existing.last())) 2 else 1
        return existing.dropLast(trimCount)
    }

    private fun isTextReadableField(node: AccessibilityNodeInfo): Boolean {
        val cls = node.className?.toString()?.lowercase().orEmpty()
        return cls.contains("edittext") ||
            cls.contains("textview") ||
            cls.contains("autocomplete") ||
            cls.contains("entry") ||
            cls.contains("input") ||
            node.text != null ||
            node.hintText != null
    }

    private fun findEditableNode(root: AccessibilityNodeInfo, preferredBounds: Rect? = null): AccessibilityNodeInfo? {
        val inputFocus = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (inputFocus != null && inputFocus.isEditable && inputFocus.isVisibleToUser && !isFieldSensitive(inputFocus)) {
            if (preferredBounds == null) return inputFocus
            val fb = Rect().also { inputFocus.getBoundsInScreen(it) }
            val shiftedUpByKeyboard = kotlin.math.abs(fb.centerX() - preferredBounds.centerX()) <= 120 &&
                fb.centerY() < preferredBounds.centerY()
            if (Rect.intersects(fb, preferredBounds) || centerDistance(fb, preferredBounds) <= 80 || shiftedUpByKeyboard) {
                return inputFocus
            }
        }

        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_SCAN_NODES) {
            val node = queue.removeFirst()
            visited++
            if (!node.isVisibleToUser) continue
            if (isFieldSensitive(node)) continue
            if (node.isEditable) {
                val b = Rect().also { node.getBoundsInScreen(it) }
                if (b.width() > 4 && b.height() > 4) {
                    candidates += node to b
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(queue::addLast)
            }
        }

        if (candidates.isEmpty()) {
            return inputFocus?.takeIf { it.isEditable && !isFieldSensitive(it) }
        }
        if (preferredBounds != null) {
            candidates
                .filter { (_, b) -> Rect.intersects(b, preferredBounds) }
                .minByOrNull { (_, b) -> centerDistance(b, preferredBounds) }
                ?.let { return it.first }
            candidates
                .filter { (_, b) -> centerDistance(b, preferredBounds) <= 80 }
                .minByOrNull { (_, b) -> centerDistance(b, preferredBounds) }
                ?.let { return it.first }
        }
        if (candidates.size == 1) return candidates.first().first
        return candidates.firstOrNull { (n, _) -> n.isFocused }?.first
            ?: inputFocus?.takeIf { it.isEditable && !isFieldSensitive(it) }
    }

    private fun centerDistance(a: Rect, b: Rect): Int {
        val dx = a.centerX() - b.centerX()
        val dy = a.centerY() - b.centerY()
        return kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toInt()
    }

    private fun isFieldSensitive(node: AccessibilityNodeInfo): Boolean =
        node.isPassword || SystemGuards.isSensitiveInputType(node.inputType)

    private fun setViaAccessibilityAction(node: AccessibilityNodeInfo, text: String): Boolean {
        val combined = computeAppendedText(
            existing = node.text?.toString().orEmpty(),
            isShowingHint = node.isShowingHintText,
            addition = text,
        )
        return setExactText(node, combined)
    }

    private fun setExactText(node: AccessibilityNodeInfo, value: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}
