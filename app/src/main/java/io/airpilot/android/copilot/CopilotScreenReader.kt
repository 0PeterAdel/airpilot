// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.copilot

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.airpilot.android.accessibility.UiTreeExtractor
import io.airpilot.android.capture.AccessibilityScreenCapturer
import io.airpilot.android.input.SystemGuards
import io.airpilot.android.service.ControlAccessibilityService

/**
 * Captures password-redacted text & optional one-shot zero-prompt screenshots
 * from the underlying app window beneath AirPilot's Spotlight Command Bar.
 */
object CopilotScreenReader {
    private const val MAX_VISITED_NODES = 450
    private const val MAX_TEXT_CHARS = 6_000
    private const val TEXT_FIRST_MIN_CHARS = 180

    private val VISUAL_KEYWORDS = listOf(
        "image", "photo", "picture", "screenshot", "chart", "graph", "logo",
        "color", "colour", "design", "icon", "meme", "diagram", "describe",
        "صورة", "صور", "صوره", "رسم", "لون", "شعار", "مخطط", "انفوجرافيك", "شاشة",
    )

    /**
     * Pure Text-First vs Vision router: avoids uploading screenshots for text-rich
     * chats, emails, and articles (3–5x faster and far fewer tokens).
     */
    fun shouldAttachScreenshot(readableText: String, customPrompt: String = ""): Boolean {
        if (readableText.trim().length < TEXT_FIRST_MIN_CHARS) return true
        val lower = customPrompt.trim().lowercase()
        if (lower.isEmpty()) return false
        return VISUAL_KEYWORDS.any { lower.contains(it) }
    }

    fun findUnderlyingTarget(
        context: Context,
        service: ControlAccessibilityService,
    ): ControlAccessibilityService.TargetWindow? {
        val win = findUnderlyingWindowRoot(context, service) ?: return null
        val pkg = win.first
        if (pkg.isBlank() || SystemGuards.isBlockedPackage(pkg)) return null
        return ControlAccessibilityService.TargetWindow(
            windowId = win.second.windowId,
            appPackage = pkg,
        )
    }

    fun captureUnderlyingSnapshot(
        context: Context,
        service: ControlAccessibilityService?,
    ): ScreenSnapshot {
        val now = System.currentTimeMillis()
        if (service == null) {
            return ScreenSnapshot(capturedAtMs = now)
        }
        val winPair = findUnderlyingWindowRoot(context, service)
            ?: return ScreenSnapshot(capturedAtMs = now)
        val pkg = winPair.first
        val root = winPair.second
        val appLabel = resolveAppLabel(context, pkg)

        if (SystemGuards.isBlockedPackage(pkg)) {
            return ScreenSnapshot(
                packageName = pkg,
                appLabel = appLabel,
                blockedBySafety = true,
                capturedAtMs = now,
            )
        }

        val lines = ArrayList<String>(64)
        var totalChars = 0
        var lastLine = ""
        var hasEditable = false
        var visited = 0

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && visited < MAX_VISITED_NODES && totalChars < MAX_TEXT_CHARS) {
            val node = queue.removeFirst()
            visited++
            if (!node.isVisibleToUser) continue
            if (node.isPassword || SystemGuards.isSensitiveInputType(node.inputType)) continue
            if (node.isEditable) hasEditable = true

            val rawText = node.text?.toString()?.trim().orEmpty()
            val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val candidate = when {
                rawText.isNotEmpty() && rawDesc.isNotEmpty() && !rawText.equals(rawDesc, ignoreCase = true) ->
                    if (rawText.length >= rawDesc.length) rawText else rawDesc
                rawText.isNotEmpty() -> rawText
                else -> rawDesc
            }
            if (candidate.length >= 2 && candidate != lastLine) {
                val clipped = candidate.take(500)
                lines += clipped
                totalChars += clipped.length + 1
                lastLine = candidate
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        val metrics = context.resources.displayMetrics
        val uiSummary = runCatching {
            val els = UiTreeExtractor.extract(root, metrics.widthPixels, metrics.heightPixels)
            UiTreeExtractor.formatTable(els, metrics.widthPixels, metrics.heightPixels)
        }.getOrDefault("")

        return ScreenSnapshot(
            packageName = pkg,
            appLabel = appLabel,
            readableText = lines.joinToString("\n").take(MAX_TEXT_CHARS),
            uiSummary = uiSummary,
            hasEditableField = hasEditable,
            blockedBySafety = false,
            capturedAtMs = now,
        )
    }

    suspend fun captureOneShotJpeg(service: ControlAccessibilityService): ByteArray? {
        if (!service.canTakeScreenshotNow()) return null
        val capturer = AccessibilityScreenCapturer(
            service = service,
            maxEdge = 896,
            jpegQuality = 72,
        )
        return try {
            capturer.captureFreshFrame(afterMs = 0L, timeoutMs = 2_500L)?.jpeg
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { capturer.close() }
        }
    }

    private fun findUnderlyingWindowRoot(
        context: Context,
        service: ControlAccessibilityService,
    ): Pair<String, AccessibilityNodeInfo>? {
        val ownPkg = context.packageName
        val windows = runCatching { service.windows }.getOrNull().orEmpty()
        var bestApp: Pair<String, AccessibilityNodeInfo>? = null
        var bestScore = Int.MIN_VALUE

        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { w.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg.isBlank() || pkg == ownPkg) continue
            val score = (if (w.isActive) 100 else 0) +
                (if (w.isFocused) 50 else 0) +
                w.layer
            if (score > bestScore) {
                bestScore = score
                bestApp = pkg to root
            }
        }
        if (bestApp != null) return bestApp

        val fallbackRoot = runCatching { service.currentRootNode() }.getOrNull() ?: return null
        val fallbackPkg = fallbackRoot.packageName?.toString().orEmpty()
        if (fallbackPkg.isBlank() || fallbackPkg == ownPkg) return null
        return fallbackPkg to fallbackRoot
    }

    private fun resolveAppLabel(context: Context, packageName: String): String = runCatching {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString()
    }.getOrDefault(packageName.substringAfterLast('.'))
}
