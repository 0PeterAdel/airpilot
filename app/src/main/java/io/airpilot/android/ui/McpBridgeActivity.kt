// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.airpilot.android.R
import io.airpilot.android.bridge.AirPilotPluginDescriptor
import io.airpilot.android.bridge.BridgeRuntimeState
import io.airpilot.android.bridge.NgrokState
import io.airpilot.android.bridge.PluginRegistry
import io.airpilot.android.bridge.RootBridgeConfig
import io.airpilot.android.bridge.RootBridgeConfigStore
import io.airpilot.android.bridge.RootBroker
import io.airpilot.android.bridge.RootBrokerMode
import io.airpilot.android.bridge.RootMcpBridgeService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dark OLED settings & live control screen for the Root MCP + ngrok Bridge plugin,
 * styled identically to [ProviderSettingsActivity] and [RoutinesActivity].
 */
class McpBridgeActivity : ComponentActivity() {
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var store: RootBridgeConfigStore
    private var pluginDescriptor: AirPilotPluginDescriptor? = null

    private lateinit var serviceBadge: TextView
    private lateinit var rootBadge: TextView
    private lateinit var ngrokBadge: TextView
    private lateinit var endpointValue: TextView
    private lateinit var ngrokErrorText: TextView
    private lateinit var suCheckStatus: TextView
    private lateinit var auditSummaryText: TextView

    private lateinit var bridgeSwitch: Switch
    private lateinit var rootSwitch: Switch
    private lateinit var ngrokSwitch: Switch
    private lateinit var brokerModeRow: LinearLayout

    private lateinit var ngrokTokenInput: EditText
    private lateinit var ngrokTokenStatus: TextView
    private lateinit var ngrokBinInput: EditText

    private lateinit var bearerTokenText: TextView
    private lateinit var revealTokenBtn: Button

    private var suppressSwitchCallbacks = false
    private var tokenRevealed = false
    private var selectedBrokerMode: RootBrokerMode = RootBrokerMode.SU_C

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = RootBridgeConfigStore(this)
        pluginDescriptor = PluginRegistry.loadRootMcpPlugin(this)
        val initialCfg = store.load()
        selectedBrokerMode = initialCfg.brokerMode

        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG)
            isFillViewport = true
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT)
        UiKit.applySystemBarPadding(scroll, content, horizDp = 22, topExtraDp = 12, bottomExtraDp = 28)

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 16))
        }
        header.addView(
            UiKit.backButton(this) { finish() },
            LinearLayout.LayoutParams(UiKit.dp(this, 42), UiKit.dp(this, 42)),
        )
        header.addView(
            UiKit.pageTitle(this, getString(R.string.mcp_bridge_title)).apply {
                textSize = 22f
                setPadding(UiKit.dp(this@McpBridgeActivity, 12), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        val verLabel = "v${pluginDescriptor?.version ?: "1.6.0-beta.2"}"
        header.addView(UiKit.badge(this, verLabel, 0x2622d3ee, UiKit.CYAN))
        content.addView(header)

        // 1. Live Status Card
        val statusCard = UiKit.card(this)
        statusCard.addView(UiKit.sectionTitle(this, getString(R.string.mcp_status_section)))

        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 6), 0, UiKit.dp(this@McpBridgeActivity, 8))
        }
        serviceBadge = UiKit.badge(this, "STOPPED", 0x1affffff, UiKit.MUTED)
        rootBadge = UiKit.badge(this, "ROOT OFF", 0x1affffff, UiKit.MUTED)
        ngrokBadge = UiKit.badge(this, "NGROK OFF", 0x1affffff, UiKit.MUTED)
        badgeRow.addView(serviceBadge)
        badgeRow.addView(
            rootBadge,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@McpBridgeActivity, 8)
            },
        )
        badgeRow.addView(
            ngrokBadge,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@McpBridgeActivity, 8)
            },
        )
        statusCard.addView(badgeRow)

        statusCard.addView(UiKit.caption(this, getString(R.string.mcp_endpoint_label)))
        endpointValue = TextView(this).apply {
            text = "http://${RootBridgeConfig.DEFAULT_BIND_HOST}:${RootBridgeConfig.DEFAULT_BIND_PORT}/mcp"
            setTextColor(UiKit.CYAN)
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 2), 0, UiKit.dp(this@McpBridgeActivity, 6))
        }
        statusCard.addView(endpointValue)

        ngrokErrorText = UiKit.caption(this, "").apply {
            setTextColor(UiKit.AMBER)
            textSize = 12.5f
        }
        statusCard.addView(ngrokErrorText)

        suCheckStatus = UiKit.caption(this, getString(R.string.mcp_root_check_idle)).apply {
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 4), 0, UiKit.dp(this@McpBridgeActivity, 8))
        }
        statusCard.addView(suCheckStatus)

        val statusBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val copyEndpointBtn = UiKit.pillButton(this, getString(R.string.mcp_copy_endpoint_btn), primary = true).apply {
            setOnClickListener {
                val url = RootMcpBridgeService.state.value.preferredMcpEndpointUrl()
                copyToClipboard("AirPilot MCP Endpoint", url)
                Toast.makeText(this@McpBridgeActivity, getString(R.string.mcp_toast_url_copied, url), Toast.LENGTH_SHORT).show()
            }
        }
        val checkRootBtn = UiKit.pillButton(this, getString(R.string.mcp_check_root_btn), primary = false).apply {
            setOnClickListener { runRootCheck() }
        }
        statusBtnRow.addView(
            copyEndpointBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.2f).apply {
                marginEnd = UiKit.dp(this@McpBridgeActivity, 8)
            },
        )
        statusBtnRow.addView(checkRootBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.9f))
        statusCard.addView(statusBtnRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        auditSummaryText = UiKit.caption(this, "").apply {
            textSize = 12f
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 8), 0, 0)
        }
        statusCard.addView(auditSummaryText)
        content.addView(statusCard)

        // 2. Service & Root Controls Card
        val controlsCard = UiKit.card(this)
        controlsCard.addView(UiKit.sectionTitle(this, getString(R.string.mcp_controls_section)))

        bridgeSwitch = Switch(this).apply {
            text = getString(R.string.mcp_toggle_bridge)
            setTextColor(UiKit.TEXT)
            isChecked = initialCfg.bridgeEnabled || RootMcpBridgeService.isRunning
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 8), 0, UiKit.dp(this@McpBridgeActivity, 8))
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                if (checked) {
                    RootMcpBridgeService.start(this@McpBridgeActivity)
                } else {
                    RootMcpBridgeService.stop(this@McpBridgeActivity)
                }
            }
        }
        rootSwitch = Switch(this).apply {
            text = getString(R.string.mcp_toggle_root)
            setTextColor(UiKit.TEXT)
            isChecked = initialCfg.rootEnabled
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 8), 0, UiKit.dp(this@McpBridgeActivity, 8))
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                store.setRootEnabled(checked)
                RootMcpBridgeService.reloadConfig(this@McpBridgeActivity)
                Toast.makeText(
                    this@McpBridgeActivity,
                    getString(if (checked) R.string.mcp_toast_root_on else R.string.mcp_toast_root_off),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        ngrokSwitch = Switch(this).apply {
            text = getString(R.string.mcp_toggle_ngrok)
            setTextColor(UiKit.TEXT)
            isChecked = initialCfg.autoStartNgrok
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 8), 0, UiKit.dp(this@McpBridgeActivity, 8))
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                store.setAutoStartNgrok(checked)
                RootMcpBridgeService.reloadConfig(this@McpBridgeActivity)
            }
        }
        controlsCard.addView(bridgeSwitch)
        controlsCard.addView(rootSwitch)
        controlsCard.addView(ngrokSwitch)

        controlsCard.addView(
            UiKit.caption(this, getString(R.string.mcp_broker_mode_label)).apply {
                setPadding(0, UiKit.dp(this@McpBridgeActivity, 6), 0, 0)
            },
        )
        brokerModeRow = UiKit.selectorRow(this, selectedBrokerMode.label) {
            showBrokerModeSheet()
        }
        controlsCard.addView(brokerModeRow)
        content.addView(controlsCard)

        // 3. Auth & Tunnel Card
        val authCard = UiKit.card(this)
        authCard.addView(UiKit.sectionTitle(this, getString(R.string.mcp_security_section)))

        authCard.addView(UiKit.caption(this, getString(R.string.mcp_bearer_label)))
        bearerTokenText = TextView(this).apply {
            setTextColor(UiKit.TEXT)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            background = UiKit.roundedBg(this@McpBridgeActivity, UiKit.SURFACE_ALT, 12, UiKit.BORDER)
            setPadding(
                UiKit.dp(this@McpBridgeActivity, 12),
                UiKit.dp(this@McpBridgeActivity, 10),
                UiKit.dp(this@McpBridgeActivity, 12),
                UiKit.dp(this@McpBridgeActivity, 10),
            )
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@McpBridgeActivity, 6)
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 8)
            }
        }
        authCard.addView(bearerTokenText)

        val tokenBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 14)
            }
        }
        revealTokenBtn = UiKit.pillButton(this, getString(R.string.mcp_reveal_btn), primary = false).apply {
            setOnClickListener {
                tokenRevealed = !tokenRevealed
                renderBearerToken()
            }
        }
        val copyTokenBtn = UiKit.pillButton(this, getString(R.string.mcp_copy_token_btn), primary = false).apply {
            setOnClickListener {
                copyToClipboard("AirPilot MCP Bearer Token", store.getOrCreateBearerToken())
                Toast.makeText(this@McpBridgeActivity, getString(R.string.mcp_toast_token_copied), Toast.LENGTH_SHORT).show()
            }
        }
        val rotateTokenBtn = UiKit.pillButton(
            this,
            getString(R.string.mcp_rotate_token_btn),
            primary = false,
            fill = 0x22ef4444,
            ink = UiKit.DANGER,
            strokeColor = 0x55ef4444,
        ).apply {
            setOnClickListener { confirmRotateToken() }
        }
        tokenBtnRow.addView(
            revealTokenBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 6) },
        )
        tokenBtnRow.addView(
            copyTokenBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 6) },
        )
        tokenBtnRow.addView(rotateTokenBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        authCard.addView(tokenBtnRow)

        authCard.addView(UiKit.caption(this, getString(R.string.mcp_ngrok_token_label)))
        ngrokTokenStatus = UiKit.caption(this, "").apply { textSize = 12f }
        authCard.addView(ngrokTokenStatus)
        ngrokTokenInput = UiKit.field(this, getString(R.string.mcp_ngrok_token_hint), password = true)
        authCard.addView(ngrokTokenInput)

        authCard.addView(UiKit.caption(this, getString(R.string.mcp_ngrok_bin_label)))
        ngrokBinInput = UiKit.field(this, "/data/data/com.termux/files/usr/bin/ngrok").apply {
            setText(initialCfg.ngrokBinaryPath)
        }
        authCard.addView(ngrokBinInput)

        val saveTunnelBtn = UiKit.pillButton(this, getString(R.string.mcp_save_tunnel_btn), primary = false).apply {
            setOnClickListener { saveTunnelSettings() }
        }
        authCard.addView(saveTunnelBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(authCard)

        // 4. Registered Plugin & Tools Card
        val pluginCard = UiKit.card(this)
        pluginCard.addView(UiKit.sectionTitle(this, getString(R.string.mcp_tools_section)))
        val desc = pluginDescriptor
        val toolsList = desc?.tools ?: listOf(
            "health",
            "device.shell_su",
            "device.fs_list",
            "device.fs_read",
            "device.fs_write",
            "device.screen_capture",
            "device.screen_stream",
            "device.input_control",
        )
        pluginCard.addView(
            UiKit.caption(
                this,
                getString(
                    R.string.mcp_plugin_meta,
                    desc?.name ?: "airpilot-root-mcp-bridge",
                    toolsList.size,
                ),
            ).apply {
                setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 8))
            },
        )
        toolsList.forEach { toolName ->
            val row = TextView(this).apply {
                text = "• $toolName"
                setTextColor(UiKit.TEXT)
                textSize = 13f
                typeface = Typeface.MONOSPACE
                setPadding(0, UiKit.dp(this@McpBridgeActivity, 3), 0, UiKit.dp(this@McpBridgeActivity, 3))
            }
            pluginCard.addView(row)
        }
        content.addView(pluginCard)

        setContentView(scroll)
        renderBearerToken()
        renderNgrokTokenStatus()
        renderAuditSummary()

        uiScope.launch {
            RootMcpBridgeService.state.collect { state ->
                renderRuntimeState(state)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val cfg = store.load()
        suppressSwitchCallbacks = true
        bridgeSwitch.isChecked = RootMcpBridgeService.isRunning || cfg.bridgeEnabled
        rootSwitch.isChecked = cfg.rootEnabled
        ngrokSwitch.isChecked = cfg.autoStartNgrok
        suppressSwitchCallbacks = false
        renderAuditSummary()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun renderRuntimeState(state: BridgeRuntimeState) {
        if (state.running) {
            serviceBadge.text = "LIVE"
            serviceBadge.setTextColor(UiKit.GREEN)
            serviceBadge.background = UiKit.roundedBg(this, 0x2622c55e, 999, 0)
        } else {
            serviceBadge.text = "STOPPED"
            serviceBadge.setTextColor(UiKit.MUTED)
            serviceBadge.background = UiKit.roundedBg(this, 0x1affffff, 999, 0)
        }

        if (state.rootEnabled) {
            rootBadge.text = "ROOT ON"
            rootBadge.setTextColor(UiKit.AMBER)
            rootBadge.background = UiKit.roundedBg(this, 0x26f59e0b, 999, 0)
        } else {
            rootBadge.text = "ROOT OFF"
            rootBadge.setTextColor(UiKit.MUTED)
            rootBadge.background = UiKit.roundedBg(this, 0x1affffff, 999, 0)
        }

        val (ngText, ngBg, ngInk) = when (state.ngrokStatus.state) {
            NgrokState.ONLINE -> Triple("NGROK LIVE", 0x2622c55e, UiKit.GREEN)
            NgrokState.STARTING -> Triple("NGROK STARTING", 0x2622d3ee, UiKit.CYAN)
            NgrokState.BACKOFF -> Triple("NGROK RETRY #${state.ngrokStatus.attempt}", 0x26f59e0b, UiKit.AMBER)
            NgrokState.BINARY_MISSING -> Triple("NO NGROK BIN", 0x26ef4444, UiKit.DANGER)
            NgrokState.ERROR -> Triple("NGROK ERROR", 0x26ef4444, UiKit.DANGER)
            NgrokState.STOPPED -> Triple("LOCAL ONLY", 0x1affffff, UiKit.MUTED)
        }
        ngrokBadge.text = ngText
        ngrokBadge.setTextColor(ngInk)
        ngrokBadge.background = UiKit.roundedBg(this, ngBg, 999, 0)

        endpointValue.text = state.preferredMcpEndpointUrl()
        ngrokErrorText.text = state.lastError ?: state.ngrokStatus.lastError.orEmpty()

        suppressSwitchCallbacks = true
        bridgeSwitch.isChecked = state.running
        rootSwitch.isChecked = state.rootEnabled
        suppressSwitchCallbacks = false
    }

    private fun renderBearerToken() {
        val raw = store.getOrCreateBearerToken()
        bearerTokenText.text = if (tokenRevealed) raw else RootBridgeConfigStore.maskSecret(raw)
        revealTokenBtn.text = getString(if (tokenRevealed) R.string.mcp_hide_btn else R.string.mcp_reveal_btn)
    }

    private fun renderNgrokTokenStatus() {
        val saved = store.getNgrokAuthToken()
        ngrokTokenStatus.text = if (saved.isNotBlank()) {
            getString(R.string.mcp_ngrok_token_saved, RootBridgeConfigStore.maskSecret(saved))
        } else {
            getString(R.string.mcp_ngrok_token_unset)
        }
    }

    private fun renderAuditSummary() {
        val file = store.auditLogFile()
        val lines = runCatching { if (file.exists()) file.readLines().size else 0 }.getOrDefault(0)
        auditSummaryText.text = getString(R.string.mcp_audit_summary, file.name, lines)
    }

    private fun showBrokerModeSheet() {
        val options = RootBrokerMode.entries.map { mode ->
            DarkSheets.SheetOption(
                id = mode.id,
                title = mode.label,
                subtitle = if (mode == RootBrokerMode.SU_C) {
                    "Isolated su -c per command with 120s timeout & audit log"
                } else {
                    "Uses su -c first with Shizuku fallback metadata"
                },
            )
        }
        DarkSheets.showPickerSheet(
            context = this,
            title = getString(R.string.mcp_broker_mode_label),
            options = options,
            selectedId = selectedBrokerMode.id,
            searchable = false,
        ) { chosen ->
            selectedBrokerMode = RootBrokerMode.fromId(chosen.id)
            store.setBrokerMode(selectedBrokerMode)
            brokerModeRow.findViewWithTag<TextView>("value")?.text = selectedBrokerMode.label
            RootMcpBridgeService.reloadConfig(this)
        }
    }

    private fun confirmRotateToken() {
        DarkSheets.showConfirmSheet(
            context = this,
            title = getString(R.string.mcp_rotate_confirm_title),
            message = getString(R.string.mcp_rotate_confirm_body),
            confirmLabel = getString(R.string.mcp_rotate_token_btn),
            destructive = true,
        ) {
            store.rotateBearerToken()
            renderBearerToken()
            Toast.makeText(this, getString(R.string.mcp_toast_token_rotated), Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveTunnelSettings() {
        val newToken = ngrokTokenInput.text?.toString()?.trim().orEmpty()
        if (newToken.isNotEmpty()) {
            store.setNgrokAuthToken(newToken)
            ngrokTokenInput.setText("")
        }
        store.setNgrokBinaryPath(ngrokBinInput.text?.toString()?.trim().orEmpty())
        renderNgrokTokenStatus()
        RootMcpBridgeService.reloadConfig(this)
        Toast.makeText(this, getString(R.string.mcp_toast_tunnel_saved), Toast.LENGTH_SHORT).show()
    }

    private fun runRootCheck() {
        suCheckStatus.text = getString(R.string.mcp_root_checking)
        suCheckStatus.setTextColor(UiKit.CYAN)
        uiScope.launch {
            val res = withContext(Dispatchers.IO) {
                RootBroker(isRootEnabled = { true }).checkRootAvailability(timeoutSec = 5)
            }
            if (isFinishing || isDestroyed) return@launch
            if (res.available) {
                suCheckStatus.text = getString(R.string.mcp_root_ok, res.uidOutput.ifBlank { "uid=0(root)" })
                suCheckStatus.setTextColor(UiKit.GREEN)
            } else {
                suCheckStatus.text = getString(R.string.mcp_root_unavailable, res.error ?: "su not found")
                suCheckStatus.setTextColor(UiKit.AMBER)
            }
        }
    }

    private fun copyToClipboard(label: String, value: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
    }
}
