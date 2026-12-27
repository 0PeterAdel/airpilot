// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.airpilot.android.agent.AppLauncher
import io.airpilot.android.bridge.RootBridgeConfigStore
import io.airpilot.android.bridge.RootMcpBridgeService
import io.airpilot.android.scheduler.TaskScheduler
import io.airpilot.android.wake.WakeProfileStore
import io.airpilot.android.wake.WakeWordService

/**
 * Restores Always-Ready standby and the Root MCP + ngrok Bridge after device reboot or app
 * self-update, posts a safe 1-tap resume notification for Wake Word on Android 14/15, and
 * refreshes the in-memory [AppLauncher] cache when apps are installed or removed.
 */
class BootAndPackageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appCtx = context.applicationContext
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                runCatching { KeepAliveService.sync(appCtx) }
                runCatching { TaskScheduler.rescheduleAll(appCtx) }
                if (runCatching { RootBridgeConfigStore(appCtx).isBridgeEnabled() }.getOrDefault(false)) {
                    runCatching { RootMcpBridgeService.start(appCtx) }
                }
                // Android 14/15 forbids starting microphone FGS from boot broadcast; notify user cleanly instead.
                if (runCatching { WakeProfileStore(appCtx).isWakeEnabled() }.getOrDefault(false)) {
                    runCatching { WakeWordService.postBootResumeNotification(appCtx) }
                }
            }
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED,
            -> {
                AppLauncher.invalidateCache()
                AppLauncher.warmCacheAsync(appCtx)
            }
        }
    }
}
