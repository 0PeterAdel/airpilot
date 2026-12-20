// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.accessibility

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import io.airpilot.android.service.ControlAccessibilityService

/**
 * Distinguishes the true OS state of [ControlAccessibilityService] so the UI
 * never misreports an enabled-but-reconnecting or swipe-killed service as "disabled".
 */
enum class AccessibilityState {
    /** Live binder is connected (`ControlAccessibilityService.instance != null`). */
    CONNECTED,

    /** Enabled in OS settings; waiting briefly for Android to finish async service rebind. */
    RECONNECTING,

    /**
     * Still toggled ON in OS settings, but the OS (e.g., Xiaomi HyperOS/MIUI) killed the
     * binder after clearing from Recents and did not auto-rebind it.
     */
    KILLED_BY_SYSTEM,

    /** Not enabled in Android Accessibility Settings. */
    DISABLED,
}

object AccessibilityHealth {
    const val RECONNECT_GRACE_MS = 3_000L

    fun currentState(context: Context, elapsedSinceCheckMs: Long): AccessibilityState {
        val live = ControlAccessibilityService.instance != null
        if (live) return AccessibilityState.CONNECTED
        val enabled = isEnabledInSettings(context)
        return resolveState(
            liveConnected = false,
            enabledInSettings = enabled,
            withinGraceWindow = elapsedSinceCheckMs < RECONNECT_GRACE_MS,
        )
    }

    fun isEnabledInSettings(context: Context): Boolean {
        val pkg = context.packageName
        val serviceClass = ControlAccessibilityService::class.java.name
        val am = context.getSystemService(AccessibilityManager::class.java)
        val listedByManager = runCatching {
            am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any { info ->
                    val svc = info.resolveInfo?.serviceInfo
                    svc != null && svc.packageName == pkg && svc.name == serviceClass
                } == true
        }.getOrDefault(false)
        if (listedByManager) return true

        val raw = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        }.getOrNull()
        return containsServiceComponent(raw, pkg, serviceClass)
    }

    internal fun resolveState(
        liveConnected: Boolean,
        enabledInSettings: Boolean,
        withinGraceWindow: Boolean,
    ): AccessibilityState = when {
        liveConnected -> AccessibilityState.CONNECTED
        !enabledInSettings -> AccessibilityState.DISABLED
        withinGraceWindow -> AccessibilityState.RECONNECTING
        else -> AccessibilityState.KILLED_BY_SYSTEM
    }

    internal fun containsServiceComponent(
        rawSetting: String?,
        packageName: String,
        serviceClassName: String,
    ): Boolean {
        if (rawSetting.isNullOrBlank()) return false
        val shortClass = if (serviceClassName.startsWith("$packageName.")) {
            serviceClassName.removePrefix(packageName)
        } else {
            serviceClassName
        }
        val expectedFull = "$packageName/$serviceClassName"
        val expectedShort = "$packageName/$shortClass"
        return rawSetting.split(':').any { token ->
            val trimmed = token.trim()
            trimmed == expectedFull || trimmed == expectedShort
        }
    }

    /**
     * Best-effort shortcut to OEM Autostart / Battery unrestricted settings so users can
     * prevent aggressive task killers (e.g., Xiaomi HyperOS/MIUI) from dropping Accessibility.
     */
    fun buildKeepAliveIntent(context: Context): Intent {
        val pm = context.packageManager
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val candidates = buildList {
            if (manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco")) {
                add(
                    Intent().setComponent(
                        ComponentName(
                            "com.miui.securitycenter",
                            "com.miui.permcenter.autostart.AutoStartManagementActivity",
                        ),
                    ),
                )
            }
            add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            add(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", context.packageName, null)),
            )
        }
        return candidates.firstOrNull { pm.resolveActivity(it, 0) != null }
            ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", context.packageName, null))
    }
}
