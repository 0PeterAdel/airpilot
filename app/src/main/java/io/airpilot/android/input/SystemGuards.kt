package io.airpilot.android.input

import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Hard security boundaries enforced on-device before any observation or input.
 * Adapted from Joyride (MIT License).
 */
object SystemGuards {
    private val BLOCKED_PACKAGES = setOf(
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.vpndialogs",
        "com.android.settings.biometrics",
    )

    private val SYSTEM_NAV_PANEL_IDS = listOf(
        "notification_stack_scroller",
        "qs_panel",
        "quick_settings_panel",
        "volume_panel_expand_view_contents",
    )

    fun isSensitiveInputType(type: Int): Boolean {
        val masked = type and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)
        return when (masked) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD -> true
            else -> false
        }
    }

    fun isBlockedPackage(pkg: String): Boolean = pkg in BLOCKED_PACKAGES

    fun isNavigationAllowed(type: Int, pkg: String, root: AccessibilityNodeInfo?): Boolean {
        if (type != AccessibilityWindowInfo.TYPE_APPLICATION && type != AccessibilityWindowInfo.TYPE_SYSTEM) {
            return false
        }
        if (isBlockedPackage(pkg)) return false
        return when (pkg) {
            "com.android.systemui" -> root?.isNavigationPanel() == true
            else -> type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
    }

    private fun AccessibilityNodeInfo.isNavigationPanel(): Boolean {
        if (SYSTEM_NAV_PANEL_IDS.any { findAccessibilityNodeInfosByViewId("com.android.systemui:id/$it").isNotEmpty() }) {
            return true
        }
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(this)
        var remaining = 24
        while (pending.isNotEmpty()) {
            val node = pending.removeFirst()
            if (node.viewIdResourceName == "com.android.systemui:id/VolumePanel") return true
            for (i in 0 until minOf(node.childCount, remaining)) {
                remaining--
                node.getChild(i)?.let(pending::addLast)
            }
        }
        return false
    }
}
