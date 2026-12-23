// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.airpilot.android.agent.AppLauncher

/**
 * Restores Always-Ready standby after device reboot or app self-update,
 * and refreshes the in-memory [AppLauncher] cache when apps are installed or removed.
 */
class BootAndPackageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appCtx = context.applicationContext
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> runCatching { KeepAliveService.sync(appCtx) }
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
