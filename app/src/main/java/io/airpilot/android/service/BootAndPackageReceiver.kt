// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restores Always-Ready standby after device reboot or app self-update.
 */
class BootAndPackageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            runCatching { KeepAliveService.sync(context.applicationContext) }
        }
    }
}
