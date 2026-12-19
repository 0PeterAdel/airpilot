package io.airpilot.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.Intent
import android.os.PowerManager
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import io.airpilot.android.input.SystemGuards

/**
 * AccessibilityService providing:
 * 1. Window focus & touch-takeover monitoring
 * 2. Non-sensitive UI tree root access for on-device element grounding
 * 3. Safe IME input connection and rootless gesture dispatch
 * Adapted from Joyride (MIT License).
 */
class ControlAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: ControlAccessibilityService? = null
            private set

        @Volatile
        var onStatusChanged: (() -> Unit)? = null
    }

    data class InputBinding(val windowId: Int, val appPackage: String) {
        fun matches(id: Int, pkg: String?, inputType: Int): Boolean =
            windowId == id &&
                appPackage.isNotBlank() &&
                appPackage == pkg &&
                (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
                !SystemGuards.isSensitiveInputType(inputType)
    }

    data class TargetWindow(
        val windowId: Int,
        val appPackage: String,
        val keyboardWindowId: Int?,
        val focusedEditor: AccessibilityNodeInfo?,
        val inputBinding: InputBinding? = null,
    )

    private var binding: InputBinding? = null
    private var endAlert: View? = null

    override fun onServiceConnected() {
        instance = this
        onStatusChanged?.invoke()
    }

    override fun onUnbind(intent: Intent): Boolean {
        dismissEndAlert()
        binding = null
        instance = null
        AgentForegroundService.active?.stopSession("Accessibility service disconnected")
        onStatusChanged?.invoke()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        AgentForegroundService.active?.stopSession("Accessibility interrupted")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val active = AgentForegroundService.active ?: return
        if (event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) {
            active.onHumanTouchTakeover()
        }
        active.onWindowStateChanged()
    }

    fun clearBinding() {
        binding = null
    }

    fun dismissEndAlert() {
        val banner = endAlert ?: return
        endAlert = null
        if (banner.parent != null) {
            getSystemService(WindowManager::class.java)?.removeViewImmediate(banner)
        }
    }

    fun keepEndPill(pill: View, durationMs: Long) {
        dismissEndAlert()
        endAlert = pill
        pill.postDelayed({ if (endAlert === pill) dismissEndAlert() }, durationMs)
    }

    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            val active = AgentForegroundService.active ?: return
            val focused = windows.firstOrNull { it.isFocused }
            binding = if (focused != null && focused.isActive && attribute.packageName != null) {
                InputBinding(focused.id, attribute.packageName)
            } else {
                null
            }
            active.onWindowStateChanged()
        }

        override fun onFinishInput() {
            super.onFinishInput()
            binding = null
            AgentForegroundService.active?.onWindowStateChanged()
        }
    }

    fun currentTarget(): TargetWindow? {
        if (instance !== this) return null
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return null
        val power = getSystemService(PowerManager::class.java) ?: return null
        if (keyguard.isKeyguardLocked || !power.isInteractive) return null

        val allWindows = windows
        val focused = allWindows.firstOrNull { it.isFocused } ?: return null
        if (focused.displayId != 0) return null
        if (binding?.windowId != focused.id) binding = null

        val root = focused.root
        if (focused.type != AccessibilityWindowInfo.TYPE_APPLICATION && root == null) return null

        val activeBinding = if (root == null) {
            val bound = binding ?: return null
            val ime = inputMethod ?: return null
            val info = ime.currentInputEditorInfo ?: return null
            if (!focused.isActive || !ime.currentInputStarted || ime.currentInputConnection == null ||
                !bound.matches(focused.id, info.packageName, info.inputType)
            ) {
                return null
            }
            bound
        } else {
            null
        }

        val pkg = root?.packageName?.toString() ?: activeBinding?.appPackage ?: return null
        if (pkg == packageName || !SystemGuards.isNavigationAllowed(focused.type, pkg, root)) return null

        val focusedInput = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focusedInput != null && (focusedInput.isPassword || SystemGuards.isSensitiveInputType(focusedInput.inputType))) {
            return null
        }

        val keyboardId = allWindows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.id
        return TargetWindow(
            windowId = focused.id,
            appPackage = pkg,
            keyboardWindowId = keyboardId,
            focusedEditor = focusedInput?.takeIf { it.isEditable },
            inputBinding = activeBinding,
        )
    }

    fun currentRootNode(): AccessibilityNodeInfo? {
        val target = currentTarget() ?: return null
        return windows.firstOrNull { it.id == target.windowId }?.root
    }
}
