// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.agent

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.airpilot.android.accessibility.CoordinateMapper
import io.airpilot.android.accessibility.UiElement
import io.airpilot.android.accessibility.UiTreeExtractor
import io.airpilot.android.capture.FrameCapturer
import io.airpilot.android.input.GestureDispatcher
import io.airpilot.android.input.SafeTextEditor
import io.airpilot.android.memory.FactSource
import io.airpilot.android.memory.MemoryEngine
import io.airpilot.android.memory.MemoryText
import io.airpilot.android.notifications.AirPilotNotificationListener
import io.airpilot.android.overlay.OverlayManager
import io.airpilot.android.providers.NetworkQualityMonitor
import io.airpilot.android.providers.ProviderConfig
import io.airpilot.android.providers.SpeedProfile
import io.airpilot.android.providers.VisionProvider
import io.airpilot.android.routines.RoutineDatabase
import io.airpilot.android.routines.RoutineExecutor
import io.airpilot.android.routines.RoutineMatcher
import io.airpilot.android.routines.SavedRoutine
import io.airpilot.android.safety.OnDeviceSafetyGate
import io.airpilot.android.scheduler.LockPolicy
import io.airpilot.android.scheduler.ScheduleCalculator
import io.airpilot.android.scheduler.ScheduleType
import io.airpilot.android.scheduler.ScheduledTask
import io.airpilot.android.scheduler.ScheduledTaskDatabase
import io.airpilot.android.scheduler.TaskScheduler
import io.airpilot.android.service.ControlAccessibilityService
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device Android Agent Brain.
 * Coordinates ScreenCapturer + UiTreeExtractor + AppLauncher + LoopDetector +
 * OnDeviceSafetyGate + GestureDispatcher + SafeTextEditor for both Smart Vision
 * Mode (multi-provider) and Gemini Live Mode (real-time tool calls).
 */
class AgentOrchestrator(
    private val service: ControlAccessibilityService,
    private val screenBounds: Rect,
    private val capturer: FrameCapturer,
    private val overlay: OverlayManager,
    private val gestures: GestureDispatcher,
    private val config: ProviderConfig,
    private val onSpeak: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val memory: MemoryEngine? = null,
    private val onPostActionFramePush: suspend (settledAtMs: Long) -> Long? = { null },
    private val networkMonitor: NetworkQualityMonitor? = null,
    private val runtimeContextBlock: String = "",
    private val onCapture: (suspend (String) -> Pair<Boolean, String>)? = null,
    private val onScrollSchedule: ((AgentAction.Swipe?) -> Unit)? = null,
) {
    data class ActionOutcome(
        val ok: Boolean,
        val detail: String,
        val terminal: Boolean = false,
        val mutatesScreen: Boolean = true,
        val refreshRequired: Boolean = false,
        val effectObserved: Boolean = false,
    )

    private val main = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    private val liveLoopDetector = LoopDetector()
    private var previousLiveScreen: LiveScreen? = null
    private var liveImageHash: Long? = null
    private var namedDestination: String? = null
    private var pendingEffect: PendingEffect? = null
    private data class PendingEffect(val action: AgentAction, val before: LiveScreen, val control: UiElement?)
    private val captureRequest = java.util.concurrent.atomic.AtomicReference<String?>(null)
    private val periodicRequested = AtomicBoolean(false)
    private val recentFastLock = Any()
    private var recentFastKey: String? = null
    private var recentFastDetail: String = ""
    private var recentFastObserved = false
    private var recentFastAtMs: Long = 0L
    private val liveMemoryLock = Any()
    private var liveCurrentTask: String = ""
    private var liveActiveApp: String? = null
    private var liveLastOutcome: String = ""
    private val liveLearnedSteps = mutableListOf<String>()
    @Volatile private var latestElements: List<UiElement> = emptyList()
    @Volatile private var lastUiFingerprint: String = ""
    @Volatile private var lastSkillPackage: String = ""
    @Volatile private var lastMemoryHintPackage: String = ""

    fun latestUiFingerprint(): String = lastUiFingerprint

    /**
     * Tracks each finalized Gemini Live user utterance for automatic episode/playbook learning
     * and immediately stores explicit "remember that ..." / "افتكر إن ..." preferences.
     */
    fun onLiveUserUtterance(utterance: String) {
        val clean = utterance.trim()
        captureRequest.set(CaptureCommands.match(clean))
        namedDestination = ActionEvidence.namedDestination(clean)
        pendingEffect = null
        periodicRequested.set(ScrollPlanner.periodicRequest(clean))
        if (clean.length < 3) return
        flushLiveMemory()
        val mem = if (config.memoryEnabled) memory else null
        if (mem != null) {
            val rememberBody = MemoryText.parseRememberCommand(clean)
            if (rememberBody != null) {
                runCatching {
                    val saved = mem.addFact(rememberBody, source = FactSource.USER, pinned = true, category = "preference")
                    if (saved != null) announce("Remembered: ${saved.text}")
                }
                return
            }
        }
        synchronized(liveMemoryLock) {
            lastMemoryHintPackage = ""
            liveCurrentTask = clean
            liveActiveApp = null
            liveLastOutcome = ""
            liveLearnedSteps.clear()
        }
    }

    fun discardLiveTask() = synchronized(liveMemoryLock) {
        liveCurrentTask = ""
        liveLearnedSteps.clear()
        liveLastOutcome = ""
        liveActiveApp = null
    }

    /** Persists the latest live-voice task and its successful tool chain as an episode/playbook. */
    fun flushLiveMemory() {
        val task: String
        val app: String?
        val outcome: String
        val steps: List<String>
        synchronized(liveMemoryLock) {
            if (liveCurrentTask.length < 3 || liveLearnedSteps.isEmpty()) {
                liveCurrentTask = ""
                liveLearnedSteps.clear()
                return
            }
            task = liveCurrentTask
            app = liveActiveApp
            outcome = liveLastOutcome.ifBlank { "Completed" }
            steps = liveLearnedSteps.toList()
            liveCurrentTask = ""
            liveActiveApp = null
            liveLastOutcome = ""
            liveLearnedSteps.clear()
        }
        recordMemory(
            task = task,
            outcome = outcome,
            appPackage = app,
            steps = steps,
            success = true,
            matchedPlaybookIds = emptyList(),
        )
    }

    private fun recordLiveStep(action: AgentAction, detail: String, activePkg: String?) {
        if (action is AgentAction.SaveMemory || action is AgentAction.RecallMemory || action is AgentAction.ForgetMemory) return
        // Don't turn dictated content or a sensitive screen into a reusable navigation hint.
        if (MemoryText.isSensitivePackage(activePkg) || action is AgentAction.TypeText ||
            action is AgentAction.TapAndType || action is AgentAction.ReplyNotification || action is AgentAction.RunSteps) {
            discardLiveTask()
            return
        }
        val pkg = activePkg?.takeIf { it.isNotBlank() && it != "unknown" && it != service.packageName }
        synchronized(liveMemoryLock) {
            if (liveCurrentTask.isEmpty()) return
            if (pkg != null) {
                liveActiveApp = pkg
            }
            if (liveLearnedSteps.size < 8) {
                liveLearnedSteps += summarizeStep(action, detail)
            }
            liveLastOutcome = detail.take(100)
        }
    }

    internal fun beginLiveRequest() {
        synchronized(recentFastLock) { recentFastKey = null }
        namedDestination = null
        pendingEffect = null
        captureRequest.set(null)
        periodicRequested.set(false)
    }

    private fun recordFastPathExecution(action: AgentAction, detail: String, observed: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val key = LiveTranscriptFastPath.canonicalKey(action) ?: return
        synchronized(recentFastLock) {
            recentFastKey = key
            recentFastDetail = detail
            recentFastObserved = observed
            recentFastAtMs = nowMs
        }
    }

    internal fun checkRecentFastPathHit(action: AgentAction, nowMs: Long = System.currentTimeMillis()): String? {
        val key = LiveTranscriptFastPath.canonicalKey(action) ?: return null
        return synchronized(recentFastLock) {
            if (recentFastKey == key && nowMs - recentFastAtMs < LiveTranscriptFastPath.COOLDOWN_MS) {
                recentFastKey = null
                recentFastDetail
            } else {
                null
            }
        }
    }

    suspend fun executeFastPathAction(action: AgentAction): ActionOutcome {
        val preRev = service.currentUiRevision()
        val prePkg = service.currentTarget()?.appPackage
        val before = readLiveScreen()
        val outcome = executeAction(action)
        if (outcome.mutatesScreen) {
            val appSwitch = expectsAppSwitch(action)
            service.awaitUiSettle(
                sinceRevision = preRev,
                expectPackageChangeFrom = if (appSwitch) prePkg else null,
                minSettleMs = if (appSwitch) 45L else 55L,
                maxWaitMs = if (appSwitch) 360L else 280L,
            )
            updateLiveImage()
            previousLiveScreen = readLiveScreen()
        }
        val observed = outcome.ok && (outcome.effectObserved || previousLiveScreen?.let {
            outcome.mutatesScreen && ActionEvidence.observed(action, before, it)
        } == true)
        if (outcome.ok) recordFastPathExecution(action, outcome.detail, observed)
        if (observed) recordLiveStep(action, outcome.detail, previousLiveScreen?.app) else discardLiveTask()
        return outcome.copy(effectObserved = observed)
    }

    fun cancel() {
        cancelled.set(true)
        main.post { overlay.confirm.dismiss() }
    }

    fun isCancelled(): Boolean = cancelled.get()

    fun refreshUiElements(): List<UiElement> {
        val snap = service.currentRootAndTarget()
        val extracted = UiTreeExtractor.extract(snap?.first, screenBounds.width(), screenBounds.height())
        latestElements = extracted
        val pkg = snap?.second?.appPackage ?: "unknown"
        lastUiFingerprint = LoopDetector.fingerprint(pkg, extracted)
        return extracted
    }

    suspend fun runSmartVisionTask(
        task: String,
        provider: VisionProvider,
        thinkingProvider: VisionProvider? = null,
    ): String {
        val capture = CaptureCommands.match(task)
        captureRequest.set(capture)
        if (capture != null) return executeAction(AgentAction.DeviceShortcut(capture)).detail
        val rememberBody = MemoryText.parseRememberCommand(task)
        if (rememberBody != null && memory != null) {
            val saved = memory.addFact(rememberBody, source = FactSource.USER, pinned = false)
            val msg = if (saved != null) "Remembered: ${saved.text}" else "Skipped sensitive note for safety"
            announce(msg)
            if (config.speakReplies) onSpeak(msg)
            return msg
        }

        namedDestination = ActionEvidence.namedDestination(task)
        val instant = InstantCommands.match(task)
        if (instant != null) {
            onStatus("Instant command…")
            for (action in instant) {
                val res = executeAction(action)
                if (!res.ok) return res.detail
            }
            return if (task.any { it in 'ء'..'ي' }) "بعت الأمر للتطبيق" else "Command dispatched"
        }

        val initialApp = service.currentTarget()?.appPackage
        val recalled = if (config.memoryEnabled) memory?.recall(task, initialApp) else null
        val memoryBlock = recalled?.toFencedBlock().orEmpty()
        val matchedPlaybooks = recalled?.playbooks?.map { it.id }.orEmpty()

        val loopDetector = LoopDetector()
        val history = mutableListOf<String>()
        val learnedSteps = mutableListOf<String>()
        var lastApp = initialApp
        var consecutiveFailures = 0
        var lastLoopWarning: String? = null
        var lastActionCompletedMs = System.currentTimeMillis()
        var rechecking = false
        for (step in 1..config.maxSteps) {
            if (cancelled.get()) {
                recordMemory(task, "Stopped", lastApp, learnedSteps, success = false, matchedPlaybooks)
                return "Stopped"
            }
            val useThinking = thinkingProvider != null && (consecutiveFailures >= 2 || lastLoopWarning != null)
            onStatus(if (useThinking) "Thinking deeply ($step/${config.maxSteps})…" else "Step $step/${config.maxSteps}…")

            val controlState = service.currentControlState()
            val isVisualOnly = controlState is ControlAccessibilityService.ScreenControlState.VisualOnly
            val target = (controlState as? ControlAccessibilityService.ScreenControlState.Accessible)?.target
            val pkg = when {
                target != null -> target.appPackage
                isVisualOnly -> "visual_only"
                else -> "unknown"
            }
            if (pkg != "unknown") lastApp = pkg
            val elements = if (isVisualOnly) {
                latestElements = emptyList()
                lastUiFingerprint = ""
                emptyList()
            } else {
                refreshUiElements()
            }
            val uiTable = if (isVisualOnly) {
                "Accessibility UI tree is unavailable for this foreground app (visual-only mode). Read the screenshot and use tap(x, y), long_press(x, y), scroll, or swipe on the 0..1000 grid. To type, tap the input box with tap(x, y) first, then call type_text."
            } else {
                UiTreeExtractor.formatTable(elements, screenBounds.width(), screenBounds.height())
            }
            val preferTextFirst = config.speedProfile == SpeedProfile.DATA_SAVER ||
                (config.speedProfile == SpeedProfile.AUTO && networkMonitor?.isSlowNetwork() == true)
            val useTextFirst = !isVisualOnly && preferTextFirst && !InstantCommands.refersToScreen(task) && !rechecking &&
                consecutiveFailures == 0 &&
                !useThinking &&
                UiTreeExtractor.assessConfidence(pkg, elements) == UiTreeExtractor.TreeConfidence.HIGH
            val screenshotBytes = if (useTextFirst) {
                null
            } else {
                val frame = capturer.captureFreshFrame(afterMs = lastActionCompletedMs, timeoutMs = 1_350L)
                frame?.takeIf { it.timestampMs >= lastActionCompletedMs && !it.isBlankBlack }?.jpeg
            }
            val memBlockWithRuntime = buildString {
                if (runtimeContextBlock.isNotBlank()) {
                    appendLine(runtimeContextBlock)
                    appendLine()
                }
                if (memoryBlock.isNotBlank()) append(memoryBlock)
            }.trim()

            val prompt = PromptBuilder.buildTurnPrompt(
                task = task,
                step = step,
                maxSteps = config.maxSteps,
                activeApp = pkg,
                uiTable = uiTable,
                history = history,
                memoryBlock = memBlockWithRuntime,
                loopWarning = lastLoopWarning,
                appSkill = if (isVisualOnly) null else AppSkillsRegistry.skillFor(pkg),
                lowBandwidthHint = useTextFirst,
            )

            val activeProvider = if (useThinking) thinkingProvider!! else provider
            val plan = try {
                activeProvider.planStep(PromptBuilder.SMART_VISION_SYSTEM_PROMPT, prompt, screenshotBytes)
            } catch (e: Exception) {
                val msg = "Provider error: ${e.message ?: e.javaClass.simpleName}"
                recordMemory(task, msg, lastApp, learnedSteps, success = false, matchedPlaybooks)
                return msg
            }

            if (cancelled.get()) {
                recordMemory(task, "Stopped", lastApp, learnedSteps, success = false, matchedPlaybooks)
                return "Stopped"
            }
            if (plan.actions.isEmpty()) {
                val msg = "No executable action returned"
                recordMemory(task, msg, lastApp, learnedSteps, success = false, matchedPlaybooks)
                return msg
            }

            val actions = plan.beforeNextObservation()
            val plannedView = LiveScreen(pkg, target?.windowId ?: -1, elements, visualOnly = isVisualOnly)
            rechecking = false
            var turnHadFailure = false
            var lastActionSig = ""
            for (planned in actions) {
                if (cancelled.get()) {
                    recordMemory(task, "Stopped", lastApp, learnedSteps, success = false, matchedPlaybooks)
                    return "Stopped"
                }
                val preRev = service.currentUiRevision()
                val prePkg = service.currentTarget()?.appPackage
                val action = if (planned.needsLiveTarget() || planned is AgentAction.OpenApp ||
                    (planned is AgentAction.Swipe && planned.reveal)) {
                    readLiveScreen().resolve(planned, namedDestination, plannedView)
                } else planned
                val outcome = executeAction(action)
                lastActionSig = actionSignature(action)
                history += "${action.typeName} -> ${if (outcome.ok) "ok" else "failed"} (${outcome.detail})"
                if (outcome.ok && action !is AgentAction.Wait && !action.isResponse()) {
                    learnedSteps += summarizeStep(action, outcome.detail)
                }
                if (outcome.terminal) {
                    recordMemory(task, outcome.detail, lastApp, learnedSteps, success = outcome.ok, matchedPlaybooks)
                    return outcome.detail
                }
                if (!outcome.ok) {
                    rechecking = false
                    lastActionCompletedMs = System.currentTimeMillis()
                    turnHadFailure = true
                    break
                }
                if (outcome.mutatesScreen) {
                    val appSwitch = expectsAppSwitch(action)
                    service.awaitUiSettle(
                        sinceRevision = preRev,
                        expectPackageChangeFrom = if (appSwitch) prePkg else null,
                        minSettleMs = 60L,
                        maxWaitMs = if (appSwitch) 750L else 240L,
                    )
                    lastActionCompletedMs = System.currentTimeMillis()
                    history += "Command dispatched. Verify the requested result on the next screen before replying."
                    break
                } else if (action is AgentAction.Wait) {
                    lastActionCompletedMs = System.currentTimeMillis()
                    rechecking = true
                    break
                } else {
                    delay(25L)
                }
            }
            consecutiveFailures = if (turnHadFailure) consecutiveFailures + 1 else 0
            val postElements = refreshUiElements()
            val postPkg = service.currentTarget()?.appPackage ?: pkg
            lastLoopWarning = loopDetector.observe(lastActionSig, postPkg, postElements).warning
        }
        val msg = "Reached max steps (${config.maxSteps})"
        recordMemory(task, msg, lastApp, learnedSteps, success = false, matchedPlaybooks)
        return msg
    }

    private fun summarizeStep(action: AgentAction, detail: String): String = when (action) {
        is AgentAction.OpenApp -> "open_app:${action.query.take(30)}"
        is AgentAction.OpenSettings -> "open_settings:${action.section.take(24)}"
        is AgentAction.FindAndTap -> "find_and_tap:${action.label.take(40)}"
        is AgentAction.TapAndType -> "tap_and_type:${action.label.take(24)}"
        is AgentAction.SearchInApp -> "search_in_app:${action.app.take(20)}"
        is AgentAction.ScrollToText -> "scroll_to_text:${action.label.take(24)}"
        is AgentAction.DeviceShortcut -> "device_shortcut:${action.kind}"
        is AgentAction.TapElement -> detail.take(60)
        is AgentAction.TypeText -> "type_text"
        is AgentAction.Swipe -> "swipe"
        is AgentAction.PressKey -> action.typeName
        else -> action.typeName
    }

    private fun actionSignature(action: AgentAction): String = when (action) {
        is AgentAction.OpenApp -> "open_app:${action.query}"
        is AgentAction.FindAndTap -> "find_and_tap:${action.label}"
        is AgentAction.TapAndType -> "tap_and_type:${action.label}"
        is AgentAction.SearchInApp -> "search_in_app:${action.app}:${action.query}"
        is AgentAction.ScrollToText -> "scroll_to_text:${action.label}:${action.direction}"
        is AgentAction.DeviceShortcut -> "device_shortcut:${action.kind}:${action.value}"
        is AgentAction.TapElement -> "tap_element:${action.elementId}"
        is AgentAction.TapPoint -> "tap:${action.normX.toInt() / 20},${action.normY.toInt() / 20}"
        is AgentAction.Swipe -> "swipe:${if (action.reveal) "reveal" else if (action.toY < action.fromY) "down" else if (action.toY > action.fromY) "up" else if (action.toX < action.fromX) "left" else "right"}"
        else -> action.typeName
    }

    private fun recordMemory(
        task: String,
        outcome: String,
        appPackage: String?,
        steps: List<String>,
        success: Boolean,
        matchedPlaybookIds: List<String>,
    ) {
        val mem = if (config.memoryEnabled) memory else null
        if (mem == null) return
        runCatching {
            mem.recordTask(
                task = task,
                outcome = outcome,
                appPackage = appPackage,
                steps = steps,
                success = success,
                matchedPlaybookIds = matchedPlaybookIds,
            )
        }
    }

    private fun readLiveScreen(): LiveScreen {
        return when (val state = service.currentControlState()) {
            is ControlAccessibilityService.ScreenControlState.Accessible -> {
                val root = state.root
                val target = state.target
                val elements = UiTreeExtractor.extract(root, screenBounds.width(), screenBounds.height())
                val app = target.appPackage
                val window = target.windowId.takeIf { it == root.windowId } ?: -1
                latestElements = if (window < 0) emptyList() else elements
                lastUiFingerprint = LoopDetector.fingerprint(app, latestElements)
                LiveScreen(app, window, latestElements, visualOnly = false)
            }
            is ControlAccessibilityService.ScreenControlState.VisualOnly -> {
                latestElements = emptyList()
                lastUiFingerprint = ""
                LiveScreen("visual_only", -1, emptyList(), visualOnly = true)
            }
            is ControlAccessibilityService.ScreenControlState.Blocked -> {
                latestElements = emptyList()
                lastUiFingerprint = ""
                LiveScreen("unknown", -1, emptyList(), visualOnly = false)
            }
        }
    }

    private suspend fun updateLiveImage() {
        liveImageHash = onPostActionFramePush(System.currentTimeMillis())
    }

    private fun staleTarget(mutated: Boolean = false) = ActionOutcome(
        false, "Screen changed or target is ambiguous. Check the new UI and choose a unique target before retrying.",
        mutatesScreen = mutated, refreshRequired = true,
    )

    private fun visualOnlyTreeHint(actionName: String) = ActionOutcome(
        ok = false,
        detail = "Accessibility UI tree is unavailable for this foreground app (visual-only mode). Use tap(x, y) or long_press(x, y) with the visible center coordinates from the screenshot (0..1000 grid) instead of $actionName.",
        mutatesScreen = false,
        refreshRequired = true,
    )

    private suspend fun executeLiveAction(action: AgentAction): ActionOutcome {
        val current = readLiveScreen()
        if (action.needsLiveTarget() && current.window < 0) {
            if (!current.visualOnly) return staleTarget()
            if (!action.canRunVisualOnly()) return visualOnlyTreeHint(action.typeName)
        }
        return executeAction(current.resolve(action, namedDestination, previousLiveScreen), live = true)
    }

    suspend fun executeLiveToolCall(name: String, args: JSONObject): JSONObject {
        val planned = ActionParser.parseToolCall(name, args)
            ?: return JSONObject().put("ok", false).put("error", "Unsupported tool or invalid args: $name")
        val before = readLiveScreen()
        val beforeVisualHash = capturer.latestFrame()?.visualHash
        val action = before.resolve(planned, namedDestination, previousLiveScreen)
        val fastHit = checkRecentFastPathHit(action)
        if (fastHit != null) {
            var screen = before
            if (previousLiveScreen != screen) {
                updateLiveImage()
                screen = readLiveScreen()
            }
            previousLiveScreen = screen
            val table = screen.visibleTable(expectsAppSwitch(action) || action is AgentAction.Swipe)
            val uiSummary = UiTreeExtractor.formatTable(table, screenBounds.width(), screenBounds.height())
            return JSONObject()
                .put("ok", true)
                .put("detail", "Gesture or command already dispatched locally. Verify the result before reporting success.")
                .put("frame_queued", liveImageHash != null)
                .put("action", action.typeName)
                .put("fast_path_dedup", true)
                .put("ui_table_sampled", table.size < screen.elements.size)
                .put("effect_observed", recentFastObserved)
                .put("active_app", screen.app)
                .put("status_scope", "tool_only")
                .put("ui_elements", uiSummary)
        }
        val preRev = service.currentUiRevision()
        val prePkg = service.currentTarget()?.appPackage
        val control = if (action is AgentAction.TapPoint) findElementNearNormalized(action.normX, action.normY)
            else ActionEvidence.target(action, before)
        val outcome = when {
            action.needsLiveTarget() && before.window < 0 && !before.visualOnly -> staleTarget()
            action.needsLiveTarget() && before.visualOnly && !action.canRunVisualOnly() -> visualOnlyTreeHint(action.typeName)
            else -> executeAction(action, live = true)
        }
        val appSwitch = expectsAppSwitch(action)
        if (outcome.mutatesScreen) {
            if (before.visualOnly) {
                delay(if (appSwitch) 360L else 240L)
            } else {
                service.awaitUiSettle(
                    sinceRevision = preRev,
                    expectPackageChangeFrom = if (appSwitch) prePkg else null,
                    minSettleMs = if (appSwitch) 110L else 55L,
                    maxWaitMs = if (appSwitch) 460L else 280L,
                )
            }
        }
        val inspect = action is AgentAction.Wait
        val needsImage = inspect || outcome.mutatesScreen || outcome.refreshRequired || !outcome.ok
        if (needsImage) updateLiveImage()
        var screen = readLiveScreen()
        if (!needsImage && previousLiveScreen != screen) liveImageHash = null
        fun hasVisualChange(): Boolean =
            beforeVisualHash != null && beforeVisualHash != 0L &&
                liveImageHash != null && liveImageHash != 0L &&
                liveImageHash != beforeVisualHash
        if (outcome.mutatesScreen) {
            pendingEffect = if (outcome.ok) PendingEffect(action, before, control) else null
        }
        val attempt = pendingEffect.takeIf { outcome.mutatesScreen || inspect }
        fun hasEvidence() = outcome.ok && (outcome.effectObserved ||
            (attempt != null && ActionEvidence.observed(attempt.action, attempt.before, screen, attempt.control)))
        if (outcome.ok && outcome.mutatesScreen && action.needsLiveTarget() && before.visualOnly &&
            !hasVisualChange() && !cancelled.get()) {
            delay(200L)
            updateLiveImage()
            screen = readLiveScreen()
        } else if (outcome.ok && outcome.mutatesScreen && action.needsLiveTarget() && !hasEvidence() &&
            screen.window == before.window && !cancelled.get()) {
            // A list transition can finish after the first callback. Read again, never tap again.
            delay(150L)
            val settled = readLiveScreen()
            if (settled != screen) {
                updateLiveImage()
                screen = readLiveScreen()
            }
        }
        val visualChanged = hasVisualChange()
        val observed = hasEvidence()
        previousLiveScreen = screen
        val refreshed = screen.elements
        val activePkg = screen.app
        if (observed && attempt != null) {
            pendingEffect = null
            recordLiveStep(attempt.action, if (inspect) "Observed control change" else outcome.detail, activePkg)
        } else if (!outcome.ok || outcome.mutatesScreen && !observed) {
            discardLiveTask()
        }
        val obs = if (outcome.mutatesScreen) {
            liveLoopDetector.observe(actionSignature(action), activePkg, refreshed)
        } else {
            LoopDetector.Observation(screenChanged = true, unchangedStreak = 0, repeatedActionStreak = 0)
        }
        val expanded = inspect || !outcome.ok || action is AgentAction.Swipe || appSwitch
        val table = screen.visibleTable(expanded)
        val uiSummary = UiTreeExtractor.formatTable(table, screenBounds.width(), screenBounds.height())
        val skillHint = if (activePkg != lastSkillPackage) {
            lastSkillPackage = activePkg
            AppSkillsRegistry.skillFor(activePkg)
        } else {
            null
        }
        val mem = if (config.memoryEnabled) memory else null
        val memoryHint = if (mem != null && activePkg != lastMemoryHintPackage && activePkg != "unknown" && activePkg != "visual_only") {
            lastMemoryHintPackage = activePkg
            val task = synchronized(liveMemoryLock) { liveCurrentTask }
            runCatching { mem.recallForApp(activePkg, task) }.getOrDefault("")
        } else {
            ""
        }
        Log.i(
            "AirPilot",
            "Tool $name ok=${outcome.ok} visualOnly=${screen.visualOnly} app=$activePkg elements=${refreshed.size} frameQueued=${liveImageHash != null} visualChanged=$visualChanged observed=$observed",
        )
        return JSONObject()
            .put("action", action.typeName)
            .put("attempted", outcome.mutatesScreen)
            .put("ok", outcome.ok)
            .put("detail", outcome.detail)
            .put("active_app", activePkg)
            .put("ui_tree_changed", screen.changedSince(before))
            .put("status_scope", "tool_only")
            .put("visible_elements_count", refreshed.size)
            .put("ui_table_sampled", table.size < refreshed.size)
            .apply {
                if (needsImage) {
                    put("frame_queued", liveImageHash != null)
                    if (liveImageHash == null) {
                        if (capturer.lastFrameWasBlack) {
                            put("frame_black", true)
                            put("capture_mode", capturer.captureKind)
                            put(
                                "capture_warning",
                                "Captured screen pixels are completely black (Android FLAG_SECURE, OEM screen-share privacy, or single-app MediaProjection). Do NOT claim the screen is black when ui_elements below lists controls; read and act from ui_elements, and briefly mention that screen pixels are protected.",
                            )
                        } else if (capturer.lastCaptureError != null) {
                            put("capture_error", capturer.lastCaptureError)
                            put("capture_mode", capturer.captureKind)
                        }
                    }
                }
                if (action is AgentAction.Swipe && action.reveal) {
                    val anchor = screen.continuedAnchor(before, action.anchorId)
                    if (anchor != null) put("current_anchor_id", anchor.id)
                    put("navigation_hint", "Compare the caption, media and boundaries with the previous view. Continue the same item until its controls appear. Use the new IDs.")
                }
                if (outcome.refreshRequired || !outcome.ok) put("recheck_target", true)
                put("effect_observed", observed)
                if (screen.visualOnly) {
                    put("accessibility_mode", "visual_only")
                    put("visual_changed", visualChanged)
                    if (outcome.ok && outcome.mutatesScreen) {
                        if (visualChanged) {
                            put(
                                "verification",
                                "Screen pixels changed after gesture in visual-only mode. Check the fresh screenshot to verify the requested result.",
                            )
                        } else {
                            put(
                                "verification",
                                "Gesture was dispatched in visual-only mode, but screen pixels look unchanged. Check the fresh screenshot and adjust tap(x, y) coordinates if needed.",
                            )
                            put("recheck_target", true)
                        }
                    } else if (outcome.mutatesScreen || attempt != null) {
                        put(
                            "verification",
                            if (observed) "Observed this step only. Verify the requested goal."
                            else "No verified effect. Inspect once. Do not claim success or repeat a possible submission.",
                        )
                        if (!observed) put("recheck_target", true)
                    }
                    put(
                        "grounding_note",
                        "Accessibility UI tree is unavailable for this foreground app (visual-only mode). Read everything from the fresh screenshot and use tap(x, y), long_press(x, y), scroll, or swipe on the 0..1000 grid (do NOT call find_and_tap or tap_element). To type, tap the input box with tap(x, y) first, then call type_text.",
                    )
                } else {
                    if (outcome.mutatesScreen || attempt != null) {
                        put(
                            "verification",
                            if (observed) "Observed this step only. Verify the requested goal."
                            else "No verified effect. Inspect once. Do not claim success or repeat a possible submission.",
                        )
                        if (!observed) put("recheck_target", true)
                    }
                    if (refreshed.size <= 2) {
                        put("grounding_note", "Sparse labels give no loading status. Read the image or request inspect_screen for detail.")
                    }
                }
                if (!skillHint.isNullOrBlank()) put("app_skill", skillHint)
                if (memoryHint.isNotBlank()) put("memory_hint", memoryHint)
                if (!obs.warning.isNullOrBlank()) put("loop_warning", obs.warning)
            }
            .put("ui_elements", uiSummary)
    }

    private fun expectsAppSwitch(action: AgentAction): Boolean =
        action is AgentAction.OpenApp ||
            action is AgentAction.OpenSettings ||
            action is AgentAction.WebSearch ||
            action is AgentAction.OpenUrl ||
            action is AgentAction.SearchInApp ||
            (action is AgentAction.DeviceShortcut && action.kind.lowercase() in setOf("set_timer", "set_alarm", "open_dialer")) ||
            (action is AgentAction.PressKey && action.key.equals("home", ignoreCase = true))

    /** Only explicitly named, unique destinations may use the local row shortcut. */
    internal fun visibleDestination(text: String): String? {
        val label = ActionEvidence.namedDestination(text) ?: return null
        val screen = readLiveScreen()
        val el = screen.uniqueLabel(label) ?: return null
        if (screen.window < 0 || el.editable || el.scrollable || el.checked != null ||
            OnDeviceSafetyGate.isRiskyText(el.label)) return null
        return el.label
    }

    private suspend fun activate(
        element: UiElement,
        longPress: Boolean,
        target: ControlAccessibilityService.TargetWindow?,
    ): ActionOutcome {
        val (root, liveTarget) = service.currentRootAndTarget() ?: return staleTarget()
        if (target == null || !target.sameWindow(liveTarget) || cancelled.get()) return staleTarget()
        if (UiTreeExtractor.isTargetSensitive(root, screenBounds.width(), screenBounds.height(), element)) {
            return staleTarget()
        }
        val inBounds = element.centerX in 1 until screenBounds.width() &&
            element.centerY in 1 until screenBounds.height()
        val underHud = overlay.isOverHudPill(element.centerX.toFloat(), element.centerY.toFloat())
        if (inBounds && !underHud) {
            val tapped = gestures.tap(element.centerX.toFloat(), element.centerY.toFloat(), longPress)
            if (tapped) {
                return ActionOutcome(true, "Control tapped")
            }
        }
        val activation = UiTreeExtractor.activate(root, screenBounds.width(), screenBounds.height(), element, longPress) {
            !cancelled.get() && target.sameWindow(service.currentTarget())
        }
        val accepted = when (activation) {
            UiTreeExtractor.Activation.STALE -> return staleTarget()
            UiTreeExtractor.Activation.ACCEPTED -> {
                gestures.moveCursorOnly(element.centerX.toFloat(), element.centerY.toFloat())
                true
            }
            UiTreeExtractor.Activation.USE_GESTURE -> {
                if (!inBounds || cancelled.get() || !target.sameWindow(service.currentTarget())) return staleTarget()
                gestures.tap(element.centerX.toFloat(), element.centerY.toFloat(), longPress)
            }
        }
        return ActionOutcome(accepted, if (accepted) "Control action dispatched" else "Control did not accept the action")
    }

    suspend fun executeAction(action: AgentAction, live: Boolean = false): ActionOutcome {
        if (cancelled.get()) return ActionOutcome(false, "Cancelled", mutatesScreen = false)
        val target = service.currentTarget()

        // Evaluate the actual control label using the current session policy.
        val matchedFindElement = if (action is AgentAction.FindAndTap) {
            val fresh = if (!live && latestElements.isEmpty()) refreshUiElements() else latestElements
            AppLauncher.findBestElement(action.label, fresh)
                ?: if (live) null else AppLauncher.findBestElement(action.label, refreshUiElements())
        } else null

        val labelForSafety = when (action) {
            is AgentAction.FindAndTap -> matchedFindElement?.label ?: action.label
            is AgentAction.TapElement -> latestElements.firstOrNull { it.id == action.elementId }?.label
            is AgentAction.TapPoint -> findElementNearNormalized(action.normX, action.normY)?.label
            else -> null
        }
        val typedText = (action as? AgentAction.TypeText)?.text

        val verdict = OnDeviceSafetyGate.evaluate(
            actionType = action.typeName,
            targetPackage = target?.appPackage,
            targetLabel = labelForSafety,
            typedText = typedText,
            confirmationsEnabled = config.confirmationsEnabled,
        )

        when (verdict.decision) {
            OnDeviceSafetyGate.Decision.DENY -> {
                announce("Blocked: ${verdict.reason}")
                return ActionOutcome(false, "Denied: ${verdict.reason}", mutatesScreen = false)
            }
            OnDeviceSafetyGate.Decision.CONFIRM -> {
                val summary = describeAction(action, labelForSafety)
                val approved = overlay.confirm.ask(summary, verdict.reason)
                if (!approved || cancelled.get()) {
                    announce("Cancelled by user")
                    return ActionOutcome(false, "User declined confirmation", mutatesScreen = false)
                }
                val stillSame = if (target == null) {
                    service.currentTarget() == null
                } else {
                    target.sameWindow(service.currentTarget())
                }
                if (!stillSame) return staleTarget()
                if (action is AgentAction.TapPoint) {
                    refreshUiElements()
                    if (findElementNearNormalized(action.normX, action.normY)?.label != labelForSafety) return staleTarget()
                }
            }
            OnDeviceSafetyGate.Decision.ALLOW -> Unit
        }

        return when (action) {
            is AgentAction.OpenApp -> {
                val preferredPkg = if (config.memoryEnabled) {
                    runCatching { memory?.preferredPackageFor(action.query) }.getOrNull()
                } else null
                val (ok, detail) = AppLauncher.openApp(service, action.query, preferredPackage = preferredPkg)
                if (!ok) {
                    val liveScreen = readLiveScreen()
                    if (liveScreen.window >= 0 && !LiveScreen.isHomeLauncherPackage(liveScreen.app)) {
                        val onScreen = liveScreen.matchVisibleTarget(action.query)
                        if (onScreen != null) {
                            val tapVerdict = OnDeviceSafetyGate.evaluate(
                                actionType = "find_and_tap",
                                targetPackage = liveScreen.app,
                                targetLabel = onScreen.label,
                                confirmationsEnabled = config.confirmationsEnabled,
                            )
                            if (enforceVerdict(tapVerdict, "Tap \"${onScreen.label}\"")) {
                                return activate(onScreen, false, service.currentTarget())
                            }
                            return ActionOutcome(false, "Blocked or declined: ${tapVerdict.reason}", mutatesScreen = false)
                        }
                    }
                    if (liveScreen.visualOnly) {
                        return ActionOutcome(
                            false,
                            "$detail (Current foreground app is in visual-only mode; if \"${action.query}\" is a visible chat or item on screen, call tap(x, y) with its center coordinates from the screenshot.)",
                            mutatesScreen = false,
                        )
                    }
                }
                ActionOutcome(ok, detail, mutatesScreen = ok)
            }
            is AgentAction.SaveMemory -> {
                val mem = if (config.memoryEnabled) memory else null
                if (mem == null) {
                    return ActionOutcome(false, "On-device memory is disabled in settings", mutatesScreen = false)
                }
                var savedFact = false
                var savedPref = false
                if (action.preferredAlias.isNotBlank() && action.preferredPackage.isNotBlank()) {
                    savedPref = mem.recordPreferredApp(action.preferredAlias, action.preferredPackage) != null
                }
                if (action.fact.isNotBlank()) {
                    savedFact = mem.addFact(
                        rawText = action.fact,
                        source = FactSource.LEARNED,
                        pinned = action.pinned,
                        category = action.category,
                    ) != null
                }
                if (!savedFact && !savedPref) {
                    ActionOutcome(false, "Skipped sensitive or invalid memory item for safety", mutatesScreen = false)
                } else {
                    announce("Memory updated")
                    val summary = buildString {
                        if (savedFact) append("Saved memory (${action.category})")
                        if (savedFact && savedPref) append(" + ")
                        if (savedPref) append("preferred app ${action.preferredAlias} -> ${action.preferredPackage}")
                    }
                    ActionOutcome(true, summary, mutatesScreen = false)
                }
            }
            is AgentAction.RecallMemory -> {
                val mem = if (config.memoryEnabled) memory else null
                if (mem == null) {
                    return ActionOutcome(false, "On-device memory is disabled in settings", mutatesScreen = false)
                }
                val found = mem.searchMemory(action.query)
                val text = if (found.isEmpty) "No matching memories stored yet." else found.toFencedBlock()
                ActionOutcome(true, text, mutatesScreen = false)
            }
            is AgentAction.ForgetMemory -> {
                val mem = if (config.memoryEnabled) memory else null
                if (mem == null) {
                    return ActionOutcome(false, "On-device memory is disabled in settings", mutatesScreen = false)
                }
                val removed = mem.forgetMatching(action.query)
                val msg = if (removed > 0) "Removed $removed memory item(s)" else "No matching memory found to forget"
                ActionOutcome(true, msg, mutatesScreen = false)
            }
            is AgentAction.ScheduleTask -> {
                val db = ScheduledTaskDatabase(service)
                val type = ScheduleType.fromId(action.scheduleType)
                val parsedTime = ScheduleCalculator.parseTimeOfDay(action.timeOfDay)
                val hour = parsedTime?.first ?: 8
                val minute = parsedTime?.second ?: 0
                val now = System.currentTimeMillis()
                val triggerOverride = if (type == ScheduleType.ONCE && action.delayMinutes > 0) {
                    now + action.delayMinutes * 60_000L
                } else {
                    0L
                }
                val base = ScheduledTask(
                    title = action.title,
                    prompt = action.prompt,
                    scheduleType = type,
                    triggerAtMs = triggerOverride,
                    intervalMinutes = action.intervalMinutes.coerceIn(
                        ScheduledTask.MIN_INTERVAL_MINUTES,
                        ScheduledTask.MAX_INTERVAL_MINUTES,
                    ),
                    hourOfDay = hour,
                    minuteOfHour = minute,
                    daysMask = ScheduleCalculator.parseDaysMask(action.daysOfWeek),
                    lockPolicy = LockPolicy.fromId(action.lockPolicy),
                    requireWifi = action.requireWifi,
                    minBatteryPct = action.minBatteryPct.coerceIn(0, 100),
                )
                val nextMs = ScheduleCalculator.computeNextTriggerMs(base, now)
                val saved = base.copy(triggerAtMs = nextMs)
                db.upsert(saved)
                TaskScheduler.scheduleTask(service, saved)
                val badge = ScheduleCalculator.formatScheduleBadge(saved, isArabic = false)
                val eta = ScheduleCalculator.formatCountdown(saved.triggerAtMs, now, isArabic = false)
                val exact = if (TaskScheduler.canScheduleExactAlarms(service)) "exact" else "inexact"
                announce("Scheduled: ${saved.title}")
                ActionOutcome(
                    true,
                    "Scheduled '${saved.title}' ($badge, $eta, lock=${saved.lockPolicy.id}, $exact)",
                    mutatesScreen = false,
                )
            }
            is AgentAction.ListScheduledTasks -> {
                val db = ScheduledTaskDatabase(service)
                val tasks = db.listAll()
                if (tasks.isEmpty()) {
                    ActionOutcome(true, "No scheduled tasks saved yet.", mutatesScreen = false)
                } else {
                    val now = System.currentTimeMillis()
                    val summary = tasks.joinToString("\n") { t ->
                        val badge = ScheduleCalculator.formatScheduleBadge(t, isArabic = false)
                        val eta = if (t.enabled) ScheduleCalculator.formatCountdown(t.triggerAtMs, now, isArabic = false) else "paused"
                        "- ${t.title} [$badge · $eta · lock=${t.lockPolicy.id} · last=${t.lastStatus.id}]"
                    }
                    ActionOutcome(true, summary, mutatesScreen = false)
                }
            }
            is AgentAction.CancelScheduledTask -> {
                val db = ScheduledTaskDatabase(service)
                val q = action.query.trim().lowercase()
                val matches = db.listAll().filter {
                    it.id.equals(q, ignoreCase = true) ||
                        it.title.lowercase().contains(q) ||
                        it.prompt.lowercase().contains(q)
                }
                matches.forEach {
                    TaskScheduler.cancelTask(service, it.id)
                    db.delete(it.id)
                }
                val msg = if (matches.isNotEmpty()) {
                    "Cancelled ${matches.size} scheduled task(s)"
                } else {
                    "No matching scheduled task found for '${action.query}'"
                }
                ActionOutcome(true, msg, mutatesScreen = false)
            }
            is AgentAction.RunRoutine -> {
                val db = RoutineDatabase(service)
                val match = RoutineMatcher.findMatch(action.query, db.listAll())
                if (match == null) {
                    ActionOutcome(false, "No saved routine matching '${action.query}'", mutatesScreen = false)
                } else {
                    val report = RoutineExecutor.executeSync(service, match)
                    announce("Routine: ${match.name}")
                    ActionOutcome(report.ok, report.summary, mutatesScreen = report.ok)
                }
            }
            is AgentAction.SaveRoutine -> {
                val db = RoutineDatabase(service)
                val saved = SavedRoutine(
                    name = action.name,
                    triggerPhrases = action.triggerPhrases,
                    steps = action.steps,
                )
                db.upsert(saved)
                announce("Saved routine: ${saved.name}")
                ActionOutcome(true, "Saved routine '${saved.name}' (${saved.steps.size} steps)", mutatesScreen = false)
            }
            is AgentAction.ListRoutines -> {
                val list = RoutineDatabase(service).listAll()
                if (list.isEmpty()) {
                    ActionOutcome(true, "No saved routines yet.", mutatesScreen = false)
                } else {
                    val text = list.joinToString("\n") { r -> "- ${r.emoji} ${r.name} (${r.steps.size} steps, run ${r.runCount}x)" }
                    ActionOutcome(true, text, mutatesScreen = false)
                }
            }
            is AgentAction.DeleteRoutine -> {
                val db = RoutineDatabase(service)
                val match = RoutineMatcher.findMatch(action.query, db.listAll())
                if (match != null && db.delete(match.id)) {
                    ActionOutcome(true, "Deleted routine '${match.name}'", mutatesScreen = false)
                } else {
                    ActionOutcome(false, "No saved routine matching '${action.query}'", mutatesScreen = false)
                }
            }
            is AgentAction.ListNotifications -> {
                if (!AirPilotNotificationListener.isEnabled(service)) {
                    return ActionOutcome(
                        false,
                        "Notification access unavailable. Use the requested app directly if the target is clear.",
                        mutatesScreen = false,
                    )
                }
                val items = AirPilotNotificationListener.listActive(action.appFilter)
                if (items.isEmpty()) {
                    ActionOutcome(true, "No matching active notifications.", mutatesScreen = false)
                } else {
                    val summary = items.joinToString("\n") { n ->
                        val sender = n.conversationTitle.ifBlank { n.title }.ifBlank { n.appName }
                        "[${n.id}] ${n.appName} · $sender: ${n.text} (replyable=${n.canReply})"
                    }
                    ActionOutcome(true, summary, mutatesScreen = false)
                }
            }
            is AgentAction.ReplyNotification -> {
                if (!AirPilotNotificationListener.isEnabled(service)) {
                    return ActionOutcome(
                        false,
                        "Notification access unavailable. Use the requested app directly if the target is clear.",
                        mutatesScreen = false,
                    )
                }
                val (ok, detail) = AirPilotNotificationListener.replyTo(service, action.target, action.message)
                if (ok) announce(detail)
                ActionOutcome(ok, detail, mutatesScreen = false)
            }
            is AgentAction.DismissNotification -> {
                if (!AirPilotNotificationListener.isEnabled(service)) {
                    return ActionOutcome(
                        false,
                        "Notification access unavailable. Use the requested app directly if the target is clear.",
                        mutatesScreen = false,
                    )
                }
                val (ok, detail) = AirPilotNotificationListener.dismiss(action.target)
                ActionOutcome(ok, detail, mutatesScreen = false)
            }
            is AgentAction.ListApps -> {
                val list = AppLauncher.listInstalledAppsSummary(service, action.filter)
                ActionOutcome(true, list, mutatesScreen = false)
            }
            is AgentAction.OpenSettings -> {
                val (ok, detail) = AppLauncher.openSettings(service, action.section)
                ActionOutcome(ok, detail, mutatesScreen = ok)
            }
            is AgentAction.WebSearch -> {
                val (ok, detail) = AppLauncher.openWebSearch(service, action.query)
                ActionOutcome(ok, detail, mutatesScreen = ok)
            }
            is AgentAction.OpenUrl -> {
                val (ok, detail) = AppLauncher.openSafeUrl(service, action.url)
                ActionOutcome(ok, detail, mutatesScreen = ok)
            }
            is AgentAction.FindAndTap -> {
                val el = matchedFindElement
                    ?: return ActionOutcome(false, "No visible control matching \"${action.label}\"", mutatesScreen = false)
                activate(el, action.longPress, target)
            }
            is AgentAction.TapAndType -> executeTapAndType(action, live)
            is AgentAction.SearchInApp -> executeSearchInApp(action, live)
            is AgentAction.ScrollToText -> executeScrollToText(action, live)
            is AgentAction.RunSteps -> executeRunSteps(action, live)
            is AgentAction.DeviceShortcut -> {
                if (action.kind in CaptureCommands.kinds) {
                    val requested = captureRequest.get()
                    if (onCapture == null || requested != action.kind || !captureRequest.compareAndSet(requested, null)) {
                        return ActionOutcome(false, "No matching interactive capture request.", mutatesScreen = false)
                    }
                    if (target == null && action.kind != CaptureCommands.STOP) {
                        return ActionOutcome(false, "Protected screen or no active app.", mutatesScreen = false)
                    }
                    val (ok, detail) = onCapture.invoke(action.kind)
                    return ActionOutcome(ok, detail, mutatesScreen = false, effectObserved = ok)
                }
                if (action.kind == "stop_auto_scroll") {
                    periodicRequested.set(false)
                    onScrollSchedule?.invoke(null)
                    return ActionOutcome(true, "Periodic scrolling off", mutatesScreen = false)
                }
                val (ok, detail) = AppLauncher.executeDeviceShortcut(service, action.kind, action.value, action.label)
                ActionOutcome(ok, detail, mutatesScreen = ok)
            }
            is AgentAction.TapElement -> {
                val el = latestElements.firstOrNull { it.id == action.elementId }
                    ?: return ActionOutcome(false, "Element #${action.elementId} not found", mutatesScreen = false)
                activate(el, action.longPress, target)
            }
            is AgentAction.TapPoint -> {
                val (px, py) = CoordinateMapper.norm1000ToScreen(
                    action.normX,
                    action.normY,
                    screenBounds.width(),
                    screenBounds.height(),
                )
                if (overlay.isOverHudPill(px, py)) {
                    return ActionOutcome(
                        false,
                        "Target point is covered by AirPilot HUD pill; choose an uncovered coordinate.",
                        mutatesScreen = false,
                    )
                }
                when (val state = service.currentControlState()) {
                    is ControlAccessibilityService.ScreenControlState.Blocked -> return staleTarget()
                    is ControlAccessibilityService.ScreenControlState.Accessible -> {
                        if (target != null && !target.sameWindow(state.target)) return staleTarget()
                    }
                    is ControlAccessibilityService.ScreenControlState.VisualOnly -> Unit
                }
                val ok = gestures.tap(px, py, longPress = action.longPress)
                ActionOutcome(ok, if (ok) "Gesture dispatched" else "Tap gesture was cancelled or rejected by Android")
            }
            is AgentAction.Swipe -> {
                val periodic = action.intervalSeconds > 0
                if (periodic && (onScrollSchedule == null || !periodicRequested.getAndSet(false))) {
                    return ActionOutcome(false, "Periodic scrolling requires an explicit Live request.", mutatesScreen = false)
                }
                val repeats = if (periodic) 1 else action.count.coerceIn(1, 10)
                var done = 0
                for (i in 0 until repeats) {
                    if (cancelled.get()) {
                        return ActionOutcome(false, "Cancelled after $done/$repeats scrolls", mutatesScreen = done > 0)
                    }
                    val preRev = service.currentUiRevision()
                    val state = service.currentControlState()
                    val validTarget = when (state) {
                        is ControlAccessibilityService.ScreenControlState.Blocked -> false
                        is ControlAccessibilityService.ScreenControlState.Accessible -> target == null || target.sameWindow(state.target)
                        is ControlAccessibilityService.ScreenControlState.VisualOnly -> target == null
                    }
                    if (!validTarget) return staleTarget(done > 0)
                    val ok = dispatchSwipe(action, if (action.measured) refreshUiElements() else emptyList())
                    if (!ok) {
                        return ActionOutcome(false, "Swipe failed after $done/$repeats gestures", mutatesScreen = true)
                    }
                    done++
                    if (i < repeats - 1) {
                        // Let RecyclerView / feed settle cleanly between consecutive flings.
                        service.awaitUiSettle(sinceRevision = preRev, minSettleMs = 150L, maxWaitMs = 340L)
                    }
                }
                if (periodic && action.count > 1) {
                    onScrollSchedule?.invoke(action)
                    return ActionOutcome(true, "First swipe dispatched. Up to ${action.count - 1} more, ${action.intervalSeconds}s apart.")
                }
                val detail = "Dispatched $done/$repeats gestures. Check the visible content for movement."
                ActionOutcome(true, detail, mutatesScreen = true)
            }
            is AgentAction.TypeText -> {
                if (target == null) {
                    return when (service.currentControlState()) {
                        is ControlAccessibilityService.ScreenControlState.VisualOnly -> {
                            val committed = service.commitImeTextVisualOnly(action.text, action.pressEnter)
                            if (committed) {
                                ActionOutcome(
                                    true,
                                    "Typed via Accessibility IME in visual-only mode. Verify text in the fresh screenshot.",
                                    mutatesScreen = true,
                                    effectObserved = false,
                                )
                            } else {
                                ActionOutcome(
                                    false,
                                    "No focused keyboard input yet. Tap the text input box with tap(x, y) first to open the keyboard, then call type_text.",
                                    mutatesScreen = false,
                                    refreshRequired = true,
                                )
                            }
                        }
                        else -> ActionOutcome(false, "No editable target window", mutatesScreen = false)
                    }
                }
                val res = SafeTextEditor.typeTextVerified(
                    service = service,
                    target = target,
                    text = action.text,
                    pressEnter = action.pressEnter,
                    tapToFocus = { x, y -> gestures.tap(x, y, longPress = false) },
                )
                ActionOutcome(
                    ok = res.ok,
                    detail = res.detail,
                    mutatesScreen = true,
                    effectObserved = res.verified,
                    refreshRequired = !res.ok,
                )
            }
            is AgentAction.PressKey -> handlePressKey(action.key, target)
            is AgentAction.Highlight -> {
                val (px, py) = CoordinateMapper.norm1000ToScreen(action.normX, action.normY, screenBounds.width(), screenBounds.height())
                main.post { overlay.highlight(px, py, label = action.label) }
                ActionOutcome(true, "Highlighted", mutatesScreen = false)
            }
            is AgentAction.ShowAnswer -> {
                main.post { overlay.showAnswer(action.title, action.text) }
                ActionOutcome(true, action.text, mutatesScreen = false)
            }
            is AgentAction.Wait -> {
                delay(action.ms)
                ActionOutcome(true, if (action.ms == 0L) "Screen inspection" else "Wait complete", mutatesScreen = false)
            }
            is AgentAction.Say -> {
                announce(action.message)
                if (config.speakReplies) onSpeak(action.message)
                ActionOutcome(true, action.message, mutatesScreen = false)
            }
            is AgentAction.Done -> {
                announce(action.summary)
                if (config.speakReplies) onSpeak(action.summary)
                ActionOutcome(true, action.summary, terminal = true, mutatesScreen = false)
            }
        }
    }

    private suspend fun executeTapAndType(action: AgentAction.TapAndType, live: Boolean): ActionOutcome {
        val currentTarget = service.currentTarget()
        val elements = if (live) latestElements else latestElements.ifEmpty { refreshUiElements() }
        val genericHints = setOf(
            "input", "search", "field", "text", "textbox", "edit", "entry",
            "message", "type a message", "write a message", "reply", "comment", "chat", "compose",
            "رساله", "مراسله", "اكتب رساله", "اكتب", "تعليق", "رد", "بحث", "البحث", "حقل", "نص", "كتابه",
        )
        val normLabel = AppLauncher.normalizeText(action.label)
        val editableElements = elements.filter { it.editable }
        val el = AppLauncher.findBestElement(action.label, editableElements)
            ?: AppLauncher.findBestElement(action.label, elements)
            ?: (if (live) null else AppLauncher.findBestElement(action.label, refreshUiElements()))
            ?: run {
                val pool = latestElements.ifEmpty { elements }
                if (normLabel in genericHints || pool.count { it.editable } == 1) {
                    pool.firstOrNull { it.editable && it.focused }
                        ?: pool.singleOrNull { it.editable }
                        ?: if (!live) pool.firstOrNull { it.editable } else null
                } else null
            }
            ?: return ActionOutcome(false, "No visible control matching \"${action.label}\"", mutatesScreen = false)

        // Safety gate step 1: check target control before tapping.
        val tapVerdict = OnDeviceSafetyGate.evaluate(
            actionType = "find_and_tap",
            targetPackage = currentTarget?.appPackage,
            targetLabel = el.label,
            confirmationsEnabled = config.confirmationsEnabled,
        )
        if (!enforceVerdict(tapVerdict, "Tap \"${el.label}\"")) {
            return ActionOutcome(false, "Blocked or declined: ${tapVerdict.reason}", mutatesScreen = false)
        }

        val preRev = service.currentUiRevision()
        val focus = activate(el, false, currentTarget)
        if (!focus.ok) return focus
        service.awaitUiSettle(sinceRevision = preRev, minSettleMs = 80L, maxWaitMs = 280L)

        // Safety gate step 2: check text payload before typing.
        val postTarget = service.currentTarget()
            ?: return ActionOutcome(false, "No editable target window after tapping \"${el.label}\"")
        if (live && postTarget.appPackage != currentTarget?.appPackage) return staleTarget(mutated = true)
        val typeVerdict = OnDeviceSafetyGate.evaluate(
            actionType = "type_text",
            targetPackage = postTarget.appPackage,
            typedText = action.text,
            confirmationsEnabled = config.confirmationsEnabled,
        )
        if (!enforceVerdict(typeVerdict, "Type \"${action.text.take(40)}\"")) {
            return ActionOutcome(false, "Blocked or declined: ${typeVerdict.reason}", mutatesScreen = live)
        }
        if (live && !postTarget.sameWindow(service.currentTarget())) return staleTarget(mutated = true)
        val res = SafeTextEditor.typeTextVerified(
            service = service,
            target = postTarget,
            text = action.text,
            pressEnter = action.pressEnter,
            preferredBounds = Rect(el.left, el.top, el.right, el.bottom),
            alreadyTapped = true,
            tapToFocus = { x, y -> gestures.tap(x, y, longPress = false) },
        )
        return ActionOutcome(
            ok = res.ok,
            detail = if (res.ok) "Tapped \"${el.label}\" and typed verified text" else "Could not type into \"${el.label}\": ${res.detail}",
            mutatesScreen = true,
            effectObserved = res.verified,
            refreshRequired = !res.ok,
        )
    }

    private suspend fun executeSearchInApp(action: AgentAction.SearchInApp, live: Boolean): ActionOutcome {
        if (action.app.isNotBlank()) {
            AppLauncher.buildAppSearchDeepLink(action.app, action.query)?.let { spec ->
                val (ok, detail) = AppLauncher.openDeepLink(service, spec)
                return ActionOutcome(ok, detail, mutatesScreen = ok)
            }
            val preRev = service.currentUiRevision()
            val prePkg = service.currentTarget()?.appPackage
            val (opened, openDetail) = AppLauncher.openApp(service, action.app)
            if (!opened) return ActionOutcome(false, openDetail, mutatesScreen = false)
            service.awaitUiSettle(
                sinceRevision = preRev,
                expectPackageChangeFrom = prePkg,
                minSettleMs = 150L,
                maxWaitMs = 950L,
            )
        }

        val elements = refreshUiElements()
        val searchCtrl = AppLauncher.findSearchControl(elements)
            ?: return ActionOutcome(
                false,
                if (action.app.isNotBlank()) "Opened ${action.app} but could not locate Search bar" else "Could not locate Search bar on screen",
            )

        val currentTarget = service.currentTarget()
        val typeVerdict = OnDeviceSafetyGate.evaluate(
            actionType = "type_text",
            targetPackage = currentTarget?.appPackage,
            typedText = action.query,
            confirmationsEnabled = config.confirmationsEnabled,
        )
        if (!enforceVerdict(typeVerdict, "Search \"${action.query.take(40)}\"")) {
            return ActionOutcome(false, "Blocked or declined: ${typeVerdict.reason}", mutatesScreen = false)
        }

        val tapRev = service.currentUiRevision()
        val focus = activate(searchCtrl, false, currentTarget)
        if (!focus.ok) return focus
        service.awaitUiSettle(sinceRevision = tapRev, minSettleMs = 80L, maxWaitMs = 300L)

        var target = service.currentTarget()
            ?: return ActionOutcome(false, "Lost active window after tapping Search")
        if (live && target.appPackage != currentTarget?.appPackage) return staleTarget(mutated = true)
        if (SafeTextEditor.typeText(service, target, action.query, pressEnter = true)) {
            return ActionOutcome(true, "Searched for \"${action.query}\"")
        }
        // Tapping a Search icon often reveals a separate editable input; retry once on it.
        val refreshed = refreshUiElements()
        val editNode = refreshed.firstOrNull { it.editable && it.focused }
            ?: refreshed.firstOrNull { it.editable }
            ?: return ActionOutcome(false, "Tapped Search but no editable field appeared")
        val retryRev = service.currentUiRevision()
        gestures.tap(editNode.centerX.toFloat(), editNode.centerY.toFloat(), longPress = false)
        service.awaitUiSettle(sinceRevision = retryRev, minSettleMs = 70L, maxWaitMs = 260L)
        target = service.currentTarget()
            ?: return ActionOutcome(false, "Lost active window after focusing search input")
        if (live && target.appPackage != currentTarget?.appPackage) return staleTarget(mutated = true)
        val ok = SafeTextEditor.typeText(service, target, action.query, pressEnter = true)
        return ActionOutcome(ok, if (ok) "Searched for \"${action.query}\"" else "Could not submit search query")
    }

    private suspend fun dispatchSwipe(action: AgentAction.Swipe, elements: List<UiElement>): Boolean {
        val width = screenBounds.width()
        val height = screenBounds.height()
        val move = ScrollPlanner.resolve(action, elements, width, height)
        val (sx, sy) = CoordinateMapper.norm1000ToScreen(move.fromX, move.fromY, width, height)
        val (ex, ey) = CoordinateMapper.norm1000ToScreen(move.toX, move.toY, width, height)
        return gestures.swipe(sx, sy, ex, ey, move.durationMs, move.measured)
    }

    suspend fun periodicStep(action: AgentAction.Swipe): Boolean {
        val before = readLiveScreen()
        if (before.window < 0 && !before.visualOnly) return false
        val beforeHash = capturer.latestFrame()?.visualHash ?: 0L
        val revision = service.currentUiRevision()
        val result = executeAction(action.copy(count = 1, intervalSeconds = 0), live = true)
        if (!result.ok) return false
        if (before.visualOnly) {
            delay(240L)
        } else {
            service.awaitUiSettle(sinceRevision = revision, minSettleMs = 110L, maxWaitMs = 340L)
        }
        updateLiveImage()
        val after = readLiveScreen()
        previousLiveScreen = after
        if (before.visualOnly && after.visualOnly) {
            val afterHash = liveImageHash ?: 0L
            return beforeHash != 0L && afterHash != 0L && afterHash != beforeHash
        }
        return after.app == before.app && after.window == before.window && after.changedSince(before)
    }

    private suspend fun executeScrollToText(action: AgentAction.ScrollToText, live: Boolean): ActionOutcome {
        val move = AgentAction.Swipe.scroll(action.direction.lowercase())
        val initialTarget = service.currentTarget()
        var previous: List<UiElement>? = null
        for (attempt in 0..action.maxSwipes) {
            if (cancelled.get()) return ActionOutcome(false, "Cancelled", mutatesScreen = false)
            if (initialTarget == null || !initialTarget.sameWindow(service.currentTarget())) return staleTarget(attempt > 0)
            val elements = refreshUiElements()
            val found = AppLauncher.findBestElement(action.label, elements)
            if (found != null) {
                return if (!action.tapWhenFound) {
                    ActionOutcome(true, "Found \"${found.label}\" (#${found.id})", mutatesScreen = attempt > 0)
                } else {
                    val tap = AgentAction.FindAndTap(found.label)
                    if (live) executeLiveAction(tap) else executeAction(tap)
                }
            }
            if (attempt < action.maxSwipes) {
                val preRev = service.currentUiRevision()
                if (elements.isEmpty() || elements == previous) {
                    return ActionOutcome(false, "No new accessible labels. Inspect the image before continuing.",
                        mutatesScreen = attempt > 0, refreshRequired = true)
                }
                previous = elements
                if (!dispatchSwipe(move, elements)) {
                    return ActionOutcome(false, "Scroll interrupted. Recheck location.")
                }
                service.awaitUiSettle(sinceRevision = preRev, minSettleMs = 100L, maxWaitMs = 320L)
            }
        }
        return ActionOutcome(false, "Could not find \"${action.label}\" after ${action.maxSwipes} swipes")
    }

    private suspend fun executeRunSteps(action: AgentAction.RunSteps, live: Boolean): ActionOutcome {
        val summary = mutableListOf<String>()
        var mutated = false
        for (step in action.steps.take(4)) {
            if (cancelled.get()) return ActionOutcome(false, "Cancelled", mutatesScreen = mutated)
            if (step is AgentAction.RunSteps) continue
            if (step.isResponse()) {
                return ActionOutcome(false, "Review the current screen before responding.", mutatesScreen = mutated)
            }
            val preRev = service.currentUiRevision()
            val prePkg = service.currentTarget()?.appPackage
            val res = if (live) executeLiveAction(step) else executeAction(step)
            summary += "${step.typeName}:${if (res.ok) "ok" else "fail"}"
            if (res.mutatesScreen) mutated = true
            if (res.terminal) {
                return ActionOutcome(res.ok, res.detail, terminal = true, mutatesScreen = mutated)
            }
            if (!res.ok) {
                return res.copy(detail = "${res.detail} [after ${summary.joinToString(", ")}]", mutatesScreen = mutated)
            }
            if (res.mutatesScreen) {
                val appSwitch = expectsAppSwitch(step)
                service.awaitUiSettle(
                    sinceRevision = preRev,
                    expectPackageChangeFrom = if (appSwitch) prePkg else null,
                    minSettleMs = 60L,
                    maxWaitMs = if (appSwitch) 750L else 240L,
                )
            }
        }
        return ActionOutcome(true, "Completed ${summary.joinToString(", ")}", mutatesScreen = mutated)
    }

    private suspend fun enforceVerdict(verdict: OnDeviceSafetyGate.Verdict, summary: String): Boolean =
        when (verdict.decision) {
            OnDeviceSafetyGate.Decision.DENY -> {
                announce("Blocked: ${verdict.reason}")
                false
            }
            OnDeviceSafetyGate.Decision.CONFIRM -> {
                val approved = overlay.confirm.ask(summary, verdict.reason)
                if (!approved || cancelled.get()) {
                    announce("Cancelled by user")
                    false
                } else {
                    true
                }
            }
            OnDeviceSafetyGate.Decision.ALLOW -> true
        }

    private fun handlePressKey(rawKey: String, target: ControlAccessibilityService.TargetWindow?): ActionOutcome {
        return when (rawKey.lowercase()) {
            "back", "esc", "escape" -> {
                val ok = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                ActionOutcome(ok, "Pressed Back")
            }
            "home" -> {
                val ok = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                ActionOutcome(ok, "Pressed Home")
            }
            "app_drawer", "spotlight" -> {
                val ok = runCatching {
                    val home = service.packageManager.resolveActivity(
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                        0,
                    )
                    val pkg = home?.activityInfo?.packageName ?: return@runCatching false
                    service.startActivity(
                        Intent(Intent.ACTION_ALL_APPS).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    true
                }.getOrDefault(false)
                ActionOutcome(ok, if (ok) "Opened app drawer" else "Could not open app drawer")
            }
            else -> {
                if (target == null) {
                    return if (service.currentControlState() is ControlAccessibilityService.ScreenControlState.VisualOnly) {
                        val ok = service.performImeKeyVisualOnly(rawKey.trim().lowercase())
                        ActionOutcome(
                            ok,
                            if (ok) "Pressed $rawKey via Accessibility IME" else "No focused editor for key $rawKey",
                            mutatesScreen = ok,
                        )
                    } else {
                        ActionOutcome(false, "No focused editor for key $rawKey", mutatesScreen = false)
                    }
                }
                val ok = SafeTextEditor.pressKey(service, target, rawKey)
                ActionOutcome(ok, if (ok) "Pressed $rawKey" else "Key $rawKey not accepted")
            }
        }
    }

    private fun findElementNearNormalized(normX: Double, normY: Double): UiElement? {
        val (px, py) = CoordinateMapper.norm1000ToScreen(normX, normY, screenBounds.width(), screenBounds.height())
        val x = px.toInt()
        val y = py.toInt()
        return latestElements.filter { x in it.left..it.right && y in it.top..it.bottom && !it.scrollable }
            .minByOrNull { (it.right - it.left) * (it.bottom - it.top) }
    }

    private fun describeAction(action: AgentAction, label: String?): String = when (action) {
        is AgentAction.FindAndTap -> "Tap \"${label?.ifBlank { action.label } ?: action.label}\""
        is AgentAction.TapElement -> "Tap ${label?.ifBlank { "#${action.elementId}" } ?: "#${action.elementId}"}"
        is AgentAction.TapPoint -> "Tap ${label ?: "(${action.normX.toInt()}, ${action.normY.toInt()})"}"
        is AgentAction.TypeText -> "Type \"${action.text.take(40)}\""
        is AgentAction.ListNotifications -> "Read active notifications"
        is AgentAction.ReplyNotification -> "Reply to '${action.target}': \"${action.message.take(60)}\""
        is AgentAction.DismissNotification -> "Dismiss notification '${action.target}'"
        else -> action.typeName
    }

    private fun announce(text: String) {
        main.post { overlay.announce(text) }
    }
}
