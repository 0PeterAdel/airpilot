// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.service

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** A fresh system dialog is required for each recording. Never persist or reuse its result. */
class RecordingConsentActivity : ComponentActivity() {
    private val requestId get() = intent.getStringExtra(ScreenRecorderService.REQUEST_ID)
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val grant = result.data
        if (result.resultCode == Activity.RESULT_OK && grant != null && ScreenRecorderService.isPending(requestId)) {
            runCatching {
                startForegroundService(Intent(this, ScreenRecorderService::class.java)
                    .putExtra(ScreenRecorderService.REQUEST_ID, requestId)
                    .putExtra(ScreenRecorderService.GRANT, grant))
            }.onFailure { ScreenRecorderService.decline(requestId) }
        } else {
            ScreenRecorderService.decline(requestId)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ScreenRecorderService.isPending(requestId)) {
            finish()
            return
        }
        if (savedInstanceState == null) {
            runCatching {
                val manager = getSystemService(MediaProjectionManager::class.java) ?: error("Missing projection service")
                val captureIntent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
                } else {
                    manager.createScreenCaptureIntent()
                }
                consent.launch(captureIntent)
            }.onFailure {
                ScreenRecorderService.decline(requestId)
                finish()
            }
        }
    }
}
