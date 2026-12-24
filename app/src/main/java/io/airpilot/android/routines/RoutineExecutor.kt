// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.routines

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.util.Log
import io.airpilot.android.agent.AppLauncher
import io.airpilot.android.service.ControlAccessibilityService

/**
 * Executes Saved Routines 100% locally with zero AI tokens and zero internet required.
 */
object RoutineExecutor {
    data class RunReport(
        val ok: Boolean,
        val succeededSteps: Int,
        val totalSteps: Int,
        val summary: String,
    )

    fun executeSync(context: Context, routine: SavedRoutine): RunReport {
        val appCtx = context.applicationContext
        if (routine.steps.isEmpty()) {
            return RunReport(false, 0, 0, "Routine has no steps")
        }
        var okCount = 0
        val errors = mutableListOf<String>()

        routine.steps.forEachIndexed { idx, step ->
            val (ok, detail) = try {
                when (step.type) {
                    RoutineStepType.OPEN_APP -> AppLauncher.openApp(appCtx, step.arg1)
                    RoutineStepType.OPEN_SETTINGS -> AppLauncher.openSettings(appCtx, step.arg1.ifBlank { "settings" })
                    RoutineStepType.WEB_SEARCH -> AppLauncher.openWebSearch(appCtx, step.arg1)
                    RoutineStepType.OPEN_URL -> AppLauncher.openSafeUrl(appCtx, step.arg1)
                    RoutineStepType.DEVICE_SHORTCUT -> AppLauncher.executeDeviceShortcut(appCtx, step.arg1, step.arg2)
                    RoutineStepType.PRESS_KEY -> {
                        val ax = ControlAccessibilityService.instance
                        val action = when (step.arg1.lowercase()) {
                            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                            else -> -1
                        }
                        if (ax != null && action >= 0) {
                            val did = ax.performGlobalAction(action)
                            did to if (did) "Pressed ${step.arg1}" else "Failed ${step.arg1}"
                        } else {
                            false to "Controls unavailable for key ${step.arg1}"
                        }
                    }
                    RoutineStepType.WAIT -> {
                        Thread.sleep(step.delayMs.coerceIn(50L, 5_000L))
                        true to "Waited ${step.delayMs}ms"
                    }
                }
            } catch (e: Exception) {
                Log.w("AirPilot", "Routine step ${idx + 1} failed (${step.type.id})", e)
                false to (e.message ?: e.javaClass.simpleName)
            }

            if (ok) okCount++ else errors += detail
            if (step.type != RoutineStepType.WAIT && idx < routine.steps.lastIndex && step.delayMs > 0L) {
                runCatching { Thread.sleep(step.delayMs.coerceIn(50L, 2_000L)) }
            }
        }

        runCatching { RoutineDatabase(appCtx).recordRun(routine.id, System.currentTimeMillis()) }
        val allOk = okCount == routine.steps.size
        val summary = if (allOk) {
            "Ran '${routine.name}' ($okCount/${routine.steps.size} steps, 0 tokens)"
        } else {
            "Ran '${routine.name}' ($okCount/${routine.steps.size} ok; ${errors.firstOrNull().orEmpty()})"
        }
        return RunReport(ok = okCount > 0, succeededSteps = okCount, totalSteps = routine.steps.size, summary = summary)
    }
}
