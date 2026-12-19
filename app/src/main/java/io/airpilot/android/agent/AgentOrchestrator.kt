package io.airpilot.android.agent

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import io.airpilot.android.accessibility.CoordinateMapper
import io.airpilot.android.accessibility.UiElement
import io.airpilot.android.accessibility.UiTreeExtractor
import io.airpilot.android.capture.ScreenCapturer
import io.airpilot.android.input.GestureDispatcher
import io.airpilot.android.input.SafeTextEditor
import io.airpilot.android.memory.FactSource
import io.airpilot.android.memory.MemoryEngine
import io.airpilot.android.memory.MemoryText
import io.airpilot.android.overlay.OverlayManager
import io.airpilot.android.providers.ProviderConfig
import io.airpilot.android.providers.VisionProvider
import io.airpilot.android.safety.OnDeviceSafetyGate
import io.airpilot.android.service.ControlAccessibilityService
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device Android Agent Brain.
 * Coordinates ScreenCapturer + UiTreeExtractor + OnDeviceSafetyGate + GestureDispatcher + SafeTextEditor
 * for both Smart Vision Mode (multi-provider) and Gemini Live Mode (real-time tool calls).
 */
class AgentOrchestrator(
    private val service: ControlAccessibilityService,
    private val screenBounds: Rect,
    private val capturer: ScreenCapturer,
    private val overlay: OverlayManager,
    private val gestures: GestureDispatcher,
    private val config: ProviderConfig,
    private val onSpeak: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val memory: MemoryEngine? = null,
) {
    data class ActionOutcome(
        val ok: Boolean,
        val detail: String,
        val terminal: Boolean = false,
    )

    private val main = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    @Volatile private var latestElements: List<UiElement> = emptyList()

    fun cancel() {
        cancelled.set(true)
        main.post { overlay.confirm.dismiss() }
    }

    fun isCancelled(): Boolean = cancelled.get()

    fun refreshUiElements(): List<UiElement> {
        val root = service.currentRootNode()
        val extracted = UiTreeExtractor.extract(root, screenBounds.width(), screenBounds.height())
        latestElements = extracted
        return extracted
    }

    suspend fun runSmartVisionTask(
        task: String,
        provider: VisionProvider,
        thinkingProvider: VisionProvider? = null,
    ): String {
        val rememberBody = MemoryText.parseRememberCommand(task)
        if (rememberBody != null && memory != null) {
            val saved = memory.addFact(rememberBody, source = FactSource.USER, pinned = false)
            val msg = if (saved != null) "Remembered: ${saved.text}" else "Skipped sensitive note for safety"
            announce(msg)
            if (config.speakReplies) onSpeak(msg)
            return msg
        }

        val instant = InstantCommands.match(task)
        if (instant != null) {
            onStatus("Instant command…")
            for (action in instant) {
                val res = executeAction(action)
                if (!res.ok) return res.detail
            }
            return "Done"
        }

        val initialApp = service.currentTarget()?.appPackage
        val recalled = if (config.memoryEnabled) memory?.recall(task, initialApp) else null
        val memoryBlock = recalled?.toFencedBlock().orEmpty()
        val matchedPlaybooks = recalled?.playbooks?.map { it.id }.orEmpty()

        val history = mutableListOf<String>()
        val learnedSteps = mutableListOf<String>()
        var lastApp = initialApp
        var consecutiveFailures = 0

        for (step in 1..config.maxSteps) {
            if (cancelled.get()) {
                recordMemory(task, "Stopped", lastApp, learnedSteps, success = false, matchedPlaybooks)
                return "Stopped"
            }
            val useThinking = thinkingProvider != null && consecutiveFailures >= 2
            onStatus(if (useThinking) "Thinking deeply ($step/${config.maxSteps})…" else "Step $step/${config.maxSteps}…")

            val target = service.currentTarget()
            val pkg = target?.appPackage ?: "unknown"
            if (pkg != "unknown") lastApp = pkg
            val elements = refreshUiElements()
            val uiTable = UiTreeExtractor.formatTable(elements, screenBounds.width(), screenBounds.height())
            val frame = waitForFrame()
            val prompt = PromptBuilder.buildTurnPrompt(
                task = task,
                step = step,
                maxSteps = config.maxSteps,
                activeApp = pkg,
                uiTable = uiTable,
                history = history,
                memoryBlock = memoryBlock,
            )

            val activeProvider = if (useThinking) thinkingProvider!! else provider
            val plan = try {
                activeProvider.planStep(PromptBuilder.SMART_VISION_SYSTEM_PROMPT, prompt, frame?.jpeg)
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
                val msg = plan.thought.ifBlank { "Model returned no actions" }
                recordMemory(task, msg, lastApp, learnedSteps, success = false, matchedPlaybooks)
                return msg
            }

            var turnHadFailure = false
            for (action in plan.actions) {
                if (cancelled.get()) {
                    recordMemory(task, "Stopped", lastApp, learnedSteps, success = false, matchedPlaybooks)
                    return "Stopped"
                }
                val outcome = executeAction(action)
                history += "${action.typeName} -> ${if (outcome.ok) "ok" else "failed"} (${outcome.detail})"
                if (outcome.ok && action !is AgentAction.Wait && action !is AgentAction.Done && action !is AgentAction.Say) {
                    learnedSteps += summarizeStep(action, outcome.detail)
                }
                if (outcome.terminal) {
                    recordMemory(task, outcome.detail, lastApp, learnedSteps, success = outcome.ok, matchedPlaybooks)
                    return outcome.detail
                }
                if (!outcome.ok) {
                    turnHadFailure = true
                    break
                }
                delay(280L)
            }
            consecutiveFailures = if (turnHadFailure) consecutiveFailures + 1 else 0
            delay(450L)
        }
        val msg = "Reached max steps (${config.maxSteps})"
        recordMemory(task, msg, lastApp, learnedSteps, success = false, matchedPlaybooks)
        return msg
    }

    private fun summarizeStep(action: AgentAction, detail: String): String = when (action) {
        is AgentAction.TapElement -> detail.take(60)
        is AgentAction.TypeText -> "type_text"
        is AgentAction.Swipe -> "swipe"
        is AgentAction.PressKey -> action.typeName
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

    suspend fun executeLiveToolCall(name: String, args: JSONObject): JSONObject {
        val action = ActionParser.parseToolCall(name, args)
            ?: return JSONObject().put("ok", false).put("error", "Unsupported tool or invalid args: $name")
        val outcome = executeAction(action)
        delay(220L)
        val refreshed = refreshUiElements()
        val uiSummary = UiTreeExtractor.formatTable(refreshed.take(25), screenBounds.width(), screenBounds.height())
        return JSONObject()
            .put("ok", outcome.ok)
            .put("detail", outcome.detail)
            .put("active_app", service.currentTarget()?.appPackage ?: "unknown")
            .put("ui_elements", uiSummary)
    }

    suspend fun executeAction(action: AgentAction): ActionOutcome {
        if (cancelled.get()) return ActionOutcome(false, "Cancelled")
        val target = service.currentTarget()

        val labelForSafety = when (action) {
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
                return ActionOutcome(false, "Denied: ${verdict.reason}")
            }
            OnDeviceSafetyGate.Decision.CONFIRM -> {
                val summary = describeAction(action, labelForSafety)
                val approved = overlay.confirm.ask(summary, verdict.reason)
                if (!approved || cancelled.get()) {
                    announce("Cancelled by user")
                    return ActionOutcome(false, "User declined confirmation")
                }
            }
            OnDeviceSafetyGate.Decision.ALLOW -> Unit
        }

        return when (action) {
            is AgentAction.TapElement -> {
                val el = latestElements.firstOrNull { it.id == action.elementId }
                    ?: return ActionOutcome(false, "Element #${action.elementId} not found")
                val ok = gestures.tap(el.centerX.toFloat(), el.centerY.toFloat(), longPress = false)
                ActionOutcome(ok, if (ok) "Tapped #${el.id} ${el.label}" else "Tap failed")
            }
            is AgentAction.TapPoint -> {
                val (px, py) = CoordinateMapper.norm1000ToScreen(
                    action.normX,
                    action.normY,
                    screenBounds.width(),
                    screenBounds.height(),
                )
                val ok = gestures.tap(px, py, longPress = action.longPress)
                ActionOutcome(ok, if (ok) "Tapped (${action.normX.toInt()},${action.normY.toInt()})" else "Tap failed")
            }
            is AgentAction.Swipe -> {
                val (sx, sy) = CoordinateMapper.norm1000ToScreen(action.fromX, action.fromY, screenBounds.width(), screenBounds.height())
                val (ex, ey) = CoordinateMapper.norm1000ToScreen(action.toX, action.toY, screenBounds.width(), screenBounds.height())
                val ok = gestures.swipe(sx, sy, ex, ey, action.durationMs)
                ActionOutcome(ok, if (ok) "Swiped" else "Swipe failed")
            }
            is AgentAction.TypeText -> {
                val win = target ?: return ActionOutcome(false, "No editable target window")
                val ok = SafeTextEditor.typeText(service, win, action.text, pressEnter = action.pressEnter)
                ActionOutcome(ok, if (ok) "Typed text" else "No focused non-sensitive text field")
            }
            is AgentAction.PressKey -> handlePressKey(action.key, target)
            is AgentAction.Highlight -> {
                val (px, py) = CoordinateMapper.norm1000ToScreen(action.normX, action.normY, screenBounds.width(), screenBounds.height())
                main.post { overlay.highlight(px, py, label = action.label) }
                ActionOutcome(true, "Highlighted")
            }
            is AgentAction.Wait -> {
                delay(action.ms)
                ActionOutcome(true, "Waited ${action.ms}ms")
            }
            is AgentAction.Say -> {
                announce(action.message)
                if (config.speakReplies) onSpeak(action.message)
                ActionOutcome(true, action.message)
            }
            is AgentAction.Done -> {
                announce(action.summary)
                if (config.speakReplies) onSpeak(action.summary)
                ActionOutcome(true, action.summary, terminal = true)
            }
        }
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
                val win = target ?: return ActionOutcome(false, "No focused editor for key $rawKey")
                val ok = SafeTextEditor.pressKey(service, win, rawKey)
                ActionOutcome(ok, if (ok) "Pressed $rawKey" else "Key $rawKey not accepted")
            }
        }
    }

    private suspend fun waitForFrame(): ScreenCapturer.CapturedFrame? {
        repeat(15) {
            capturer.latestFrame()?.let { return it }
            delay(100L)
        }
        return capturer.latestFrame()
    }

    private fun findElementNearNormalized(normX: Double, normY: Double): UiElement? {
        val (px, py) = CoordinateMapper.norm1000ToScreen(normX, normY, screenBounds.width(), screenBounds.height())
        val x = px.toInt()
        val y = py.toInt()
        return latestElements.firstOrNull { x in it.left..it.right && y in it.top..it.bottom }
    }

    private fun describeAction(action: AgentAction, label: String?): String = when (action) {
        is AgentAction.TapElement -> "Tap ${label?.ifBlank { "#${action.elementId}" } ?: "#${action.elementId}"}"
        is AgentAction.TapPoint -> "Tap ${label ?: "(${action.normX.toInt()}, ${action.normY.toInt()})"}"
        is AgentAction.TypeText -> "Type \"${action.text.take(40)}\""
        else -> action.typeName
    }

    private fun announce(text: String) {
        main.post { overlay.announce(text) }
    }
}
