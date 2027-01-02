// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import io.airpilot.android.input.SystemGuards

/**
 * Compact representation of an interactive/visible UI node on screen.
 * Password and sensitive fields are never exposed.
 */
data class UiElement(
    val id: Int,
    val role: String,
    val label: String,
    val centerX: Int,
    val centerY: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val focused: Boolean,
    val resource: String = "",
    val checked: Boolean? = null,
    val selected: Boolean = false,
    val longClickable: Boolean = false,
)

/**
 * Pure coordinate mapper converting normalized 0..1000 grids (used by Gemini
 * and vision models) into physical screen coordinates.
 */
object CoordinateMapper {
    const val GRID_SIZE = 1000

    fun norm1000ToScreen(normX: Double, normY: Double, screenWidth: Int, screenHeight: Int): Pair<Float, Float> {
        require(screenWidth > 0 && screenHeight > 0) { "Screen dimensions must be positive" }
        val cx = normX.coerceIn(0.0, GRID_SIZE.toDouble())
        val cy = normY.coerceIn(0.0, GRID_SIZE.toDouble())
        val px = ((cx / GRID_SIZE.toDouble()) * (screenWidth - 1)).toFloat()
        val py = ((cy / GRID_SIZE.toDouble()) * (screenHeight - 1)).toFloat()
        return px to py
    }

    fun screenToNorm1000(px: Int, py: Int, screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
        if (screenWidth <= 1 || screenHeight <= 1) return 0 to 0
        val nx = ((px.toDouble() / (screenWidth - 1)) * GRID_SIZE).toInt().coerceIn(0, GRID_SIZE)
        val ny = ((py.toDouble() / (screenHeight - 1)) * GRID_SIZE).toInt().coerceIn(0, GRID_SIZE)
        return nx to ny
    }
}

/**
 * Walks an Android AccessibilityNodeInfo hierarchy and produces a numbered,
 * password-redacted element table (#1..#N) so vision models can target exact UI controls.
 */
object UiTreeExtractor {
    const val MAX_ELEMENTS = 60
    private const val MAX_VISITED_NODES = 1200
    private const val RAW_ELEMENT_CAP = 480
    private const val HIGH_PRIORITY_EXTRA_CAP = 40
    private val ACTION_PRIORITY_HINTS = listOf(
        "search", "بحث", "ابحث", "url_bar", "query",
        "send", "إرسال", "ارسال", "message", "مراسلة", "رسالة",
        "reply", "رد", "entry", "compose",
    )
    private val TITLE_RESOURCE_HINTS = listOf(
        "contact_name", "chat_name", "conversation_name", "display_name",
        "row_title", "item_title", "header_title", "title", "subject", "sender", "author",
    )
    private val TITLE_RESOURCE_EXCLUDES = listOf(
        "badge", "count", "date", "time", "photo", "avatar", "icon", "button",
    )
    private val BARE_COUNTER_REGEX = Regex("^\\d+\\+?$")
    private val BARE_TIME_REGEX = Regex("^\\d{1,2}:\\d{2}(?:\\s*(?:am|pm|ص|م))?$", RegexOption.IGNORE_CASE)
    private val VISUAL_HEAVY_KEYWORDS = listOf(
        "camera", "gallery", "photos", "youtube", "tiktok", "musically", "trill",
        "instagram", "facebook.katana", "facebook.lite", "netflix", "chrome", "firefox", "browser", "emmx", "maps",
        "webview", "game", "unity",
    )

    enum class TreeConfidence { HIGH, LOW }

    internal fun isAvatarElement(el: UiElement): Boolean {
        val res = el.resource.lowercase()
        val lbl = el.label.lowercase()
        val looksLikePhotoRes = res.contains("contact_photo") || res.contains("profile_photo") ||
            res.contains("avatar") || res.contains("profile_pic")
        val looksLikePhotoLabel = lbl.contains("profile photo") || lbl.contains("profile picture") ||
            lbl.contains("صورة الملف الشخصي") || lbl.contains("الصورة الشخصية")
        return looksLikePhotoRes || looksLikePhotoLabel
    }

    internal fun isTitleResource(raw: String): Boolean {
        if (raw.isBlank()) return false
        val lower = raw.lowercase()
        if (TITLE_RESOURCE_HINTS.any { it in lower }) return true
        return "name" in lower && TITLE_RESOURCE_EXCLUDES.none { it in lower }
    }

    internal fun looksLikeTimestampOrBadge(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.length <= 1) return true
        return BARE_COUNTER_REGEX.matches(trimmed) || BARE_TIME_REGEX.matches(trimmed)
    }

    internal fun isActionPriorityHint(raw: String): Boolean {
        if (raw.isBlank()) return false
        val lower = raw.lowercase()
        return ACTION_PRIORITY_HINTS.any { it in lower }
    }

    fun isTargetSensitive(
        root: AccessibilityNodeInfo,
        width: Int,
        height: Int,
        target: UiElement,
    ): Boolean {
        var exactMatch: AccessibilityNodeInfo? = null
        var nearMatch: AccessibilityNodeInfo? = null
        var nearDist = Int.MAX_VALUE
        scan(root, width, height) { el, node ->
            val dx = kotlin.math.abs(el.centerX - target.centerX)
            val dy = kotlin.math.abs(el.centerY - target.centerY)
            if (el.role == target.role && el.resource == target.resource && el.label == target.label &&
                dx == 0 && dy == 0
            ) {
                exactMatch = node
            } else {
                val maxDelta = maxOf(dx, dy)
                if (el.role == target.role && el.resource == target.resource && el.label == target.label &&
                    maxDelta <= 36 && maxDelta < nearDist
                ) {
                    nearDist = maxDelta
                    nearMatch = node
                }
            }
        }
        var candidate: AccessibilityNodeInfo? = exactMatch ?: nearMatch ?: return false
        repeat(4) {
            val node = candidate ?: return false
            if (node.isPassword || SystemGuards.isSensitiveInputType(node.inputType)) return true
            candidate = node.parent
        }
        return false
    }

    fun extract(root: AccessibilityNodeInfo?, screenWidth: Int, screenHeight: Int): List<UiElement> =
        scan(root, screenWidth, screenHeight, null)

    enum class Activation { ACCEPTED, USE_GESTURE, STALE }

    // A row title is often passive text. Resolve the nearest actionable parent from
    // the same fresh tree, without keeping AccessibilityNodeInfo across observations.
    fun activate(
        root: AccessibilityNodeInfo,
        width: Int,
        height: Int,
        target: UiElement,
        longPress: Boolean,
        stillCurrent: () -> Boolean,
    ): Activation {
        var exactMatch: AccessibilityNodeInfo? = null
        var nearMatch: AccessibilityNodeInfo? = null
        var nearDist = Int.MAX_VALUE
        scan(root, width, height) { el, node ->
            val dx = kotlin.math.abs(el.centerX - target.centerX)
            val dy = kotlin.math.abs(el.centerY - target.centerY)
            if (el.role == target.role && el.resource == target.resource && el.label == target.label &&
                dx == 0 && dy == 0
            ) {
                exactMatch = node
            } else {
                val maxDelta = maxOf(dx, dy)
                val sameIdentity = el.role == target.role && el.resource == target.resource && el.label == target.label && maxDelta <= 36
                val sameEditableRes = target.editable && el.editable &&
                    target.resource.isNotBlank() && el.resource == target.resource && maxDelta <= 48
                if ((sameIdentity || sameEditableRes) && maxDelta < nearDist) {
                    nearDist = maxDelta
                    nearMatch = node
                }
            }
        }
        if (!stillCurrent()) return Activation.STALE
        val match = exactMatch ?: nearMatch ?: return Activation.USE_GESTURE
        var candidate: AccessibilityNodeInfo? = match
        repeat(6) {
            val node = candidate ?: return Activation.USE_GESTURE
            if (node.windowId != root.windowId || node.isPassword ||
                SystemGuards.isSensitiveInputType(node.inputType)
            ) {
                return Activation.STALE
            }
            if (!node.isVisibleToUser || !node.isEnabled) return Activation.USE_GESTURE
            if (node.isScrollable && node !== match) return Activation.USE_GESTURE
            if (if (longPress) node.isLongClickable else node.isClickable) {
                val action = if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                return if (node.performAction(action)) Activation.ACCEPTED else Activation.USE_GESTURE
            }
            candidate = node.parent
        }
        return Activation.USE_GESTURE
    }

    private fun scan(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        onElement: ((UiElement, AccessibilityNodeInfo) -> Unit)?,
    ): List<UiElement> {
        if (root == null || screenWidth <= 0 || screenHeight <= 0) return emptyList()
        val out = mutableListOf<UiElement>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var nextId = 1
        val synthesizedContainers = mutableListOf<UiElement>()

        while (queue.isNotEmpty() && visited < MAX_VISITED_NODES) {
            val node = queue.removeFirst()
            visited++

            if (!node.isVisibleToUser) continue
            // Never read or descend into password / sensitive fields.
            if (node.isPassword || SystemGuards.isSensitiveInputType(node.inputType)) continue

            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val validBounds = bounds.width() > 4 && bounds.height() > 4 &&
                bounds.right > 0 && bounds.bottom > 0 &&
                bounds.left < screenWidth && bounds.top < screenHeight

            val ownLabel = extractOwnLabel(node)
            val rawResource = node.viewIdResourceName?.substringAfterLast('/')?.take(60).orEmpty()
            val interactive = node.isLongClickable || node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
            val synthesizedLabel = if (
                validBounds &&
                ownLabel.isEmpty() &&
                node.isClickable &&
                !node.isScrollable &&
                !node.isEditable &&
                node.childCount > 0 &&
                bounds.height() <= (screenHeight * 0.45).toInt()
            ) {
                extractContainerChildLabel(node)
            } else {
                ""
            }
            val rawLabel = ownLabel.ifEmpty { synthesizedLabel }.ifEmpty { rawResource }
            val highPriority = node.isEditable ||
                (node.isClickable && (isActionPriorityHint(rawLabel) || isActionPriorityHint(rawResource)))
            val withinCap = out.size < RAW_ELEMENT_CAP || (highPriority && out.size < RAW_ELEMENT_CAP + HIGH_PRIORITY_EXTRA_CAP)

            if (withinCap && validBounds && (interactive || rawLabel.isNotBlank())) {
                val role = shortRole(node.className?.toString().orEmpty())
                val clippedLeft = bounds.left.coerceIn(0, screenWidth - 1)
                val clippedTop = bounds.top.coerceIn(0, screenHeight - 1)
                val clippedRight = bounds.right.coerceIn(clippedLeft, screenWidth)
                val clippedBottom = bounds.bottom.coerceIn(clippedTop, screenHeight)
                val cx = (clippedLeft + clippedRight) / 2
                val cy = (clippedTop + clippedBottom) / 2
                val truncatedLabel = rawLabel.take(80)

                val redundantChild = !interactive && synthesizedContainers.any { parent ->
                    parent.label == truncatedLabel &&
                        cx in parent.left..parent.right &&
                        cy in parent.top..parent.bottom
                }
                // Deduplicate identical center+label items from nested containers.
                val duplicate = redundantChild || out.any {
                    it.label == truncatedLabel &&
                        kotlin.math.abs(it.centerX - cx) < 12 &&
                        kotlin.math.abs(it.centerY - cy) < 12
                }
                if (!duplicate && (interactive || rawLabel.length >= 2)) {
                    val created = UiElement(
                        id = nextId++,
                        role = role,
                        label = truncatedLabel,
                        centerX = cx,
                        centerY = cy,
                        left = clippedLeft,
                        top = clippedTop,
                        right = clippedRight,
                        bottom = clippedBottom,
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        scrollable = node.isScrollable,
                        focused = node.isFocused,
                        resource = rawResource,
                        checked = if (node.isCheckable) node.isChecked else null,
                        selected = node.isSelected,
                        longClickable = node.isLongClickable,
                    )
                    out += created
                    if (synthesizedLabel.isNotEmpty()) {
                        synthesizedContainers += created
                    }
                    onElement?.invoke(created, node)
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(queue::addLast)
            }
        }
        return prioritize(out, MAX_ELEMENTS)
    }

    /**
     * Ranks interactive/search/editable nodes ahead of passive text labels so critical
     * controls never get truncated past [limit], then restores visual top-to-bottom order.
     */
    internal fun prioritize(elements: List<UiElement>, limit: Int = MAX_ELEMENTS): List<UiElement> {
        if (elements.isEmpty() || limit <= 0) return emptyList()
        val filtered = elements.filter { el ->
            el.clickable || el.longClickable || el.editable || el.scrollable || el.label.isNotBlank()
        }
        val ranked = filtered
            .sortedByDescending { priorityScore(it) }
            .take(limit)
            .sortedWith(compareBy<UiElement>({ it.top }, { it.left }))
        return ranked.mapIndexed { idx, el -> el.copy(id = idx + 1) }
    }

    private fun priorityScore(el: UiElement): Int {
        var score = 0
        if (el.focused && el.editable) score += 120
        if (el.editable) score += 95
        if (isActionPriorityHint(el.label) || isActionPriorityHint(el.resource)) score += 75
        if (el.clickable) score += 50
        if (el.scrollable) score += 20
        if (el.label.trim().length >= 2) score += 12
        if (isTitleResource(el.resource) && el.label.trim().length >= 2) score += 35
        if (el.clickable && el.label.isNotBlank() && el.label != el.resource && !isAvatarElement(el)) score += 15
        if (isAvatarElement(el)) score -= 25
        return score
    }

    /** Estimates whether the Accessibility tree alone is rich enough for low-bandwidth Text-First mode. */
    fun assessConfidence(activePackage: String?, elements: List<UiElement>): TreeConfidence {
        val pkg = activePackage?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty() || VISUAL_HEAVY_KEYWORDS.any { it in pkg }) {
            return TreeConfidence.LOW
        }
        var interactiveLabeled = 0
        var totalLabeled = 0
        for (el in elements) {
            if (el.label.trim().length >= 2) {
                totalLabeled++
                if (el.clickable || el.editable) interactiveLabeled++
            }
        }
        return if (interactiveLabeled >= 5 && totalLabeled >= 6) {
            TreeConfidence.HIGH
        } else {
            TreeConfidence.LOW
        }
    }

    fun formatTable(elements: List<UiElement>, screenWidth: Int, screenHeight: Int): String {
        if (elements.isEmpty()) return "(no accessible elements available)"
        return buildString {
            for (el in elements) {
                val (nx, ny) = CoordinateMapper.screenToNorm1000(el.centerX, el.centerY, screenWidth, screenHeight)
                val flags = buildList {
                    if (el.clickable) add("click")
                    if (el.editable) add("edit")
                    if (el.scrollable) add("scroll")
                    if (el.focused) add("focused")
                    if (el.longClickable) add("hold")
                    if (el.selected) add("selected")
                    el.checked?.let { add(if (it) "checked" else "unchecked") }
                }.joinToString(",")
                val safeLabel = sanitizeLabel(el.label)
                append("#${el.id} ${el.role}")
                if (safeLabel.isNotEmpty()) append(" \"$safeLabel\"")
                append(" @($nx,$ny)")
                if (flags.isNotEmpty()) append(" [$flags]")
                append('\n')
            }
        }.trimEnd()
    }

    fun sanitizeLabel(raw: String): String =
        raw.replace(Regex("[\\r\\n\\t]+"), " ")
            .replace("\"", "'")
            .trim()
            .take(80)

    fun shortRole(className: String): String {
        val simple = className.substringAfterLast('.').ifBlank { "View" }
        return when {
            simple.contains("EditText", ignoreCase = true) -> "Input"
            simple.contains("Button", ignoreCase = true) -> "Button"
            simple.contains("CheckBox", ignoreCase = true) -> "Checkbox"
            simple.contains("Switch", ignoreCase = true) -> "Switch"
            simple.contains("Image", ignoreCase = true) -> "Image"
            simple.contains("Text", ignoreCase = true) -> "Text"
            simple.contains("Recycler", ignoreCase = true) || simple.contains("Scroll", ignoreCase = true) -> "List"
            else -> simple
        }
    }

    private fun extractOwnLabel(node: AccessibilityNodeInfo): String {
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val text = if (node.isShowingHintText) "" else node.text?.toString()?.trim().orEmpty()
        val hint = node.hintText?.toString()?.trim().orEmpty()
        return when {
            text.isNotEmpty() && desc.isNotEmpty() && !desc.equals(text, ignoreCase = true) -> "$text ($desc)"
            text.isNotEmpty() -> text
            desc.isNotEmpty() -> desc
            hint.isNotEmpty() -> hint
            else -> ""
        }
    }

    private fun extractContainerChildLabel(container: AccessibilityNodeInfo): String {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        for (i in 0 until container.childCount) {
            container.getChild(i)?.let(queue::addLast)
        }
        var visited = 0
        var fallback = ""
        while (queue.isNotEmpty() && visited < 24) {
            val child = queue.removeFirst()
            visited++
            if (!child.isVisibleToUser) continue
            if (child.isPassword || SystemGuards.isSensitiveInputType(child.inputType)) continue
            if (child.isScrollable || child.isEditable) continue

            val childRes = child.viewIdResourceName?.substringAfterLast('/')?.trim().orEmpty()
            val childResLower = childRes.lowercase()
            val childOwn = extractOwnLabel(child)
            val childOwnLower = childOwn.lowercase()
            val isAvatarChild = childResLower.contains("contact_photo") ||
                childResLower.contains("profile_photo") ||
                childResLower.contains("avatar") ||
                childResLower.contains("profile_pic") ||
                childOwnLower.contains("profile photo") ||
                childOwnLower.contains("profile picture") ||
                childOwnLower.contains("صورة الملف الشخصي") ||
                childOwnLower.contains("الصورة الشخصية")
            if (isAvatarChild) continue
            if (child.isClickable && child.childCount == 0) continue

            if (!child.isClickable && childOwn.length >= 2) {
                if (isTitleResource(childRes)) return childOwn
                if (fallback.isEmpty() && !looksLikeTimestampOrBadge(childOwn)) {
                    fallback = childOwn
                }
            }
            for (i in 0 until child.childCount) {
                child.getChild(i)?.let(queue::addLast)
            }
        }
        return fallback
    }
}
