// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.accessibility.AccessibilityHealth
import io.airpilot.android.accessibility.AccessibilityState
import io.airpilot.android.accessibility.SecureSettingsRebinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityHealthTest {

    private val pkg = "io.airpilot.android"
    private val cls = "io.airpilot.android.service.ControlAccessibilityService"

    @Test
    fun `containsServiceComponent matches full and shorthand component names`() {
        assertTrue(AccessibilityHealth.containsServiceComponent("$pkg/$cls", pkg, cls))
        assertTrue(
            AccessibilityHealth.containsServiceComponent(
                "com.other.app/.OtherService:$pkg/.service.ControlAccessibilityService",
                pkg,
                cls,
            ),
        )
    }

    @Test
    fun `containsServiceComponent rejects null empty and mismatched entries`() {
        assertFalse(AccessibilityHealth.containsServiceComponent(null, pkg, cls))
        assertFalse(AccessibilityHealth.containsServiceComponent("", pkg, cls))
        assertFalse(AccessibilityHealth.containsServiceComponent("$pkg.debug/$cls", pkg, cls))
        assertFalse(AccessibilityHealth.containsServiceComponent("com.other.app/$cls", pkg, cls))
    }

    @Test
    fun `resolveState distinguishes connected reconnecting killed and disabled`() {
        assertEquals(
            AccessibilityState.CONNECTED,
            AccessibilityHealth.resolveState(liveConnected = true, enabledInSettings = false, withinGraceWindow = false),
        )
        assertEquals(
            AccessibilityState.RECONNECTING,
            AccessibilityHealth.resolveState(liveConnected = false, enabledInSettings = true, withinGraceWindow = true),
        )
        assertEquals(
            AccessibilityState.KILLED_BY_SYSTEM,
            AccessibilityHealth.resolveState(liveConnected = false, enabledInSettings = true, withinGraceWindow = false),
        )
        assertEquals(
            AccessibilityState.DISABLED,
            AccessibilityHealth.resolveState(liveConnected = false, enabledInSettings = false, withinGraceWindow = true),
        )
        assertEquals(
            AccessibilityState.DISABLED,
            AccessibilityHealth.resolveState(liveConnected = false, enabledInSettings = false, withinGraceWindow = false),
        )
    }

    @Test
    fun `isXiaomiFamily detects Xiaomi Redmi POCO and BlackShark case-insensitively`() {
        assertTrue(AccessibilityHealth.isXiaomiFamily("Xiaomi"))
        assertTrue(AccessibilityHealth.isXiaomiFamily("redmi"))
        assertTrue(AccessibilityHealth.isXiaomiFamily("POCO"))
        assertTrue(AccessibilityHealth.isXiaomiFamily("BlackShark"))
        assertFalse(AccessibilityHealth.isXiaomiFamily("Google"))
        assertFalse(AccessibilityHealth.isXiaomiFamily("Samsung"))
        assertFalse(AccessibilityHealth.isXiaomiFamily("OnePlus"))
        assertFalse(AccessibilityHealth.isXiaomiFamily(""))
    }

    @Test
    fun `shouldExcludeFromRecents keeps app visible by default unless explicitly opted in`() {
        assertFalse(
            AccessibilityHealth.shouldExcludeFromRecents(
                setupComplete = true,
                isHomeStage = true,
                alwaysReadyKeepAlive = true,
                leavingForExternalFlow = false,
            ),
        )
        assertTrue(
            AccessibilityHealth.shouldExcludeFromRecents(
                setupComplete = true,
                isHomeStage = true,
                alwaysReadyKeepAlive = true,
                leavingForExternalFlow = false,
                hideFromRecentsOptIn = true,
            ),
        )
        assertFalse(
            AccessibilityHealth.shouldExcludeFromRecents(
                setupComplete = false,
                isHomeStage = true,
                alwaysReadyKeepAlive = true,
                hideFromRecentsOptIn = true,
            ),
        )
        assertFalse(
            AccessibilityHealth.shouldExcludeFromRecents(
                setupComplete = true,
                isHomeStage = false,
                alwaysReadyKeepAlive = true,
                hideFromRecentsOptIn = true,
            ),
        )
        assertFalse(
            AccessibilityHealth.shouldExcludeFromRecents(
                setupComplete = true,
                isHomeStage = true,
                alwaysReadyKeepAlive = false,
                hideFromRecentsOptIn = true,
            ),
        )
        assertFalse(
            AccessibilityHealth.shouldExcludeFromRecents(
                setupComplete = true,
                isHomeStage = true,
                alwaysReadyKeepAlive = true,
                leavingForExternalFlow = true,
                hideFromRecentsOptIn = true,
            ),
        )
    }

    @Test
    fun `adbGrantCommand builds exact WRITE_SECURE_SETTINGS grant for release and debug packages`() {
        assertEquals(
            "adb shell pm grant io.airpilot.android android.permission.WRITE_SECURE_SETTINGS",
            SecureSettingsRebinder.adbGrantCommand("io.airpilot.android"),
        )
        assertEquals(
            "adb shell pm grant io.airpilot.android.debug android.permission.WRITE_SECURE_SETTINGS",
            SecureSettingsRebinder.adbGrantCommand("io.airpilot.android.debug"),
        )
    }
}
