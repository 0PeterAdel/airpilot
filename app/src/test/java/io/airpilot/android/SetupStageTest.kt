// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.ui.SetupStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStageTest {
    @Test
    fun newInstallShowsAppInfoBeforeAccessibilityFromAndroid13() {
        for (sdk in 33..37) {
            assertEquals(SetupStage.APP_INFO, SetupStage.afterProvider(sdk, connected = false, enabledInSettings = false))
        }
    }

    @Test
    fun android11And12GoDirectlyToAccessibility() {
        for (sdk in 30..32) {
            assertEquals(SetupStage.ACCESS, SetupStage.afterProvider(sdk, connected = false, enabledInSettings = false))
        }
    }

    @Test
    fun existingConnectionSkipsPermissionPrompts() {
        assertEquals(SetupStage.KEEP_ALIVE, SetupStage.afterProvider(34, connected = true, enabledInSettings = true))
    }

    @Test
    fun serviceEnabledButNotConnectedDoesNotCountAsReady() {
        assertEquals(SetupStage.ACCESS, SetupStage.afterProvider(34, connected = false, enabledInSettings = true))
    }

    @Test
    fun returningWithoutPermissionDoesNotAdvanceEitherGuide() {
        for (stage in listOf(SetupStage.APP_INFO, SetupStage.ACCESS)) {
            assertEquals(stage, stage.onControlsChanged(connected = false))
            assertEquals(SetupStage.KEEP_ALIVE, stage.onControlsChanged(connected = true))
        }
    }

    @Test
    fun lateConnectionDoesNotReopenSetupAfterSkip() {
        for (stage in listOf(SetupStage.WELCOME, SetupStage.KEEP_ALIVE, SetupStage.HOME)) {
            assertEquals(stage, stage.onControlsChanged(connected = true))
        }
    }

    @Test
    fun appInfoAdvancesOnlyAfterAConfirmedChange() {
        val stage = SetupStage.APP_INFO
        assertEquals(SetupStage.ACCESS, stage.onAppInfoReturn(wasRestricted = true, nowAllowed = true))
        assertEquals(stage, stage.onAppInfoReturn(wasRestricted = true, nowAllowed = false))
        assertEquals(stage, stage.onAppInfoReturn(wasRestricted = true, nowAllowed = null))
        assertEquals(stage, stage.onAppInfoReturn(wasRestricted = false, nowAllowed = true))
    }

    @Test
    fun appInfoResultCannotOverrideAConnectionOrReopenSetup() {
        val connected = SetupStage.APP_INFO.onControlsChanged(connected = true)
        assertEquals(SetupStage.KEEP_ALIVE, connected.onAppInfoReturn(wasRestricted = true, nowAllowed = true))
        assertEquals(SetupStage.HOME, SetupStage.HOME.onAppInfoReturn(wasRestricted = true, nowAllowed = true))
    }

    @Test
    fun onlyConnectedAndBatteryExemptControlsCompleteTheBatteryGuide() {
        val stage = SetupStage.KEEP_ALIVE
        assertTrue(stage.canFinishAutomatically(connected = true, batteryExempt = true))
        assertFalse(stage.canFinishAutomatically(connected = true, batteryExempt = false))
        assertFalse(stage.canFinishAutomatically(connected = false, batteryExempt = true))
        for (other in SetupStage.entries - stage) {
            assertFalse(other.canFinishAutomatically(connected = true, batteryExempt = true))
        }
    }
}
