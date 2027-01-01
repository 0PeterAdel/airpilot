// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import io.airpilot.android.R
import io.airpilot.android.ui.McpBridgeActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class BridgeRuntimeState(
    val running: Boolean = false,
    val rootEnabled: Boolean = false,
    val brokerMode: RootBrokerMode = RootBrokerMode.SU_C,
    val bindHost: String = RootBridgeConfig.DEFAULT_BIND_HOST,
    val bindPort: Int = RootBridgeConfig.DEFAULT_BIND_PORT,
    val autoStartNgrok: Boolean = false,
    val ngrokStatus: NgrokStatus = NgrokStatus(),
    val lastError: String? = null,
    val recentRequests: List<BridgeRequestLogEntry> = emptyList(),
) {
    fun preferredMcpEndpointUrl(): String {
        val publicUrl = ngrokStatus.publicUrl?.trimEnd('/')
        return if (!publicUrl.isNullOrBlank()) {
            "$publicUrl/mcp"
        } else {
            "http://$bindHost:$bindPort/mcp"
        }
    }

    fun preferredBaseUrl(): String {
        val publicUrl = ngrokStatus.publicUrl?.trimEnd('/')
        return if (!publicUrl.isNullOrBlank()) {
            publicUrl
        } else {
            "http://$bindHost:$bindPort"
        }
    }
}

/**
 * Persistent Android 15 Foreground Service (`specialUse|dataSync`) hosting the local
 * [LocalMcpHttpServer] on `127.0.0.1:8765` and supervising [NgrokSupervisor].
 *
 * Stays alive after UI `finish()`, holds WakeLock + WifiLock while active, and exposes
 * ongoing notification actions: **Copy URL**, **Toggle Root**, and **Stop**.
 */
class RootMcpBridgeService : Service() {
    companion object {
        const val CHANNEL_ID = "airpilot_root_mcp_bridge"
        const val NOTIFICATION_ID = 47

        const val ACTION_START = "io.airpilot.android.bridge.ACTION_START"
        const val ACTION_STOP = "io.airpilot.android.bridge.ACTION_STOP"
        const val ACTION_TOGGLE_ROOT = "io.airpilot.android.bridge.ACTION_TOGGLE_ROOT"
        const val ACTION_COPY_URL = "io.airpilot.android.bridge.ACTION_COPY_URL"
        const val ACTION_RELOAD_CONFIG = "io.airpilot.android.bridge.ACTION_RELOAD_CONFIG"

        private val _state = MutableStateFlow(BridgeRuntimeState())
        val state: StateFlow<BridgeRuntimeState> = _state.asStateFlow()

        val isRunning: Boolean
            get() = _state.value.running

        fun start(context: Context) {
            val appCtx = context.applicationContext
            RootBridgeConfigStore(appCtx).setBridgeEnabled(true)
            val intent = Intent(appCtx, RootMcpBridgeService::class.java).setAction(ACTION_START)
            runCatching { appCtx.startForegroundService(intent) }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            RootBridgeConfigStore(appCtx).setBridgeEnabled(false)
            runCatching { appCtx.stopService(Intent(appCtx, RootMcpBridgeService::class.java)) }
        }

        const val EXTRA_RESTART_NGROK = "restart_ngrok"

        fun reloadConfig(context: Context, restartNgrok: Boolean = false) {
            val appCtx = context.applicationContext
            if (!isRunning) {
                val cfg = RootBridgeConfigStore(appCtx).load()
                _state.value = _state.value.copy(
                    rootEnabled = cfg.rootEnabled,
                    brokerMode = cfg.brokerMode,
                    autoStartNgrok = cfg.autoStartNgrok,
                    bindPort = cfg.bindPort,
                )
                return
            }
            val intent = Intent(appCtx, RootMcpBridgeService::class.java)
                .setAction(ACTION_RELOAD_CONFIG)
                .putExtra(EXTRA_RESTART_NGROK, restartNgrok)
            runCatching { appCtx.startForegroundService(intent) }
        }

        fun toggleRootNow(context: Context) {
            val appCtx = context.applicationContext
            val store = RootBridgeConfigStore(appCtx)
            val next = !store.isRootEnabled()
            store.setRootEnabled(next)
            _state.value = _state.value.copy(rootEnabled = next)
            if (isRunning) {
                val intent = Intent(appCtx, RootMcpBridgeService::class.java).setAction(ACTION_RELOAD_CONFIG)
                runCatching { appCtx.startForegroundService(intent) }
            }
        }
    }

    private lateinit var store: RootBridgeConfigStore
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var rootBroker: RootBroker? = null
    private var mcpServer: LocalMcpHttpServer? = null
    private var ngrokSupervisor: NgrokSupervisor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var lastActiveNetworkHandle: Long? = null

    @Volatile
    private var networkLost: Boolean = false

    @Volatile
    private var rootEnabledFlag: Boolean = false

    @Volatile
    private var currentBrokerMode: RootBrokerMode = RootBrokerMode.SU_C

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = RootBridgeConfigStore(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        when (action) {
            ACTION_STOP -> {
                store.setBridgeEnabled(false)
                shutdownBridge()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_ROOT -> {
                val next = !store.isRootEnabled()
                store.setRootEnabled(next)
                rootEnabledFlag = next
                _state.value = _state.value.copy(rootEnabled = next)
                refreshNotification()
                Toast.makeText(
                    applicationContext,
                    getString(if (next) R.string.mcp_toast_root_on else R.string.mcp_toast_root_off),
                    Toast.LENGTH_SHORT,
                ).show()
                return START_STICKY
            }
            ACTION_COPY_URL -> {
                val url = _state.value.preferredMcpEndpointUrl()
                val cm = getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("AirPilot MCP URL", url))
                Toast.makeText(
                    applicationContext,
                    getString(R.string.mcp_toast_url_copied, url),
                    Toast.LENGTH_SHORT,
                ).show()
                return START_STICKY
            }
            ACTION_RELOAD_CONFIG -> {
                val cfg = store.load()
                rootEnabledFlag = cfg.rootEnabled
                currentBrokerMode = cfg.brokerMode
                _state.value = _state.value.copy(
                    rootEnabled = cfg.rootEnabled,
                    brokerMode = cfg.brokerMode,
                    autoStartNgrok = cfg.autoStartNgrok,
                )
                syncNgrok(cfg, forceRestart = intent?.getBooleanExtra(EXTRA_RESTART_NGROK, false) == true)
                refreshNotification()
                return START_STICKY
            }
        }

        val cfg = store.load()
        rootEnabledFlag = cfg.rootEnabled
        currentBrokerMode = cfg.brokerMode

        if (!promoteForeground(buildNotification())) {
            _state.value = _state.value.copy(
                running = false,
                lastError = "Unable to start foreground service notification",
            )
            stopSelf()
            return START_NOT_STICKY
        }

        acquireLocks()
        ensureServerStarted(cfg)
        syncNgrok(cfg)
        refreshNotification()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (runCatching { store.isBridgeEnabled() }.getOrDefault(false)) {
            runCatching {
                applicationContext.startForegroundService(
                    Intent(applicationContext, RootMcpBridgeService::class.java).setAction(ACTION_START),
                )
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        shutdownBridge()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteForeground(notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val combined = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            val primaryOk = runCatching {
                startForeground(NOTIFICATION_ID, notification, combined)
                true
            }.getOrDefault(false)
            if (primaryOk) return true
            // Fallback to specialUse alone if Android 15 dataSync quota blocks combined promotion.
            return runCatching {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                true
            }.getOrDefault(false)
        }
        return runCatching {
            startForeground(NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    private fun ensureServerStarted(cfg: RootBridgeConfig) {
        if (mcpServer?.isRunning() == true) {
            _state.value = _state.value.copy(
                running = true,
                rootEnabled = cfg.rootEnabled,
                brokerMode = cfg.brokerMode,
                autoStartNgrok = cfg.autoStartNgrok,
                lastError = null,
            )
            return
        }

        val broker = RootBroker(
            isRootEnabled = { rootEnabledFlag },
            auditLogFile = store.auditLogFile(),
            maxOutputBytes = cfg.maxPayloadBytes,
        )
        rootBroker = broker

        val pluginVersion = PluginRegistry.loadRootMcpPlugin(applicationContext)?.version ?: "1.6.0-beta.10"
        val server = LocalMcpHttpServer(
            bindHost = RootBridgeConfig.DEFAULT_BIND_HOST,
            requestedPort = cfg.bindPort,
            tokenProvider = { store.getOrCreateBearerToken() },
            rootBroker = broker,
            isRootEnabled = { rootEnabledFlag },
            brokerModeProvider = { currentBrokerMode },
            ngrokStatusProvider = { ngrokSupervisor?.status?.value ?: NgrokStatus() },
            maxPayloadBytes = cfg.maxPayloadBytes,
            serverVersion = pluginVersion,
            onRequestLogged = { entry ->
                val updated = (listOf(entry) + _state.value.recentRequests).take(10)
                _state.value = _state.value.copy(recentRequests = updated)
            },
        )
        runCatching {
            server.start()
            mcpServer = server
            _state.value = BridgeRuntimeState(
                running = true,
                rootEnabled = cfg.rootEnabled,
                brokerMode = cfg.brokerMode,
                bindHost = RootBridgeConfig.DEFAULT_BIND_HOST,
                bindPort = server.boundPort,
                autoStartNgrok = cfg.autoStartNgrok,
                ngrokStatus = ngrokSupervisor?.status?.value ?: NgrokStatus(),
                lastError = null,
                recentRequests = _state.value.recentRequests,
            )
        }.onFailure { err ->
            _state.value = _state.value.copy(
                running = false,
                lastError = err.message ?: "Failed to bind 127.0.0.1:${cfg.bindPort}",
            )
        }
    }

    private fun syncNgrok(cfg: RootBridgeConfig, forceRestart: Boolean = false) {
        if (!cfg.autoStartNgrok) {
            unregisterNetworkCallback()
            ngrokSupervisor?.stop()
            _state.value = _state.value.copy(ngrokStatus = NgrokStatus(state = NgrokState.STOPPED))
            return
        }
        registerNetworkCallback()
        val existing = ngrokSupervisor
        if (existing != null) {
            if (forceRestart) {
                existing.restart()
            } else {
                existing.start()
            }
            return
        }
        val sup = NgrokSupervisor(
            localPort = mcpServer?.boundPort ?: cfg.bindPort,
            ngrokApiPort = cfg.ngrokApiPort,
            binaryResolver = { NgrokBinaryManager.resolveBinary(applicationContext, store.load().ngrokBinaryPath) },
            authTokenProvider = { store.getNgrokAuthToken() },
            domainProvider = { store.getNgrokDomain() },
            dnsServersProvider = { resolveActiveDnsServers() },
            configFileDir = NgrokBinaryManager.bridgeDir(applicationContext),
        )
        ngrokSupervisor = sup
        serviceScope.launch {
            sup.status.collect { ngStatus ->
                _state.value = _state.value.copy(ngrokStatus = ngStatus)
                refreshNotification()
            }
        }
        sup.start()
    }

    private fun resolveActiveDnsServers(): List<String> = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return@runCatching emptyList()
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return@runCatching emptyList()
        lp.dnsServers.mapNotNull { it.hostAddress }
    }.getOrDefault(emptyList())

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        lastActiveNetworkHandle = runCatching { cm.activeNetwork?.networkHandle }.getOrNull()
        networkLost = false
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val handle = runCatching { network.networkHandle }.getOrNull()
                val prev = lastActiveNetworkHandle
                val switched = (prev != null && handle != null && prev != handle) || networkLost
                lastActiveNetworkHandle = handle
                networkLost = false
                ngrokSupervisor?.onNetworkChanged(networkSwitched = switched)
            }

            override fun onLost(network: Network) {
                val handle = runCatching { network.networkHandle }.getOrNull()
                if (handle == null || handle == lastActiveNetworkHandle) {
                    networkLost = true
                }
            }
        }
        val registered = runCatching {
            cm.registerDefaultNetworkCallback(cb)
            true
        }.getOrDefault(false)
        if (registered) {
            networkCallback = cb
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private fun shutdownBridge() {
        unregisterNetworkCallback()
        runCatching { ngrokSupervisor?.shutdown() }
        ngrokSupervisor = null
        runCatching { mcpServer?.stop() }
        mcpServer = null
        rootBroker = null
        releaseLocks()
        _state.value = BridgeRuntimeState(
            running = false,
            rootEnabled = runCatching { store.isRootEnabled() }.getOrDefault(false),
            brokerMode = currentBrokerMode,
            autoStartNgrok = runCatching { store.isAutoStartNgrok() }.getOrDefault(false),
            ngrokStatus = NgrokStatus(state = NgrokState.STOPPED),
        )
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = runCatching {
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "airpilot:root_mcp_bridge")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            wifiLock = runCatching {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wm?.createWifiLock(mode, "airpilot:root_mcp_bridge_wifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
        }
    }

    private fun releaseLocks() {
        val wl = wakeLock
        wakeLock = null
        if (wl != null && wl.isHeld) {
            runCatching { wl.release() }
        }
        val wifi = wifiLock
        wifiLock = null
        if (wifi != null && wifi.isHeld) {
            runCatching { wifi.release() }
        }
    }

    private fun refreshNotification() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.mcp_notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
        }
        nm?.createNotificationChannel(channel)

        val snap = _state.value
        val rootStateLabel = if (rootEnabledFlag) "ROOT ON" else "ROOT OFF"
        val title = getString(R.string.mcp_notif_title, rootStateLabel)
        val body = when {
            !snap.ngrokStatus.publicUrl.isNullOrBlank() -> snap.ngrokStatus.publicUrl
            snap.autoStartNgrok && snap.ngrokStatus.state == NgrokState.STARTING ->
                "${snap.bindHost}:${snap.bindPort} · ngrok starting…"
            snap.autoStartNgrok && snap.ngrokStatus.state == NgrokState.BACKOFF ->
                "${snap.bindHost}:${snap.bindPort} · ngrok retry #${snap.ngrokStatus.attempt}"
            snap.autoStartNgrok && snap.ngrokStatus.state == NgrokState.BINARY_MISSING ->
                "${snap.bindHost}:${snap.bindPort} · ngrok binary missing"
            else -> "http://${snap.bindHost}:${snap.bindPort} (local)"
        }

        val openIntent = PendingIntent.getActivity(
            this,
            470,
            Intent(this, McpBridgeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val copyIntent = PendingIntent.getService(
            this,
            471,
            Intent(this, RootMcpBridgeService::class.java).setAction(ACTION_COPY_URL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val toggleRootIntent = PendingIntent.getService(
            this,
            472,
            Intent(this, RootMcpBridgeService::class.java).setAction(ACTION_TOGGLE_ROOT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            473,
            Intent(this, RootMcpBridgeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_menu_mcp)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.mcp_notif_action_copy), copyIntent)
            .addAction(0, getString(R.string.mcp_notif_action_toggle_root), toggleRootIntent)
            .addAction(0, getString(R.string.mcp_notif_action_stop), stopIntent)
            .build()
    }
}
