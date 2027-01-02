// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import io.airpilot.android.agent.AppLauncher
import io.airpilot.android.input.SystemGuards
import io.airpilot.android.routines.RoutineRecorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong

/**
 * AirPilot's rootless Android Accessibility and IME bridge service.
 * Tracks the active non-sensitive app window, blocks password/system surfaces,
 * detects human touch takeover immediately, and manages session end notices.
 *
 * Supports Android 11–16 (API 30–36): uses Android 13+'s Accessibility InputMethod
 * bridge when running on API 33+ and falls back cleanly on Android 11–12.
 */
class ControlAccessibilityService : AccessibilityService() {
    data class TargetWindow(
        val windowId: Int,
        val appPackage: String,
        val inputType: Int = 0,
    ) {
        /** Compares window identity independent of IME inputType changes when focus moves. */
        fun sameWindow(other: TargetWindow?): Boolean =
            other != null && windowId == other.windowId && appPackage == other.appPackage
    }

    sealed class ScreenControlState {
        data class Accessible(val root: AccessibilityNodeInfo, val target: TargetWindow) : ScreenControlState()
        data class VisualOnly(val reason: String) : ScreenControlState()
        data class Blocked(val reason: String) : ScreenControlState()
    }

    internal sealed class WindowClassification {
        data class AccessibleWindow(val windowId: Int, val appPackage: String) : WindowClassification()
        data class VisualOnlyWindow(val reason: String) : WindowClassification()
        data class BlockedWindow(val reason: String) : WindowClassification()
    }

    internal data class WindowCandidate(
        val windowId: Int,
        val type: Int,
        val appPackage: String?,
        val isFocused: Boolean,
        val isActive: Boolean,
        val layer: Int,
        val hasRoot: Boolean,
        val isLargeOverlay: Boolean = false,
        val title: String? = null,
    )

    companion object {
        @Volatile
        var instance: ControlAccessibilityService? = null
            private set

        private val statusListeners = CopyOnWriteArraySet<() -> Unit>()

        private val SECURE_KEYBOARD_HINTS = listOf(
            "password",
            "كلمات المرور",
            "كلمة المرور",
            "كلمة السر",
            "secure keyboard",
            "لوحة مفاتيح آمنة",
            "pin keyboard",
        )

        private val BLOCKED_SYSTEM_TITLE_HINTS = listOf(
            "package installer",
            "permission",
            "airpilot",
        )

        fun addStatusListener(listener: () -> Unit) {
            statusListeners.add(listener)
        }

        fun removeStatusListener(listener: () -> Unit) {
            statusListeners.remove(listener)
        }

        private fun notifyStatusChanged() {
            statusListeners.forEach { listener -> runCatching { listener() } }
        }

        private fun isSecureKeyboardTitle(title: String?): Boolean {
            val lower = title?.trim()?.lowercase().orEmpty()
            if (lower.isEmpty()) return false
            return SECURE_KEYBOARD_HINTS.any { it in lower }
        }

        private fun isBlockedSystemTitle(title: String?): Boolean {
            val lower = title?.trim()?.lowercase().orEmpty()
            if (lower.isEmpty()) return false
            return BLOCKED_SYSTEM_TITLE_HINTS.any { it in lower }
        }

        internal fun classifyWindowCandidates(
            windows: List<WindowCandidate>,
            ownPackage: String,
            fallbackPackage: String?,
            fallbackWindowId: Int?,
            isKeyguardLocked: Boolean,
            imeSensitiveOrBlocked: Boolean = false,
        ): WindowClassification {
            if (isKeyguardLocked) return WindowClassification.BlockedWindow("keyguard_locked")
            if (imeSensitiveOrBlocked) return WindowClassification.BlockedWindow("sensitive_or_blocked_ime")

            if (windows.any {
                    it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                        (SystemGuards.isBlockedPackage(it.appPackage) || isSecureKeyboardTitle(it.title))
                }
            ) {
                return WindowClassification.BlockedWindow("secure_keyboard")
            }

            val allAppWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            if (allAppWindows.any { (it.isFocused || it.isActive) && SystemGuards.isBlockedPackage(it.appPackage) }) {
                return WindowClassification.BlockedWindow("blocked_app")
            }

            val appWindows = allAppWindows.filter { it.hasRoot }
            val chosen = appWindows.firstOrNull { it.isFocused && it.isActive }
                ?: appWindows.firstOrNull { it.isFocused }
                ?: appWindows.firstOrNull { it.isActive }
                ?: appWindows.maxByOrNull { it.layer }

            if (chosen != null) {
                val pkg = chosen.appPackage?.takeIf { it.isNotBlank() } ?: fallbackPackage
                return when {
                    pkg.isNullOrBlank() -> WindowClassification.BlockedWindow("unknown_app")
                    pkg == ownPackage -> WindowClassification.BlockedWindow("own_app")
                    SystemGuards.isBlockedPackage(pkg) -> WindowClassification.BlockedWindow("blocked_app")
                    else -> WindowClassification.AccessibleWindow(chosen.windowId, pkg)
                }
            }

            if (fallbackWindowId != null && !fallbackPackage.isNullOrBlank()) {
                return when {
                    fallbackPackage == ownPackage -> WindowClassification.BlockedWindow("own_app_fallback")
                    SystemGuards.isBlockedPackage(fallbackPackage) -> WindowClassification.BlockedWindow("blocked_fallback")
                    else -> WindowClassification.AccessibleWindow(fallbackWindowId, fallbackPackage)
                }
            }

            if (allAppWindows.any {
                    it.appPackage == ownPackage ||
                        SystemGuards.isBlockedPackage(it.appPackage) ||
                        isBlockedSystemTitle(it.title)
                }
            ) {
                return WindowClassification.BlockedWindow("unrooted_blocked_app")
            }

            if (windows.any {
                    it.type == AccessibilityWindowInfo.TYPE_SYSTEM &&
                        (it.isFocused || it.isActive || it.isLargeOverlay)
                }
            ) {
                return WindowClassification.BlockedWindow("system_overlay")
            }

            return WindowClassification.VisualOnlyWindow("no_app_accessibility_window")
        }

        /**
         * Selects the foreground [AccessibilityWindowInfo.TYPE_APPLICATION] window while
         * ignoring soft keyboards (`TYPE_INPUT_METHOD`), AirPilot's own overlays
         * (`TYPE_ACCESSIBILITY_OVERLAY`), and benign system bars (`TYPE_SYSTEM`).
         * Still blocks immediately on keyguard lock or blocked security windows.
         */
        internal fun selectForegroundAppWindow(
            windows: List<WindowCandidate>,
            ownPackage: String,
            fallbackPackage: String?,
            fallbackWindowId: Int?,
            isKeyguardLocked: Boolean,
        ): Pair<Int, String>? {
            return when (
                val result = classifyWindowCandidates(
                    windows = windows,
                    ownPackage = ownPackage,
                    fallbackPackage = fallbackPackage,
                    fallbackWindowId = fallbackWindowId,
                    isKeyguardLocked = isKeyguardLocked,
                )
            ) {
                is WindowClassification.AccessibleWindow -> result.windowId to result.appPackage
                is WindowClassification.VisualOnlyWindow,
                is WindowClassification.BlockedWindow,
                -> null
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var endNoticeView: View? = null
    private val endNoticeRemover = Runnable { dismissEndAlert() }
    @Volatile
    private var lastLoggedStateKey: String = ""

    @Volatile
    private var focusedPackage: String? = null

    @Volatile
    private var focusedInputInfo: EditorInfo? = null

    // Stored as Any? so ART on Android 11–12 (API 30–32) never resolves the API 33 InputMethod class.
    @Volatile
    private var inputBridge: Any? = null

    private val uiRevisionCounter = AtomicLong(0L)
    private val uiRevisionFlow = MutableStateFlow(0L)

    fun currentUiRevision(): Long = uiRevisionCounter.get()

    /**
     * Returns true when Android has loaded `CAPABILITY_CAN_TAKE_SCREENSHOT` for this service.
     * Guards upgrades from older builds on OEMs that defer capability refresh until rebind.
     */
    fun canTakeScreenshotNow(): Boolean = runCatching {
        val info = serviceInfo ?: return@runCatching false
        (info.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT) != 0
    }.getOrDefault(false)

    /**
     * Waits for an Accessibility window/content revision newer than [sinceRevision]
     * (and optionally a foreground package transition away from [expectPackageChangeFrom]),
     * then waits [minSettleMs] for the compositor to finish painting before capture.
     */
    suspend fun awaitUiSettle(
        sinceRevision: Long,
        expectPackageChangeFrom: String? = null,
        minSettleMs: Long = 70L,
        maxWaitMs: Long = 360L,
    ): Boolean {
        val changed = withTimeoutOrNull(maxWaitMs) {
            uiRevisionFlow.first { rev ->
                if (rev <= sinceRevision) return@first false
                if (expectPackageChangeFrom == null) return@first true
                val currentPkg = focusedPackage ?: currentTarget()?.appPackage
                currentPkg != null && currentPkg != expectPackageChangeFrom
            }
            true
        } ?: false
        if (changed && minSettleMs > 0L) {
            delay(minSettleMs)
        }
        return changed
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        runCatching { KeepAliveService.sync(applicationContext) }
        runCatching { AppLauncher.warmCacheAsync(applicationContext) }
        notifyStatusChanged()
    }

    override fun onRebind(intent: Intent?) {
        super.onRebind(intent)
        instance = this
        runCatching { KeepAliveService.sync(applicationContext) }
        notifyStatusChanged()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clearBinding()
        dismissEndAlert()
        if (instance === this) instance = null
        notifyStatusChanged()
        return true
    }

    override fun onDestroy() {
        clearBinding()
        dismissEndAlert()
        if (instance === this) instance = null
        notifyStatusChanged()
        super.onDestroy()
    }

    override fun onInterrupt() {
        AgentForegroundService.active?.onHumanTouchTakeover(fromTouchEvent = false)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (RoutineRecorder.isRecording) {
            RoutineRecorder.onAccessibilityEvent(this, event)
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            -> {
                val pkg = event.packageName?.toString()
                if (!pkg.isNullOrBlank()) focusedPackage = pkg
                uiRevisionFlow.value = uiRevisionCounter.incrementAndGet()
                AgentForegroundService.active?.onWindowStateChanged()
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                uiRevisionFlow.value = uiRevisionCounter.incrementAndGet()
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> {
                AgentForegroundService.active?.onHumanTouchTakeover(fromTouchEvent = true)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onCreateInputMethod(): InputMethod =
        Api33ImeHelper.create(
            service = this,
            onStart = { focusedInputInfo = it },
            onFinish = { focusedInputInfo = null },
        ).also { inputBridge = it }

    fun activeEditorInfo(target: TargetWindow): EditorInfo? {
        val info = focusedInputInfo ?: return null
        if (SystemGuards.isSensitiveInputType(info.inputType)) return null
        if (info.packageName != null && info.packageName != target.appPackage) return null
        return info
    }

    fun activeVisualOnlyEditorInfo(): EditorInfo? {
        val info = focusedInputInfo ?: return null
        if (SystemGuards.isSensitiveInputType(info.inputType)) return null
        if (SystemGuards.isBlockedPackage(info.packageName)) return null
        if (info.packageName == packageName) return null
        return info
    }

    fun commitImeText(target: TargetWindow, text: String, pressEnter: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val editor = activeEditorInfo(target) ?: return false
        val bridge = inputBridge ?: return false
        return Api33ImeHelper.commitText(bridge, editor, text, pressEnter)
    }

    fun commitImeTextVisualOnly(text: String, pressEnter: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (currentControlState() !is ScreenControlState.VisualOnly) return false
        val editor = activeVisualOnlyEditorInfo() ?: return false
        val bridge = inputBridge ?: return false
        return Api33ImeHelper.commitText(bridge, editor, text, pressEnter)
    }

    fun performImeKey(target: TargetWindow, normalizedKey: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val editor = activeEditorInfo(target) ?: return false
        val bridge = inputBridge ?: return false
        return Api33ImeHelper.performKey(bridge, editor, normalizedKey)
    }

    fun performImeKeyVisualOnly(normalizedKey: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (currentControlState() !is ScreenControlState.VisualOnly) return false
        val editor = activeVisualOnlyEditorInfo() ?: return false
        val bridge = inputBridge ?: return false
        return Api33ImeHelper.performKey(bridge, editor, normalizedKey)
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

    private fun logStateTransition(
        state: ScreenControlState,
        windowCount: Int,
        appWindowCount: Int,
        hasFallbackRoot: Boolean,
    ) {
        val stateKey = when (state) {
            is ScreenControlState.Accessible -> "Accessible(${state.target.appPackage})"
            is ScreenControlState.VisualOnly -> "VisualOnly(${state.reason})"
            is ScreenControlState.Blocked -> "Blocked(${state.reason})"
        }
        val key = "$stateKey|w=$windowCount|a=$appWindowCount|fb=$hasFallbackRoot"
        if (key == lastLoggedStateKey) return
        lastLoggedStateKey = key
        Log.i(
            "AirPilot",
            "ControlState -> $stateKey windows=$windowCount appWin=$appWindowCount rootActive=$hasFallbackRoot",
        )
    }

    private fun resolveControlState(): ScreenControlState {
        if (instance !== this) {
            return ScreenControlState.Blocked("service_unbound").also {
                logStateTransition(it, windowCount = 0, appWindowCount = 0, hasFallbackRoot = false)
            }
        }
        val isLocked = runCatching {
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrDefault(false)
        if (isLocked) {
            return ScreenControlState.Blocked("keyguard_locked").also {
                logStateTransition(it, windowCount = 0, appWindowCount = 0, hasFallbackRoot = false)
            }
        }

        val displayBounds = runCatching {
            getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds
        }.getOrNull()
        val displayWidth = displayBounds?.width()?.takeIf { it > 0 } ?: 1080
        val displayHeight = displayBounds?.height()?.takeIf { it > 0 } ?: 2400
        val displayArea = displayWidth.toLong() * displayHeight.toLong()

        val allWindows = runCatching { windows.orEmpty() }.getOrDefault(emptyList())
        val rootsById = HashMap<Int, AccessibilityNodeInfo>(allWindows.size)
        val candidates = ArrayList<WindowCandidate>(allWindows.size)
        var appWindowCount = 0
        for (w in allWindows) {
            val r = runCatching { w.root }.getOrNull()
            if (r != null) rootsById[w.id] = r
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) appWindowCount++
            val isLargeOverlay = if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                val rect = Rect()
                runCatching { w.getBoundsInScreen(rect) }
                val area = rect.width().coerceAtLeast(0).toLong() * rect.height().coerceAtLeast(0).toLong()
                rect.height() > displayHeight / 4 || area > displayArea / 5
            } else {
                false
            }
            candidates += WindowCandidate(
                windowId = w.id,
                type = w.type,
                appPackage = r?.packageName?.toString(),
                isFocused = w.isFocused,
                isActive = w.isActive,
                layer = w.layer,
                hasRoot = r != null,
                isLargeOverlay = isLargeOverlay,
                title = runCatching { w.title?.toString() }.getOrNull(),
            )
        }

        val fallbackRoot = runCatching { rootInActiveWindow }.getOrNull()
        val fallbackPkg = fallbackRoot?.packageName?.toString()?.takeIf { it.isNotBlank() } ?: focusedPackage
        val info = focusedInputInfo
        val imeSensitiveOrBlocked = info != null && (
            SystemGuards.isSensitiveInputType(info.inputType) ||
                SystemGuards.isBlockedPackage(info.packageName) ||
                info.packageName == packageName
            )
        val classification = classifyWindowCandidates(
            windows = candidates,
            ownPackage = packageName,
            fallbackPackage = fallbackPkg,
            fallbackWindowId = fallbackRoot?.windowId,
            isKeyguardLocked = false,
            imeSensitiveOrBlocked = imeSensitiveOrBlocked,
        )

        val state: ScreenControlState = when (classification) {
            is WindowClassification.BlockedWindow -> ScreenControlState.Blocked(classification.reason)
            is WindowClassification.VisualOnlyWindow -> ScreenControlState.VisualOnly(classification.reason)
            is WindowClassification.AccessibleWindow -> {
                val windowId = classification.windowId
                val pkg = classification.appPackage
                val root = rootsById[windowId] ?: fallbackRoot?.takeIf { it.windowId == windowId }
                when {
                    root == null -> ScreenControlState.Blocked("missing_root")
                    !SystemGuards.isNavigationAllowed(AccessibilityWindowInfo.TYPE_APPLICATION, pkg, root) ->
                        ScreenControlState.Blocked("nav_disallowed")
                    else -> {
                        val inputNode = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
                        if (inputNode != null && (inputNode.isPassword || SystemGuards.isSensitiveInputType(inputNode.inputType))) {
                            ScreenControlState.Blocked("sensitive_input")
                        } else {
                            ScreenControlState.Accessible(
                                root = root,
                                target = TargetWindow(
                                    windowId = windowId,
                                    appPackage = pkg,
                                    inputType = inputNode?.inputType ?: 0,
                                ),
                            )
                        }
                    }
                }
            }
        }
        logStateTransition(
            state = state,
            windowCount = allWindows.size,
            appWindowCount = appWindowCount,
            hasFallbackRoot = fallbackRoot != null,
        )
        return state
    }

    private fun resolveAppWindow(): Pair<AccessibilityNodeInfo, TargetWindow>? =
        (resolveControlState() as? ScreenControlState.Accessible)?.let { it.root to it.target }

    fun currentControlState(): ScreenControlState = resolveControlState()

    fun canControlScreen(): Boolean = resolveControlState() !is ScreenControlState.Blocked

    fun currentRootAndTarget(): Pair<AccessibilityNodeInfo, TargetWindow>? = resolveAppWindow()

    fun currentTarget(): TargetWindow? = resolveAppWindow()?.second

    fun currentRootNode(): AccessibilityNodeInfo? = resolveAppWindow()?.first

    /**
     * Isolated API 33+ helper class so Android 11–12 ART never verifies InputMethod symbols.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33ImeHelper {
        fun create(
            service: AccessibilityService,
            onStart: (EditorInfo) -> Unit,
            onFinish: () -> Unit,
        ): InputMethod = object : InputMethod(service) {
            override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
                super.onStartInput(attribute, restarting)
                onStart(attribute)
            }

            override fun onFinishInput() {
                onFinish()
                super.onFinishInput()
            }
        }

        fun commitText(bridge: Any, editor: EditorInfo, text: String, pressEnter: Boolean): Boolean {
            val conn = (bridge as? InputMethod)?.currentInputConnection ?: return false
            conn.commitText(text, 1, null)
            if (pressEnter) {
                dispatchEnter(conn, editor)
            }
            return true
        }

        fun performKey(bridge: Any, editor: EditorInfo, normalizedKey: String): Boolean {
            val conn = (bridge as? InputMethod)?.currentInputConnection ?: return false
            return when (normalizedKey) {
                "enter", "return", "submit", "search" -> dispatchEnter(conn, editor)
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

        private fun dispatchEnter(
            conn: InputMethod.AccessibilityInputConnection,
            editor: EditorInfo,
        ): Boolean {
            val action = editor.imeOptions and EditorInfo.IME_MASK_ACTION
            if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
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
}
