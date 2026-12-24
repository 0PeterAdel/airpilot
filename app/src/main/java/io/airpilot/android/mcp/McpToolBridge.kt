// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.mcp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Base64
import io.airpilot.android.accessibility.UiTreeExtractor
import io.airpilot.android.agent.AppLauncher
import io.airpilot.android.capture.AccessibilityScreenCapturer
import io.airpilot.android.input.SafeTextEditor
import io.airpilot.android.input.SystemGuards
import io.airpilot.android.notifications.AirPilotNotificationListener
import io.airpilot.android.routines.RoutineDatabase
import io.airpilot.android.routines.RoutineExecutor
import io.airpilot.android.routines.RoutineMatcher
import io.airpilot.android.safety.OnDeviceSafetyGate
import io.airpilot.android.service.AgentForegroundService
import io.airpilot.android.service.ControlAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Executes incoming MCP Server tool calls directly against AirPilot's on-device
 * Accessibility, AppLauncher, Notification, and Routine engines while enforcing
 * [SystemGuards] and [OnDeviceSafetyGate].
 */
object McpToolBridge {
    private const val MAX_AUDIT = 10
    private val auditLog = ArrayDeque<McpAuditEntry>()

    @Synchronized
    fun recordAudit(toolName: String, ok: Boolean, detail: String) {
        auditLog.addFirst(
            McpAuditEntry(
                timestampMs = System.currentTimeMillis(),
                toolName = toolName,
                ok = ok,
                detail = detail.take(140),
            ),
        )
        while (auditLog.size > MAX_AUDIT) {
            auditLog.removeLast()
        }
    }

    @Synchronized
    fun recentAudit(): List<McpAuditEntry> = auditLog.toList()

    suspend fun execute(context: Context, toolName: String, args: JSONObject): McpToolResult {
        val appCtx = context.applicationContext
        val result = when (toolName) {
            "get_screen" -> handleGetScreen(args)
            "tap" -> handleTap(args)
            "find_and_tap" -> handleFindAndTap(args)
            "type_text" -> handleTypeText(args)
            "scroll" -> handleScroll(args)
            "open_app" -> {
                val query = args.optString("query", "").trim()
                if (query.isEmpty()) McpToolResult(false, "Missing 'query'")
                else {
                    val (ok, detail) = AppLauncher.openApp(appCtx, query)
                    McpToolResult(ok, detail)
                }
            }
            "open_settings" -> {
                val section = args.optString("section", "settings").trim().ifEmpty { "settings" }
                val (ok, detail) = AppLauncher.openSettings(appCtx, section)
                McpToolResult(ok, detail)
            }
            "list_notifications" -> handleListNotifications(appCtx, args)
            "run_routine" -> {
                val query = args.optString("query", "").trim()
                val match = RoutineMatcher.findMatch(query, RoutineDatabase(appCtx).listAll())
                if (match == null) {
                    McpToolResult(false, "No saved routine matching '$query'")
                } else {
                    val report = RoutineExecutor.executeSync(appCtx, match)
                    McpToolResult(report.ok, report.summary)
                }
            }
            else -> McpToolResult(false, "Unsupported MCP tool: $toolName")
        }
        recordAudit(toolName, result.ok, result.text)
        return result
    }

    private suspend fun handleGetScreen(args: JSONObject): McpToolResult {
        val ax = ControlAccessibilityService.instance
            ?: return McpToolResult(false, "AirPilot Controls (Accessibility) is not active.")
        val target = ax.currentTarget()
        val pkg = target?.appPackage ?: "unknown"
        if (SystemGuards.isBlockedPackage(pkg)) {
            return McpToolResult(false, "Blocked sensitive/system window: $pkg")
        }
        val bounds = screenBounds(ax)
        val root = ax.currentRootNode()
        val elements = UiTreeExtractor.extract(root, bounds.width(), bounds.height())
        val table = UiTreeExtractor.formatTable(elements.take(40), bounds.width(), bounds.height())
        val summary = "active_app: $pkg\nelements: ${elements.size}\n$table"

        val includeImage = args.optBoolean("include_image", true)
        val jpeg = if (includeImage) {
            AgentForegroundService.latestLiveFrameJpeg(3_500L)
                ?: runCatching {
                    AccessibilityScreenCapturer(ax, maxEdge = 720, jpegQuality = 60).use { cap ->
                        cap.captureFreshFrame(afterMs = 0L, timeoutMs = 1_500L)?.jpeg
                    }
                }.getOrNull()
        } else null
        val b64 = jpeg?.takeIf { it.isNotEmpty() }?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
        return McpToolResult(true, summary, imageBase64 = b64, imageMime = "image/jpeg")
    }

    private suspend fun handleTap(args: JSONObject): McpToolResult {
        val ax = ControlAccessibilityService.instance
            ?: return McpToolResult(false, "AirPilot Controls (Accessibility) is not active.")
        val pkg = ax.currentTarget()?.appPackage
        val verdict = OnDeviceSafetyGate.evaluate("tap", pkg)
        if (verdict.decision == OnDeviceSafetyGate.Decision.DENY) {
            return McpToolResult(false, "Blocked: ${verdict.reason}")
        }
        val x = args.optDouble("x", Double.NaN)
        val y = args.optDouble("y", Double.NaN)
        if (!x.isFinite() || !y.isFinite()) return McpToolResult(false, "Invalid x/y coordinates")
        val bounds = screenBounds(ax)
        val px = (x.coerceIn(0.0, 1000.0) / 1000.0 * bounds.width()).toFloat()
        val py = (y.coerceIn(0.0, 1000.0) / 1000.0 * bounds.height()).toFloat()
        val longPress = args.optBoolean("long_press", false)
        val ok = dispatchTap(ax, px, py, longPress)
        return McpToolResult(ok, if (ok) "Tapped ($x, $y)" else "Tap failed")
    }

    private suspend fun handleFindAndTap(args: JSONObject): McpToolResult {
        val ax = ControlAccessibilityService.instance
            ?: return McpToolResult(false, "AirPilot Controls (Accessibility) is not active.")
        val label = args.optString("label", "").trim()
        if (label.isEmpty()) return McpToolResult(false, "Missing 'label'")
        val pkg = ax.currentTarget()?.appPackage
        val verdict = OnDeviceSafetyGate.evaluate("find_and_tap", pkg, targetLabel = label)
        if (verdict.decision == OnDeviceSafetyGate.Decision.DENY) {
            return McpToolResult(false, "Blocked: ${verdict.reason}")
        }
        if (verdict.decision == OnDeviceSafetyGate.Decision.CONFIRM) {
            return McpToolResult(false, "Blocked risky remote action without on-device confirmation: ${verdict.reason}")
        }
        val bounds = screenBounds(ax)
        val elements = UiTreeExtractor.extract(ax.currentRootNode(), bounds.width(), bounds.height())
        val lower = label.lowercase()
        val match = elements.firstOrNull { it.label.equals(label, ignoreCase = true) }
            ?: elements.firstOrNull { it.label.lowercase().contains(lower) }
            ?: return McpToolResult(false, "No visible control matching '$label'")
        val ok = dispatchTap(ax, match.centerX.toFloat(), match.centerY.toFloat(), args.optBoolean("long_press", false))
        return McpToolResult(ok, if (ok) "Tapped '${match.label}'" else "Tap failed")
    }

    private suspend fun handleTypeText(args: JSONObject): McpToolResult {
        val ax = ControlAccessibilityService.instance
            ?: return McpToolResult(false, "AirPilot Controls (Accessibility) is not active.")
        val text = args.optString("text", "")
        if (text.isEmpty()) return McpToolResult(false, "Missing 'text'")
        val target = ax.currentTarget()
            ?: return McpToolResult(false, "No active window for text input.")
        val verdict = OnDeviceSafetyGate.evaluate("type_text", target.appPackage, typedText = text)
        if (verdict.decision == OnDeviceSafetyGate.Decision.DENY) {
            return McpToolResult(false, "Blocked: ${verdict.reason}")
        }
        val ok = SafeTextEditor.typeText(ax, target, text, pressEnter = args.optBoolean("press_enter", false))
        return McpToolResult(ok, if (ok) "Typed ${text.length} chars" else "Could not type into focused field")
    }

    private suspend fun handleScroll(args: JSONObject): McpToolResult {
        val ax = ControlAccessibilityService.instance
            ?: return McpToolResult(false, "AirPilot Controls (Accessibility) is not active.")
        val pkg = ax.currentTarget()?.appPackage
        if (SystemGuards.isBlockedPackage(pkg)) {
            return McpToolResult(false, "Blocked sensitive/system window: $pkg")
        }
        val dir = args.optString("direction", "down").trim().lowercase()
        val count = args.optInt("count", 1).coerceIn(1, 10)
        val b = screenBounds(ax)
        val cx = b.width() * 0.5f
        val cy = b.height() * 0.5f
        val (sx, sy, ex, ey) = when (dir) {
            "up" -> arrayOf(cx, b.height() * 0.28f, cx, b.height() * 0.74f)
            "left" -> arrayOf(b.width() * 0.80f, cy, b.width() * 0.20f, cy)
            "right" -> arrayOf(b.width() * 0.20f, cy, b.width() * 0.80f, cy)
            else -> arrayOf(cx, b.height() * 0.76f, cx, b.height() * 0.26f)
        }
        var okAll = true
        repeat(count) { i ->
            if (!dispatchSwipe(ax, sx, sy, ex, ey, 220L)) {
                okAll = false
            }
            if (i < count - 1) delay(120L)
        }
        return McpToolResult(okAll, if (okAll) "Scrolled $dir ${count}x" else "Scroll failed")
    }

    private fun handleListNotifications(appCtx: Context, args: JSONObject): McpToolResult {
        if (!AirPilotNotificationListener.isEnabled(appCtx)) {
            return McpToolResult(false, "Notification access is not enabled on the phone.")
        }
        val filter = args.optString("app_filter", "")
        val items = AirPilotNotificationListener.listActive(filter)
        if (items.isEmpty()) return McpToolResult(true, "No matching active notifications.")
        val text = items.joinToString("\n") { n ->
            val sender = n.conversationTitle.ifBlank { n.title }.ifBlank { n.appName }
            "[${n.id}] ${n.appName} · $sender: ${n.text} (replyable=${n.canReply})"
        }
        return McpToolResult(true, text)
    }

    private fun screenBounds(ax: ControlAccessibilityService): Rect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val dm = ax.resources.displayMetrics
            Rect(0, 0, dm.widthPixels.coerceAtLeast(1), dm.heightPixels.coerceAtLeast(1))
        } else {
            val dm = ax.resources.displayMetrics
            Rect(0, 0, dm.widthPixels.coerceAtLeast(1), dm.heightPixels.coerceAtLeast(1))
        }

    private suspend fun dispatchTap(ax: ControlAccessibilityService, x: Float, y: Float, longPress: Boolean): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, if (longPress) 550L else 45L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val started = ax.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null,
            )
            if (!started && cont.isActive) cont.resume(false)
        }

    private suspend fun dispatchSwipe(
        ax: ControlAccessibilityService,
        sx: Float,
        sy: Float,
        ex: Float,
        ey: Float,
        durationMs: Long,
    ): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val started = ax.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null,
        )
        if (!started && cont.isActive) cont.resume(false)
    }
}
