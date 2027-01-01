// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

internal enum class SetupStage {
    WELCOME, APP_INFO, ACCESS, KEEP_ALIVE, HOME;

    companion object {
        fun afterProvider(sdk: Int, connected: Boolean, enabledInSettings: Boolean): SetupStage = when {
            connected -> KEEP_ALIVE
            sdk >= 33 && !enabledInSettings -> APP_INFO
            else -> ACCESS
        }
    }

    // Returning from Android settings alone does not prove that the user granted access.
    fun onControlsChanged(connected: Boolean): SetupStage = when {
        connected && (this == ACCESS || this == APP_INFO) -> KEEP_ALIVE
        else -> this
    }

    fun onAppInfoReturn(wasRestricted: Boolean, nowAllowed: Boolean?): SetupStage =
        if (this == APP_INFO && wasRestricted && nowAllowed == true) ACCESS else this

    fun canFinishAutomatically(connected: Boolean, batteryExempt: Boolean): Boolean =
        this == KEEP_ALIVE && connected && batteryExempt
}
