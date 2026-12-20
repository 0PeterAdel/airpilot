// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.accessibility.AccessibilityHealth
import io.airpilot.android.accessibility.AccessibilityState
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
}
