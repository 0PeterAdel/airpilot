// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.airpilot.android.R
import io.airpilot.android.bridge.AirPilotPluginDescriptor
import io.airpilot.android.bridge.BridgeRuntimeState
import io.airpilot.android.bridge.NgrokBinaryManager
import io.airpilot.android.bridge.NgrokState
import io.airpilot.android.bridge.PluginRegistry
import io.airpilot.android.bridge.RootAvailability
import io.airpilot.android.bridge.RootBridgeConfig
import io.airpilot.android.bridge.RootBridgeConfigStore
import io.airpilot.android.bridge.RootBroker
import io.airpilot.android.bridge.RootBrokerMode
import io.airpilot.android.bridge.RootManagerDetector
import io.airpilot.android.bridge.RootManagerInfo
import io.airpilot.android.bridge.RootMcpBridgeService
import io.airpilot.android.bridge.RootStatusKind
import io.airpilot.android.update.AppUpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Guided Dark OLED setup & control screen for AirPilot's Root MCP + ngrok Bridge plugin,
 * modeled directly on [WakeWordSetupActivity]'s step-by-step UX:
 *
 * - Step 1: Connect ngrok Account (Authtoken + recommended Static Domain — zero manual binary paths)
 * - Step 2: 1-Tap ngrok Tunnel Engine download with live progress bar (auto-stored in app files)
 * - Step 3: Automatic Root (`su -c`) verification with 1-tap Root Manager launcher on `error=13`
 * - Step 4: Live Bridge, Root Broker & ngrok controls — cleanly gated so tapping any control
 *   before prerequisites are ready scrolls smoothly to and highlights the exact setup step needed.
 */
class McpBridgeActivity : ComponentActivity() {
    companion object {
        private const val NGROK_TOKEN_PORTAL_URL = "https://dashboard.ngrok.com/get-started/your-authtoken"
        private const val NGROK_DOMAINS_PORTAL_URL = "https://dashboard.ngrok.com/domains"
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val reqTimeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private lateinit var store: RootBridgeConfigStore
    private var pluginDescriptor: AirPilotPluginDescriptor? = null

    private var downloadJob: Job? = null
    private var rootCheckJob: Job? = null
    private var lastRootCheck: RootAvailability? = null
    private var detectedRootManager: RootManagerInfo? = null
    private var editingNgrokAccount = false
    private var tokenRevealed = false
    private var updatingUi = false
    private var selectedBrokerMode: RootBrokerMode = RootBrokerMode.SU_C

    // View references
    private lateinit var scrollView: ScrollView

    // Step 1: ngrok Account (Authtoken + Domain)
    private lateinit var accountCard: LinearLayout
    private lateinit var accountBadge: TextView
    private lateinit var accountSub: TextView
    private lateinit var accountConnectedBanner: LinearLayout
    private lateinit var accountConnectedMeta: TextView
    private lateinit var randomDomainBanner: LinearLayout
    private lateinit var accountFormSection: LinearLayout
    private lateinit var ngrokTokenInput: EditText
    private lateinit var ngrokDomainInput: EditText
    private lateinit var saveAccountBtn: Button

    // Step 2: ngrok Engine Auto-Download
    private lateinit var engineCard: LinearLayout
    private lateinit var engineBadge: TextView
    private lateinit var engineSub: TextView
    private lateinit var engineProgress: ProgressBar
    private lateinit var downloadEngineBtn: Button

    // Step 3: Root Access Verification
    private lateinit var rootCard: LinearLayout
    private lateinit var rootStatusBadge: TextView
    private lateinit var rootStatusSub: TextView
    private lateinit var openRootMgrBtn: Button
    private lateinit var verifyRootBtn: Button

    // Step 4: Live Controls & Auth
    private lateinit var controlsCard: LinearLayout
    private lateinit var serviceBadge: TextView
    private lateinit var rootLiveBadge: TextView
    private lateinit var ngrokLiveBadge: TextView
    private lateinit var endpointValue: TextView
    private lateinit var runtimeErrorText: TextView
    private lateinit var copyEndpointBtn: Button
    private lateinit var bridgeSwitch: Switch
    private lateinit var rootSwitch: Switch
    private lateinit var ngrokSwitch: Switch
    private lateinit var brokerModeRow: LinearLayout
    private lateinit var bearerTokenText: TextView
    private lateinit var revealTokenBtn: Button
    private lateinit var recentRequestsLabel: TextView
    private lateinit var recentRequestsText: TextView

    // Step 5: Tools & Audit
    private lateinit var auditSummaryText: TextView

    private val resetAccountBorder = Runnable { accountCard.background = UiKit.roundedBg(this, UiKit.SURFACE, 16, UiKit.BORDER) }
    private val resetEngineBorder = Runnable { engineCard.background = UiKit.roundedBg(this, UiKit.SURFACE, 16, UiKit.BORDER) }
    private val resetRootBorder = Runnable { rootCard.background = UiKit.roundedBg(this, UiKit.SURFACE, 16, UiKit.BORDER) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = RootBridgeConfigStore(this)
        pluginDescriptor = PluginRegistry.loadRootMcpPlugin(this)
        detectedRootManager = RootManagerDetector.detectInstalled(this)
        val initialCfg = store.load()
        selectedBrokerMode = initialCfg.brokerMode

        scrollView = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG)
            isFillViewport = true
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scrollView.addView(content, MATCH_PARENT, WRAP_CONTENT)
        UiKit.applySystemBarPadding(scrollView, content, horizDp = 20, topExtraDp = 12, bottomExtraDp = 28)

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
                textSize = 21f
                setPadding(UiKit.dp(this@McpBridgeActivity, 12), 0, UiKit.dp(this@McpBridgeActivity, 8), 0)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        val verLabel = "v${pluginDescriptor?.version ?: "1.6.0-beta.3"}"
        header.addView(UiKit.badge(this, verLabel, 0x2622d3ee, UiKit.CYAN))
        content.addView(header)

        // Step 1: ngrok Authtoken & Static Domain
        buildAccountCard(content, initialCfg)

        // Step 2: 1-Tap ngrok Tunnel Engine (WakeModelManager-style)
        buildEngineCard(content)

        // Step 3: Root Access Check (su -c)
        buildRootCard(content)

        // Step 4: Live Bridge & Tunnel Controls (Gated until prerequisites are ready)
        buildControlsCard(content, initialCfg)

        // Step 5: Registered MCP Tools & Audit Summary
        buildToolsCard(content)

        setContentView(scrollView)
        syncAllUi(RootMcpBridgeService.state.value)
        runRootCheck(silent = true)

        uiScope.launch {
            RootMcpBridgeService.state.collect { state ->
                syncAllUi(state)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        detectedRootManager = RootManagerDetector.detectInstalled(this)
        syncAllUi(RootMcpBridgeService.state.value)
        runRootCheck(silent = true)
    }

    override fun onDestroy() {
        accountCard.removeCallbacks(resetAccountBorder)
        engineCard.removeCallbacks(resetEngineBorder)
        rootCard.removeCallbacks(resetRootBorder)
        downloadJob?.cancel()
        rootCheckJob?.cancel()
        uiScope.cancel()
        super.onDestroy()
    }

    private fun buildAccountCard(content: LinearLayout, initialCfg: RootBridgeConfig) {
        accountCard = UiKit.card(this)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            UiKit.sectionTitle(this, getString(R.string.mcp_step1_title)).apply { setPadding(0, 0, 0, 0) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        accountBadge = UiKit.badge(this, "", 0x26f59e0b, UiKit.AMBER)
        top.addView(accountBadge)
        accountCard.addView(top)

        accountSub = UiKit.caption(this, getString(R.string.mcp_step1_sub)).apply {
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 4), 0, UiKit.dp(this@McpBridgeActivity, 10))
        }
        accountCard.addView(accountSub)

        // Connected banner (shown when token is already saved & not editing)
        accountConnectedBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedBg(this@McpBridgeActivity, 0x1a22c55e, 14, 0x5522c55e)
            setPadding(
                UiKit.dp(this@McpBridgeActivity, 14),
                UiKit.dp(this@McpBridgeActivity, 12),
                UiKit.dp(this@McpBridgeActivity, 12),
                UiKit.dp(this@McpBridgeActivity, 12),
            )
            visibility = View.GONE
        }
        val connCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        connCol.addView(
            TextView(this).apply {
                text = getString(R.string.mcp_ngrok_connected_label)
                setTextColor(UiKit.GREEN)
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            },
        )
        accountConnectedMeta = UiKit.caption(this, "").apply { textSize = 12.5f }
        connCol.addView(accountConnectedMeta)
        accountConnectedBanner.addView(connCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        accountConnectedBanner.addView(
            miniAction(getString(R.string.mcp_edit_btn), UiKit.TEXT) {
                editingNgrokAccount = true
                ngrokDomainInput.setText(store.getNgrokDomain())
                syncAllUi(RootMcpBridgeService.state.value)
            },
        )
        accountConnectedBanner.addView(
            miniAction(getString(R.string.mcp_clear_btn), UiKit.DANGER) {
                store.setNgrokAuthToken("")
                store.setNgrokDomain("")
                editingNgrokAccount = false
                if (RootMcpBridgeService.isRunning) {
                    RootMcpBridgeService.stop(this@McpBridgeActivity)
                }
                syncAllUi(RootMcpBridgeService.state.value)
            },
        )
        accountCard.addView(accountConnectedBanner)

        // Prompt banner shown when connected without a static domain
        randomDomainBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.roundedBg(this@McpBridgeActivity, 0x1af59e0b, 14, 0x55f59e0b)
            setPadding(
                UiKit.dp(this@McpBridgeActivity, 14),
                UiKit.dp(this@McpBridgeActivity, 12),
                UiKit.dp(this@McpBridgeActivity, 14),
                UiKit.dp(this@McpBridgeActivity, 12),
            )
            visibility = View.GONE
        }
        randomDomainBanner.addView(
            UiKit.caption(this, getString(R.string.mcp_random_url_warn)).apply {
                setTextColor(UiKit.AMBER)
                textSize = 12.5f
                setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 8))
            },
        )
        val domainActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val claimDomainBtn = UiKit.pillButton(this, getString(R.string.mcp_get_ngrok_domain_btn), primary = false).apply {
            setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NGROK_DOMAINS_PORTAL_URL))) }
            }
        }
        val setDomainBtn = UiKit.pillButton(this, getString(R.string.mcp_set_domain_btn), primary = true).apply {
            setOnClickListener {
                editingNgrokAccount = true
                ngrokDomainInput.setText(store.getNgrokDomain())
                syncAllUi(RootMcpBridgeService.state.value)
                ngrokDomainInput.requestFocus()
            }
        }
        domainActionRow.addView(
            claimDomainBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 8) },
        )
        domainActionRow.addView(setDomainBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        randomDomainBanner.addView(domainActionRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        accountCard.addView(
            randomDomainBanner,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@McpBridgeActivity, 10)
            },
        )

        // Form section
        accountFormSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        accountFormSection.addView(UiKit.caption(this, getString(R.string.mcp_ngrok_token_label)))
        ngrokTokenInput = UiKit.field(this, getString(R.string.mcp_ngrok_token_hint), password = true)
        accountFormSection.addView(ngrokTokenInput)

        accountFormSection.addView(UiKit.caption(this, getString(R.string.mcp_ngrok_domain_label)))
        ngrokDomainInput = UiKit.field(this, getString(R.string.mcp_ngrok_domain_hint)).apply {
            setText(initialCfg.ngrokDomain)
        }
        accountFormSection.addView(ngrokDomainInput)

        saveAccountBtn = UiKit.pillButton(this, getString(R.string.mcp_save_ngrok_btn), primary = true).apply {
            setOnClickListener { saveNgrokAccount() }
        }
        accountFormSection.addView(
            saveAccountBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 8)
            },
        )

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pasteBtn = UiKit.pillButton(this, getString(R.string.mcp_paste_token_btn), primary = false).apply {
            setOnClickListener { pasteNgrokToken() }
        }
        val portalBtn = UiKit.pillButton(this, getString(R.string.mcp_get_ngrok_token_btn), primary = false).apply {
            setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NGROK_TOKEN_PORTAL_URL))) }
            }
        }
        quickRow.addView(
            pasteBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 8) },
        )
        quickRow.addView(portalBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        accountFormSection.addView(
            quickRow,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 8)
            },
        )

        val getDomainBtn = UiKit.pillButton(this, getString(R.string.mcp_get_ngrok_domain_btn), primary = false).apply {
            setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NGROK_DOMAINS_PORTAL_URL))) }
            }
        }
        accountFormSection.addView(getDomainBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        accountCard.addView(accountFormSection)
        content.addView(accountCard)
    }

    private fun buildEngineCard(content: LinearLayout) {
        engineCard = UiKit.card(this)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            UiKit.sectionTitle(this, getString(R.string.mcp_step2_title)).apply { setPadding(0, 0, 0, 0) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        engineBadge = UiKit.badge(this, "", 0x26f59e0b, UiKit.AMBER)
        top.addView(engineBadge)
        engineCard.addView(top)

        engineSub = UiKit.caption(
            this,
            getString(
                R.string.mcp_step2_sub,
                AppUpdateManager.formatBytes(NgrokBinaryManager.ESTIMATED_DOWNLOAD_BYTES),
            ),
        ).apply {
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 4), 0, UiKit.dp(this@McpBridgeActivity, 10))
        }
        engineCard.addView(engineSub)

        engineProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(UiKit.CYAN)
            progressBackgroundTintList = ColorStateList.valueOf(UiKit.BORDER)
            visibility = View.GONE
        }
        engineCard.addView(
            engineProgress,
            LinearLayout.LayoutParams(MATCH_PARENT, UiKit.dp(this, 6)).apply {
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 10)
            },
        )

        downloadEngineBtn = UiKit.pillButton(
            this,
            getString(
                R.string.mcp_download_ngrok_btn,
                AppUpdateManager.formatBytes(NgrokBinaryManager.ESTIMATED_DOWNLOAD_BYTES),
            ),
            primary = true,
        ).apply {
            setOnClickListener { startNgrokDownload() }
        }
        engineCard.addView(downloadEngineBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(engineCard)
    }

    private fun buildRootCard(content: LinearLayout) {
        rootCard = UiKit.card(this)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            UiKit.sectionTitle(this, getString(R.string.mcp_step3_title)).apply { setPadding(0, 0, 0, 0) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        rootStatusBadge = UiKit.badge(this, getString(R.string.mcp_root_badge_checking), 0x2622d3ee, UiKit.CYAN)
        top.addView(rootStatusBadge)
        rootCard.addView(top)

        rootStatusSub = UiKit.caption(this, getString(R.string.mcp_root_checking)).apply {
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 4), 0, UiKit.dp(this@McpBridgeActivity, 10))
        }
        rootCard.addView(rootStatusSub)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        openRootMgrBtn = UiKit.pillButton(this, getString(R.string.mcp_open_root_mgr_btn, "Root Manager"), primary = true).apply {
            visibility = View.GONE
            setOnClickListener { openDetectedRootManager() }
        }
        verifyRootBtn = UiKit.pillButton(this, getString(R.string.mcp_check_root_btn), primary = false).apply {
            setOnClickListener { runRootCheck(silent = false) }
        }
        btnRow.addView(
            openRootMgrBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.2f).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 8) },
        )
        btnRow.addView(verifyRootBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        rootCard.addView(btnRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(rootCard)
    }

    private fun buildControlsCard(content: LinearLayout, initialCfg: RootBridgeConfig) {
        controlsCard = UiKit.card(this)
        controlsCard.addView(UiKit.sectionTitle(this, getString(R.string.mcp_step4_title)))

        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 4), 0, UiKit.dp(this@McpBridgeActivity, 8))
        }
        serviceBadge = UiKit.badge(this, "STOPPED", 0x1affffff, UiKit.MUTED)
        rootLiveBadge = UiKit.badge(this, "ROOT OFF", 0x1affffff, UiKit.MUTED)
        ngrokLiveBadge = UiKit.badge(this, "OFFLINE", 0x1affffff, UiKit.MUTED).apply {
            setOnClickListener {
                if (RootMcpBridgeService.isRunning && store.isAutoStartNgrok() && store.hasNgrokAuthToken()) {
                    RootMcpBridgeService.reloadConfig(this@McpBridgeActivity, restartNgrok = true)
                    Toast.makeText(this@McpBridgeActivity, "Reconnecting ngrok…", Toast.LENGTH_SHORT).show()
                }
            }
        }
        badgeRow.addView(serviceBadge)
        badgeRow.addView(
            rootLiveBadge,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@McpBridgeActivity, 8)
            },
        )
        badgeRow.addView(
            ngrokLiveBadge,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@McpBridgeActivity, 8)
            },
        )
        controlsCard.addView(badgeRow)

        endpointValue = TextView(this).apply {
            text = "http://${RootBridgeConfig.DEFAULT_BIND_HOST}:${RootBridgeConfig.DEFAULT_BIND_PORT}/mcp"
            setTextColor(UiKit.CYAN)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 2), 0, UiKit.dp(this@McpBridgeActivity, 4))
        }
        controlsCard.addView(endpointValue)

        runtimeErrorText = UiKit.caption(this, "").apply {
            setTextColor(UiKit.AMBER)
            textSize = 12.5f
            visibility = View.GONE
            setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 6))
        }
        controlsCard.addView(runtimeErrorText)

        copyEndpointBtn = UiKit.pillButton(this, getString(R.string.mcp_copy_endpoint_btn), primary = true).apply {
            setOnClickListener {
                if (!store.hasNgrokAuthToken()) {
                    guideUserToNgrokToken()
                    return@setOnClickListener
                }
                val url = RootMcpBridgeService.state.value.preferredMcpEndpointUrl()
                copyToClipboard("AirPilot MCP Endpoint", url)
                Toast.makeText(this@McpBridgeActivity, getString(R.string.mcp_toast_url_copied, url), Toast.LENGTH_SHORT).show()
            }
        }
        controlsCard.addView(
            copyEndpointBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@McpBridgeActivity, 4)
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 8)
            },
        )

        val chatGptTipBox = TextView(this).apply {
            text = getString(R.string.mcp_chatgpt_tip)
            setTextColor(UiKit.CYAN)
            textSize = 12.5f
            background = UiKit.roundedBg(this@McpBridgeActivity, 0x1422d3ee, 12, 0x3322d3ee)
            setPadding(
                UiKit.dp(this@McpBridgeActivity, 12),
                UiKit.dp(this@McpBridgeActivity, 10),
                UiKit.dp(this@McpBridgeActivity, 12),
                UiKit.dp(this@McpBridgeActivity, 10),
            )
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 10)
            }
        }
        controlsCard.addView(chatGptTipBox)

        bridgeSwitch = addSwitchRow(
            controlsCard,
            getString(R.string.mcp_toggle_bridge),
            getString(R.string.mcp_toggle_bridge_sub),
            initialCfg.bridgeEnabled || RootMcpBridgeService.isRunning,
        ) { checked ->
            if (updatingUi) return@addSwitchRow
            if (checked) {
                if (!store.hasNgrokAuthToken()) {
                    bounceSwitchOff(bridgeSwitch)
                    guideUserToNgrokToken()
                    return@addSwitchRow
                }
                if (store.isAutoStartNgrok() && !NgrokBinaryManager.isReady(this)) {
                    bounceSwitchOff(bridgeSwitch)
                    guideUserToDownloadNgrok()
                    return@addSwitchRow
                }
                RootMcpBridgeService.start(this)
            } else {
                RootMcpBridgeService.stop(this)
            }
        }

        rootSwitch = addSwitchRow(
            controlsCard,
            getString(R.string.mcp_toggle_root),
            getString(R.string.mcp_toggle_root_sub),
            initialCfg.rootEnabled,
        ) { checked ->
            if (updatingUi) return@addSwitchRow
            if (checked) {
                if (!store.hasNgrokAuthToken()) {
                    bounceSwitchOff(rootSwitch)
                    guideUserToNgrokToken()
                    return@addSwitchRow
                }
                if (lastRootCheck?.available != true) {
                    bounceSwitchOff(rootSwitch)
                    guideUserToRoot()
                    return@addSwitchRow
                }
            }
            store.setRootEnabled(checked)
            RootMcpBridgeService.reloadConfig(this)
            Toast.makeText(
                this,
                getString(if (checked) R.string.mcp_toast_root_on else R.string.mcp_toast_root_off),
                Toast.LENGTH_SHORT,
            ).show()
        }

        ngrokSwitch = addSwitchRow(
            controlsCard,
            getString(R.string.mcp_toggle_ngrok),
            getString(R.string.mcp_toggle_ngrok_sub),
            initialCfg.autoStartNgrok,
        ) { checked ->
            if (updatingUi) return@addSwitchRow
            if (checked) {
                if (!store.hasNgrokAuthToken()) {
                    bounceSwitchOff(ngrokSwitch)
                    guideUserToNgrokToken()
                    return@addSwitchRow
                }
                if (!NgrokBinaryManager.isReady(this)) {
                    bounceSwitchOff(ngrokSwitch)
                    guideUserToDownloadNgrok()
                    return@addSwitchRow
                }
            }
            store.setAutoStartNgrok(checked)
            RootMcpBridgeService.reloadConfig(this, restartNgrok = checked)
        }

        controlsCard.addView(
            UiKit.caption(this, getString(R.string.mcp_broker_mode_label)).apply {
                setPadding(0, UiKit.dp(this@McpBridgeActivity, 8), 0, 0)
            },
        )
        brokerModeRow = UiKit.selectorRow(this, selectedBrokerMode.label) {
            if (!store.hasNgrokAuthToken()) {
                guideUserToNgrokToken()
            } else {
                showBrokerModeSheet()
            }
        }
        controlsCard.addView(brokerModeRow)

        // Bearer Token section
        controlsCard.addView(
            UiKit.caption(this, getString(R.string.mcp_bearer_label)).apply {
                setPadding(0, UiKit.dp(this@McpBridgeActivity, 6), 0, 0)
            },
        )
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
        controlsCard.addView(bearerTokenText)

        val tokenBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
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
        controlsCard.addView(tokenBtnRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        recentRequestsLabel = UiKit.caption(this, getString(R.string.mcp_recent_requests_label)).apply {
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 12), 0, UiKit.dp(this@McpBridgeActivity, 4))
            visibility = View.GONE
        }
        controlsCard.addView(recentRequestsLabel)

        recentRequestsText = TextView(this).apply {
            setTextColor(UiKit.MUTED)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            background = UiKit.roundedBg(this@McpBridgeActivity, UiKit.SURFACE_ALT, 12, UiKit.BORDER)
            setPadding(
                UiKit.dp(this@McpBridgeActivity, 10),
                UiKit.dp(this@McpBridgeActivity, 8),
                UiKit.dp(this@McpBridgeActivity, 10),
                UiKit.dp(this@McpBridgeActivity, 8),
            )
            visibility = View.GONE
        }
        controlsCard.addView(recentRequestsText, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        content.addView(controlsCard)
    }

    private fun buildToolsCard(content: LinearLayout) {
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
                setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 6))
            },
        )
        toolsList.forEach { toolName ->
            pluginCard.addView(
                TextView(this).apply {
                    text = "• $toolName"
                    setTextColor(UiKit.TEXT)
                    textSize = 13f
                    typeface = Typeface.MONOSPACE
                    setPadding(0, UiKit.dp(this@McpBridgeActivity, 2), 0, UiKit.dp(this@McpBridgeActivity, 2))
                },
            )
        }
        auditSummaryText = UiKit.caption(this, "").apply {
            textSize = 12f
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 8), 0, 0)
        }
        pluginCard.addView(auditSummaryText)
        content.addView(pluginCard)
    }

    private fun addSwitchRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        initial: Boolean,
        onChanged: (Boolean) -> Unit,
    ): Switch {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 10), 0, UiKit.dp(this@McpBridgeActivity, 10))
        }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(
            TextView(this).apply {
                text = title
                setTextColor(UiKit.TEXT)
                textSize = 14.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            },
        )
        textCol.addView(UiKit.caption(this, subtitle))
        row.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val sw = Switch(this).apply {
            isChecked = initial
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(UiKit.CYAN, 0xff9ca3af.toInt()),
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(0x5522d3ee, UiKit.BORDER),
            )
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }
        row.addView(sw)
        parent.addView(row)
        return sw
    }

    private fun miniAction(label: String, color: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(color)
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(
            UiKit.dp(this@McpBridgeActivity, 10),
            UiKit.dp(this@McpBridgeActivity, 6),
            UiKit.dp(this@McpBridgeActivity, 6),
            UiKit.dp(this@McpBridgeActivity, 6),
        )
        setOnClickListener { onClick() }
    }

    private fun bounceSwitchOff(sw: Switch) {
        updatingUi = true
        try {
            sw.isChecked = false
        } finally {
            updatingUi = false
        }
    }

    private fun syncAllUi(state: BridgeRuntimeState) {
        val hasToken = store.hasNgrokAuthToken()
        val engineReady = NgrokBinaryManager.isReady(this)
        val rootOk = lastRootCheck?.available == true
        val savedToken = store.getNgrokAuthToken()
        val savedDomain = store.getNgrokDomain()

        // Step 1: Account card
        if (hasToken && !editingNgrokAccount) {
            accountBadge.text = if (savedDomain.isNotEmpty()) "STATIC" else getString(R.string.badge_active)
            accountBadge.setTextColor(UiKit.GREEN)
            accountBadge.background = UiKit.roundedBg(this, 0x2622c55e, 999, 0)
            accountConnectedBanner.visibility = View.VISIBLE
            accountFormSection.visibility = View.GONE
            randomDomainBanner.visibility = if (savedDomain.isEmpty()) View.VISIBLE else View.GONE
            accountConnectedMeta.text = buildString {
                append(RootBridgeConfigStore.maskSecret(savedToken))
                if (savedDomain.isNotEmpty()) {
                    append(" · ")
                    append(savedDomain)
                    append("\n")
                    append(getString(R.string.mcp_static_domain_locked))
                } else {
                    append(" · ")
                    append(getString(R.string.mcp_ngrok_domain_auto))
                }
            }
        } else {
            accountBadge.text = getString(R.string.mcp_badge_required)
            accountBadge.setTextColor(UiKit.AMBER)
            accountBadge.background = UiKit.roundedBg(this, 0x26f59e0b, 999, 0)
            accountConnectedBanner.visibility = View.GONE
            randomDomainBanner.visibility = View.GONE
            accountFormSection.visibility = View.VISIBLE
        }

        // Step 2: Engine download card
        if (engineReady) {
            engineBadge.text = getString(R.string.badge_active)
            engineBadge.setTextColor(UiKit.GREEN)
            engineBadge.background = UiKit.roundedBg(this, 0x2622c55e, 999, 0)
            engineSub.text = getString(R.string.mcp_step2_ready)
            engineSub.setTextColor(UiKit.MUTED)
            downloadEngineBtn.visibility = View.GONE
            engineProgress.visibility = View.GONE
        } else {
            engineBadge.text = getString(R.string.wake_pack_needed)
            engineBadge.setTextColor(UiKit.AMBER)
            engineBadge.background = UiKit.roundedBg(this, 0x26f59e0b, 999, 0)
            downloadEngineBtn.visibility = View.VISIBLE
            downloadEngineBtn.alpha = if (hasToken) 1f else 0.68f
        }

        // Step 3: Root card
        val rootCheck = lastRootCheck
        when {
            rootCheck == null -> {
                rootStatusBadge.text = getString(R.string.mcp_root_badge_checking)
                rootStatusBadge.setTextColor(UiKit.CYAN)
                rootStatusBadge.background = UiKit.roundedBg(this, 0x2622d3ee, 999, 0)
                openRootMgrBtn.visibility = View.GONE
            }
            rootCheck.available -> {
                rootStatusBadge.text = getString(R.string.mcp_root_badge_ready)
                rootStatusBadge.setTextColor(UiKit.GREEN)
                rootStatusBadge.background = UiKit.roundedBg(this, 0x2622c55e, 999, 0)
                rootStatusSub.text = getString(R.string.mcp_root_ok, rootCheck.uidOutput.ifBlank { "uid=0(root)" })
                rootStatusSub.setTextColor(UiKit.GREEN)
                openRootMgrBtn.visibility = View.GONE
            }
            rootCheck.statusKind == RootStatusKind.PERMISSION_DENIED -> {
                rootStatusBadge.text = getString(R.string.mcp_root_badge_grant)
                rootStatusBadge.setTextColor(UiKit.AMBER)
                rootStatusBadge.background = UiKit.roundedBg(this, 0x26f59e0b, 999, 0)
                val mgr = detectedRootManager
                rootStatusSub.text = if (mgr != null) {
                    getString(R.string.mcp_root_denied_with_mgr, mgr.displayName)
                } else {
                    getString(R.string.mcp_root_denied_generic)
                }
                rootStatusSub.setTextColor(UiKit.AMBER)
                if (mgr != null) {
                    openRootMgrBtn.text = getString(R.string.mcp_open_root_mgr_btn, mgr.displayName)
                    openRootMgrBtn.visibility = View.VISIBLE
                } else {
                    openRootMgrBtn.visibility = View.GONE
                }
            }
            else -> {
                rootStatusBadge.text = getString(R.string.mcp_root_badge_missing)
                rootStatusBadge.setTextColor(UiKit.MUTED)
                rootStatusBadge.background = UiKit.roundedBg(this, 0x1affffff, 999, 0)
                rootStatusSub.text = getString(R.string.mcp_root_unavailable, rootCheck.error ?: "su not found")
                rootStatusSub.setTextColor(UiKit.MUTED)
                openRootMgrBtn.visibility = View.GONE
            }
        }

        // Step 4: Runtime controls (visually dimmed until Step 1 token is configured)
        val readyToStart = hasToken && (!store.isAutoStartNgrok() || engineReady)
        copyEndpointBtn.alpha = if (hasToken) 1f else 0.65f
        controlsCard.alpha = if (hasToken) 1f else 0.85f

        if (state.running) {
            serviceBadge.text = "LIVE"
            serviceBadge.setTextColor(UiKit.GREEN)
            serviceBadge.background = UiKit.roundedBg(this, 0x2622c55e, 999, 0)
        } else {
            serviceBadge.text = "STOPPED"
            serviceBadge.setTextColor(UiKit.MUTED)
            serviceBadge.background = UiKit.roundedBg(this, 0x1affffff, 999, 0)
        }

        if (state.rootEnabled && rootOk) {
            rootLiveBadge.text = "ROOT ON"
            rootLiveBadge.setTextColor(UiKit.AMBER)
            rootLiveBadge.background = UiKit.roundedBg(this, 0x26f59e0b, 999, 0)
        } else {
            rootLiveBadge.text = "ROOT OFF"
            rootLiveBadge.setTextColor(UiKit.MUTED)
            rootLiveBadge.background = UiKit.roundedBg(this, 0x1affffff, 999, 0)
        }

        val (ngText, ngBg, ngInk) = when (state.ngrokStatus.state) {
            NgrokState.ONLINE -> Triple("NGROK LIVE", 0x2622c55e, UiKit.GREEN)
            NgrokState.STARTING -> Triple("CONNECTING…", 0x2622d3ee, UiKit.CYAN)
            NgrokState.BACKOFF -> Triple("RETRY #${state.ngrokStatus.attempt}", 0x26f59e0b, UiKit.AMBER)
            NgrokState.BINARY_MISSING -> Triple("ENGINE NEEDED", 0x26f59e0b, UiKit.AMBER)
            NgrokState.ERROR -> Triple("NGROK ERROR", 0x26ef4444, UiKit.DANGER)
            NgrokState.STOPPED -> Triple(if (state.running) "LOCAL ONLY" else "OFFLINE", 0x1affffff, UiKit.MUTED)
        }
        ngrokLiveBadge.text = ngText
        ngrokLiveBadge.setTextColor(ngInk)
        ngrokLiveBadge.background = UiKit.roundedBg(this, ngBg, 999, 0)

        endpointValue.text = state.preferredMcpEndpointUrl()
        val err = state.lastError ?: state.ngrokStatus.lastError
        if (!err.isNullOrBlank()) {
            runtimeErrorText.text = err
            runtimeErrorText.visibility = View.VISIBLE
        } else {
            runtimeErrorText.visibility = View.GONE
        }

        updatingUi = true
        try {
            bridgeSwitch.isChecked = state.running && readyToStart
            rootSwitch.isChecked = store.isRootEnabled() && hasToken && rootOk
            ngrokSwitch.isChecked = store.isAutoStartNgrok() && hasToken && engineReady
        } finally {
            updatingUi = false
        }

        renderBearerToken()
        renderAuditSummary()
        if (state.recentRequests.isNotEmpty()) {
            recentRequestsLabel.visibility = View.VISIBLE
            recentRequestsText.visibility = View.VISIBLE
            recentRequestsText.text = state.recentRequests.take(5).joinToString("\n") { req ->
                val ts = reqTimeFmt.format(Date(req.timestampMs))
                "$ts  ${req.method} ${req.path} → ${req.statusCode}"
            }
        } else {
            recentRequestsLabel.visibility = View.GONE
            recentRequestsText.visibility = View.GONE
        }
    }

    private fun saveNgrokAccount() {
        val rawToken = ngrokTokenInput.text?.toString()?.trim().orEmpty()
        val existingToken = store.getNgrokAuthToken()
        val effectiveToken = rawToken.ifEmpty { existingToken }
        if (effectiveToken.isEmpty()) {
            guideUserToNgrokToken()
            Toast.makeText(this, getString(R.string.mcp_token_required_toast), Toast.LENGTH_SHORT).show()
            return
        }
        val rawDomain = ngrokDomainInput.text?.toString()?.trim().orEmpty()
        val normalizedDomain = RootBridgeConfigStore.normalizeNgrokDomain(rawDomain)
        if (rawDomain.isNotEmpty() && normalizedDomain.isEmpty()) {
            Toast.makeText(this, getString(R.string.mcp_invalid_domain_toast), Toast.LENGTH_LONG).show()
            return
        }

        if (rawToken.isNotEmpty()) {
            store.setNgrokAuthToken(rawToken)
            ngrokTokenInput.setText("")
        }
        store.setNgrokDomain(normalizedDomain)
        editingNgrokAccount = false
        RootMcpBridgeService.reloadConfig(this, restartNgrok = true)
        Toast.makeText(this, getString(R.string.mcp_toast_tunnel_saved), Toast.LENGTH_SHORT).show()
        syncAllUi(RootMcpBridgeService.state.value)

        // Smoothly guide to Step 2 if ngrok engine is not yet downloaded
        if (!NgrokBinaryManager.isReady(this)) {
            guideUserToDownloadNgrok()
        }
    }

    private fun pasteNgrokToken() {
        val cm = getSystemService(ClipboardManager::class.java)
        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (clip.isEmpty()) {
            Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show()
            return
        }
        ngrokTokenInput.setText(clip)
        ngrokTokenInput.setSelection(clip.length)
    }

    private fun startNgrokDownload() {
        if (!store.hasNgrokAuthToken()) {
            guideUserToNgrokToken()
            return
        }
        if (downloadJob?.isActive == true) return
        downloadEngineBtn.isEnabled = false
        engineProgress.visibility = View.VISIBLE
        engineProgress.progress = 0
        engineSub.text = getString(R.string.mcp_downloading_ngrok, 0)
        engineSub.setTextColor(UiKit.CYAN)

        downloadJob = uiScope.launch {
            val result = NgrokBinaryManager.ensureDownloaded(this@McpBridgeActivity) { pct, _, _ ->
                runOnUiThread {
                    engineProgress.progress = pct
                    engineSub.text = getString(R.string.mcp_downloading_ngrok, pct)
                }
            }
            downloadEngineBtn.isEnabled = true
            result.onSuccess {
                Toast.makeText(this@McpBridgeActivity, getString(R.string.mcp_ngrok_ready_toast), Toast.LENGTH_SHORT).show()
                if (RootMcpBridgeService.isRunning) {
                    RootMcpBridgeService.reloadConfig(this@McpBridgeActivity, restartNgrok = true)
                }
            }.onFailure { err ->
                engineProgress.visibility = View.GONE
                engineSub.text = err.message ?: "Download failed"
                engineSub.setTextColor(UiKit.AMBER)
                Toast.makeText(this@McpBridgeActivity, err.message ?: "Download failed", Toast.LENGTH_LONG).show()
            }
            syncAllUi(RootMcpBridgeService.state.value)
        }
    }

    private fun runRootCheck(silent: Boolean) {
        if (rootCheckJob?.isActive == true) return
        if (!silent) {
            rootStatusSub.text = getString(R.string.mcp_root_checking)
            rootStatusSub.setTextColor(UiKit.CYAN)
        }
        rootCheckJob = uiScope.launch {
            val res = withContext(Dispatchers.IO) {
                RootBroker(isRootEnabled = { true }).checkRootAvailability(timeoutSec = 6)
            }
            if (isFinishing || isDestroyed) return@launch
            lastRootCheck = res
            syncAllUi(RootMcpBridgeService.state.value)
        }
    }

    private fun openDetectedRootManager() {
        val mgr = detectedRootManager ?: return
        val intent = packageManager.getLaunchIntentForPackage(mgr.packageName)
        if (intent != null) {
            runCatching { startActivity(intent) }
        }
    }

    private fun guideUserToNgrokToken() {
        editingNgrokAccount = true
        syncAllUi(RootMcpBridgeService.state.value)
        scrollView.smoothScrollTo(0, 0)
        accountSub.text = getString(R.string.mcp_guide_token_first)
        accountSub.setTextColor(UiKit.AMBER)
        highlightCard(accountCard, resetAccountBorder)
        pulseView(saveAccountBtn)
        ngrokTokenInput.requestFocus()
        Toast.makeText(this, getString(R.string.mcp_guide_token_first), Toast.LENGTH_SHORT).show()
    }

    private fun guideUserToDownloadNgrok() {
        scrollView.smoothScrollTo(0, engineCard.top)
        engineSub.text = getString(R.string.mcp_guide_download_engine)
        engineSub.setTextColor(UiKit.AMBER)
        highlightCard(engineCard, resetEngineBorder)
        pulseView(downloadEngineBtn)
        Toast.makeText(this, getString(R.string.mcp_guide_download_engine), Toast.LENGTH_SHORT).show()
    }

    private fun guideUserToRoot() {
        scrollView.smoothScrollTo(0, rootCard.top)
        highlightCard(rootCard, resetRootBorder)
        pulseView(if (openRootMgrBtn.visibility == View.VISIBLE) openRootMgrBtn else verifyRootBtn)
        runRootCheck(silent = false)
        Toast.makeText(this, getString(R.string.mcp_guide_root_first), Toast.LENGTH_SHORT).show()
    }

    private fun highlightCard(card: LinearLayout, resetRunnable: Runnable) {
        card.background = GradientDrawable().apply {
            setColor(UiKit.SURFACE)
            cornerRadius = UiKit.dp(this@McpBridgeActivity, 16).toFloat()
            setStroke(UiKit.dp(this@McpBridgeActivity, 2), UiKit.AMBER)
        }
        card.removeCallbacks(resetRunnable)
        card.postDelayed(resetRunnable, 2200L)
    }

    private fun pulseView(view: View) {
        view.animate().cancel()
        view.animate().scaleX(1.03f).scaleY(1.03f).setDuration(140L).withEndAction {
            view.animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
        }.start()
    }

    private fun renderBearerToken() {
        val raw = store.getOrCreateBearerToken()
        bearerTokenText.text = if (tokenRevealed) raw else RootBridgeConfigStore.maskSecret(raw)
        revealTokenBtn.text = getString(if (tokenRevealed) R.string.mcp_hide_btn else R.string.mcp_reveal_btn)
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

    private fun copyToClipboard(label: String, value: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
    }
}
