// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.ui.SetupStage
import org.junit.Assert.assertEquals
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
}
