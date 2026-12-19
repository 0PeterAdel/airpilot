package io.airpilot.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import io.airpilot.android.input.SystemGuards

/**
 * AirPilot's rootless Android Accessibility and IME bridge service.
 * Tracks the active non-sensitive app window, blocks password/system surfaces,
 * detects human touch takeover immediately, and manages session end notices.
 */
class ControlAccessibilityService : AccessibilityService() {
    data class TargetWindow(
        val windowId: Int,
        val appPackage: String,
        val inputType: Int = 0,
    )

    companion object {
        @Volatile
        var instance: ControlAccessibilityService? = null
            private set

        @Volatile
        var onStatusChanged: (() -> Unit)? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var endNoticeView: View? = null
    private val endNoticeRemover = Runnable { dismissEndAlert() }

    @Volatile
    private var focusedPackage: String? = null

    @Volatile
    private var focusedInputInfo: EditorInfo? = null

    @Volatile
    private var inputBridge: InputMethod? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        onStatusChanged?.invoke()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clearBinding()
        dismissEndAlert()
        instance = null
        onStatusChanged?.invoke()
        return false
    }

    override fun onInterrupt() {
        AgentForegroundService.active?.onHumanTouchTakeover()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            -> {
                val pkg = event.packageName?.toString()
                if (!pkg.isNullOrBlank()) focusedPackage = pkg
                AgentForegroundService.active?.onWindowStateChanged()
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> {
                AgentForegroundService.active?.onHumanTouchTakeover()
            }
        }
    }

    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            focusedInputInfo = attribute
        }

        override fun onFinishInput() {
            focusedInputInfo = null
            super.onFinishInput()
        }
    }.also { inputBridge = it }

    fun activeEditorInfo(target: TargetWindow): EditorInfo? {
        val info = focusedInputInfo ?: return null
        if (SystemGuards.isSensitiveInputType(info.inputType)) return null
        if (info.packageName != null && info.packageName != target.appPackage) return null
        return info
    }

    fun activeInputConnection(target: TargetWindow): InputConnection? {
        if (activeEditorInfo(target) == null) return null
        return inputBridge?.currentInputConnection
    }

    fun clearBinding() {
        focusedInputInfo = null
    }

    fun keepEndPill(pill: View, durationMs: Long) {
        dismissEndAlert()
        endNoticeView = pill
        handler.postDelayed(endNoticeRemover, durationMs)
    }

    fun dismissEndAlert() {
        handler.removeCallbacks(endNoticeRemover)
        val view = endNoticeView ?: return
        endNoticeView = null
        if (view.parent != null) {
            runCatching { getSystemService(WindowManager::class.java)?.removeViewImmediate(view) }
        }
    }

    fun currentTarget(): TargetWindow? {
        if (instance !== this) return null
        val activeWindow = windows.firstOrNull { it.isFocused || it.isActive }
            ?: return null
        val root = activeWindow.root
        val pkg = root?.packageName?.toString() ?: focusedPackage ?: return null
        if (pkg == packageName) return null
        if (!SystemGuards.isNavigationAllowed(activeWindow.type, pkg, root)) return null

        val inputNode = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (inputNode != null && (inputNode.isPassword || SystemGuards.isSensitiveInputType(inputNode.inputType))) {
            return null
        }
        return TargetWindow(
            windowId = activeWindow.id,
            appPackage = pkg,
            inputType = inputNode?.inputType ?: 0,
        )
    }

    fun currentRootNode(): AccessibilityNodeInfo? {
        if (instance !== this) return null
        val appWin = windows.firstOrNull {
            (it.isFocused || it.isActive) && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        return appWin?.root ?: rootInActiveWindow
    }
}
