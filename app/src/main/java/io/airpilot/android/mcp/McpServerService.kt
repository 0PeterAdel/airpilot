// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.mcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.airpilot.android.R
import io.airpilot.android.ui.McpBridgeActivity

/**
 * Foreground Service hosting AirPilot's local Wi-Fi / Tailscale MCP Streamable HTTP server.
 */
class McpServerService : Service() {
    companion object {
        const val CHANNEL_ID = "airpilot_mcp_server"
        const val NOTIFICATION_ID = 5
        const val ACTION_STOP = "io.airpilot.android.MCP_SERVER_STOP"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var listeningPort: Int = McpConstants.DEFAULT_PORT
            private set

        fun start(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.startForegroundService(Intent(appCtx, McpServerService::class.java))
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching { appCtx.stopService(Intent(appCtx, McpServerService::class.java)) }
        }

        fun sync(context: Context) {
            val appCtx = context.applicationContext
            if (McpConfigStore(appCtx).serverEnabled) start(appCtx) else stop(appCtx)
        }
    }

    private var server: McpHttpServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            McpConfigStore(applicationContext).serverEnabled = false
            stopSelf()
            return START_NOT_STICKY
        }

        val store = McpConfigStore(applicationContext)
        val port = store.serverPort
        val notification = buildNotification(port)
        val startedFgs = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrDefault(false)
        if (!startedFgs) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (server == null || server?.isRunning() != true) {
            val dispatcher = McpServerDispatcher { toolName, args ->
                McpToolBridge.execute(applicationContext, toolName, args)
            }
            val srv = McpHttpServer(
                port = port,
                tokenProvider = { McpConfigStore(applicationContext).getOrCreateToken() },
                dispatcher = dispatcher,
            )
            val ok = runCatching {
                srv.start()
                true
            }.getOrDefault(false)
            if (!ok) {
                stopSelf()
                return START_NOT_STICKY
            }
            server = srv
            listeningPort = srv.actualPort
        }
        isRunning = true
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        runCatching { server?.close() }
        server = null
        super.onDestroy()
    }

    private fun buildNotification(port: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.mcp_notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        nm?.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            this,
            51,
            Intent(this, McpBridgeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            52,
            Intent(this, McpServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(getString(R.string.mcp_notif_title))
            .setContentText(getString(R.string.mcp_notif_body, port))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.stop), stopIntent)
            .build()
    }
}
