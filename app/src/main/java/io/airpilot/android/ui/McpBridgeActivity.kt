// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.airpilot.android.R
import io.airpilot.android.mcp.McpClient
import io.airpilot.android.mcp.McpClientManager
import io.airpilot.android.mcp.McpClientServerConfig
import io.airpilot.android.mcp.McpConfigStore
import io.airpilot.android.mcp.McpServerService
import io.airpilot.android.mcp.McpToolBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure OLED dashboard for AirPilot's dual MCP bridge:
 * - **MCP Server**: expose this phone over Wi-Fi / Tailscale to Claude Desktop, Cursor, or Antigravity.
 * - **MCP Client**: attach external MCP servers (Home Assistant, Calendar, Notion, GitHub, n8n).
 */
class McpBridgeActivity : ComponentActivity() {
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var store: McpConfigStore
    private lateinit var headerAddBtn: TextView
    private lateinit var tabServerBtn: TextView
    private lateinit var tabClientBtn: TextView
    private lateinit var serverSection: LinearLayout
    private lateinit var clientSection: LinearLayout
    private lateinit var statusBadge: TextView
    private lateinit var serverToggle: Switch
    private lateinit var urlListContainer: LinearLayout
    private lateinit var tokenValueView: TextView
    private lateinit var auditContainer: LinearLayout
    private lateinit var clientServersContainer: LinearLayout
    private lateinit var clientEmptyState: TextView

    private var showClientTab = false
    private var revealToken = false
    private var ignoreToggleCallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = McpConfigStore(this)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG)
            isFillViewport = true
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT)
        UiKit.applySystemBarPadding(scroll, content, horizDp = 20, topExtraDp = 12, bottomExtraDp = 28)

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 12))
        }
        header.addView(UiKit.backButton(this) { finish() })
        header.addView(
            UiKit.pageTitle(this, getString(R.string.mcp_title)).apply {
                textSize = 21f
                setPadding(UiKit.dp(this@McpBridgeActivity, 12), 0, UiKit.dp(this@McpBridgeActivity, 8), 0)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        headerAddBtn = UiKit.pillButton(this, getString(R.string.mcp_add_server_btn), primary = true).apply {
            textSize = 13f
            minHeight = UiKit.dp(this@McpBridgeActivity, 38)
            setPadding(UiKit.dp(this@McpBridgeActivity, 14), 0, UiKit.dp(this@McpBridgeActivity, 14), 0)
            visibility = View.GONE
            setOnClickListener { showServerEditorDialog(null) }
        }
        header.addView(headerAddBtn)
        content.addView(header)

        content.addView(
            UiKit.caption(this, getString(R.string.mcp_subtitle)).apply {
                setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 14))
            },
        )

        // Segmented switcher
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.roundedBg(this@McpBridgeActivity, UiKit.SURFACE, 999, UiKit.BORDER)
            val p = UiKit.dp(this@McpBridgeActivity, 4)
            setPadding(p, p, p, p)
        }
        tabServerBtn = TextView(this).apply {
            text = getString(R.string.mcp_tab_server)
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 9), 0, UiKit.dp(this@McpBridgeActivity, 9))
            setOnClickListener { switchTab(false) }
        }
        tabClientBtn = TextView(this).apply {
            text = getString(R.string.mcp_tab_client)
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 9), 0, UiKit.dp(this@McpBridgeActivity, 9))
            setOnClickListener { switchTab(true) }
        }
        tabBar.addView(tabServerBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        tabBar.addView(tabClientBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        content.addView(
            tabBar,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 14)
            },
        )

        serverSection = buildServerSection()
        clientSection = buildClientSection()
        content.addView(serverSection, MATCH_PARENT, WRAP_CONTENT)
        content.addView(clientSection, MATCH_PARENT, WRAP_CONTENT)

        switchTab(false)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshServerUi()
        refreshClientUi()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun switchTab(clientTab: Boolean) {
        showClientTab = clientTab
        serverSection.visibility = if (clientTab) View.GONE else View.VISIBLE
        clientSection.visibility = if (clientTab) View.VISIBLE else View.GONE
        headerAddBtn.visibility = if (clientTab) View.VISIBLE else View.GONE
        if (clientTab) {
            tabServerBtn.background = null
            tabServerBtn.setTextColor(UiKit.MUTED)
            tabClientBtn.background = UiKit.roundedBg(this, UiKit.SURFACE_ALT, 999, UiKit.BORDER)
            tabClientBtn.setTextColor(UiKit.TEXT)
            refreshClientUi()
        } else {
            tabClientBtn.background = null
            tabClientBtn.setTextColor(UiKit.MUTED)
            tabServerBtn.background = UiKit.roundedBg(this, UiKit.SURFACE_ALT, 999, UiKit.BORDER)
            tabServerBtn.setTextColor(UiKit.TEXT)
            refreshServerUi()
        }
    }

    private fun buildServerSection(): LinearLayout {
        val sec = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Master status card
        val statusCard = UiKit.card(this)
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(UiKit.sectionTitle(this, getString(R.string.mcp_server_card_title)))
        statusBadge = UiKit.badge(this, getString(R.string.mcp_status_stopped), 0x2664748b, UiKit.MUTED)
        titleCol.addView(
            statusBadge,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@McpBridgeActivity, 6)
            },
        )
        topRow.addView(titleCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        serverToggle = Switch(this).apply {
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(UiKit.CYAN, 0xff6b7280.toInt()),
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(0x4422d3ee, 0x336b7280),
            )
            setOnCheckedChangeListener { _, checked ->
                if (ignoreToggleCallback) return@setOnCheckedChangeListener
                store.serverEnabled = checked
                McpServerService.sync(this@McpBridgeActivity)
                window.decorView.postDelayed({ refreshServerUi() }, 350L)
            }
        }
        topRow.addView(serverToggle)
        statusCard.addView(topRow)
        statusCard.addView(
            UiKit.caption(this, getString(R.string.mcp_server_card_sub)).apply {
                setPadding(0, UiKit.dp(this@McpBridgeActivity, 10), 0, 0)
            },
        )
        sec.addView(statusCard)

        // Endpoints card
        val addrCard = UiKit.card(this)
        addrCard.addView(UiKit.sectionTitle(this, getString(R.string.mcp_endpoints_title)))
        urlListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 6), 0, UiKit.dp(this@McpBridgeActivity, 10))
        }
        addrCard.addView(urlListContainer)
        val copyConfigBtn = UiKit.pillButton(this, getString(R.string.mcp_copy_config_btn), primary = true).apply {
            setOnClickListener {
                val host = McpConfigStore.detectLocalAddresses().firstOrNull()?.second ?: "127.0.0.1"
                val snippet = McpConfigStore.buildClientConfigSnippet(
                    host = host,
                    port = store.serverPort,
                    token = store.getOrCreateToken(),
                )
                copyText("AirPilot MCP Config", snippet)
                Toast.makeText(this@McpBridgeActivity, getString(R.string.mcp_config_copied), Toast.LENGTH_SHORT).show()
            }
        }
        addrCard.addView(copyConfigBtn, MATCH_PARENT, WRAP_CONTENT)
        sec.addView(addrCard)

        // Bearer Token card
        val tokenCard = UiKit.card(this)
        tokenCard.addView(UiKit.sectionTitle(this, getString(R.string.mcp_token_title)))
        tokenValueView = TextView(this).apply {
            setTextColor(UiKit.CYAN)
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 6), 0, UiKit.dp(this@McpBridgeActivity, 10))
        }
        tokenCard.addView(tokenValueView)
        val tokBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val revealBtn = UiKit.pillButton(this, getString(R.string.mcp_reveal_btn), primary = false).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@McpBridgeActivity, 36)
            setPadding(UiKit.dp(this@McpBridgeActivity, 14), 0, UiKit.dp(this@McpBridgeActivity, 14), 0)
            setOnClickListener {
                revealToken = !revealToken
                refreshServerUi()
            }
        }
        val copyTokBtn = UiKit.pillButton(this, getString(R.string.mcp_copy_token_btn), primary = false).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@McpBridgeActivity, 36)
            setPadding(UiKit.dp(this@McpBridgeActivity, 14), 0, UiKit.dp(this@McpBridgeActivity, 14), 0)
            setOnClickListener {
                copyText("AirPilot MCP Token", store.getOrCreateToken())
                Toast.makeText(this@McpBridgeActivity, getString(R.string.mcp_token_copied), Toast.LENGTH_SHORT).show()
            }
        }
        val regenBtn = UiKit.pillButton(
            this,
            getString(R.string.mcp_regen_btn),
            primary = false,
            fill = 0x1af59e0b,
            ink = UiKit.AMBER,
            strokeColor = 0x44f59e0b,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@McpBridgeActivity, 36)
            setPadding(UiKit.dp(this@McpBridgeActivity, 14), 0, UiKit.dp(this@McpBridgeActivity, 14), 0)
            setOnClickListener {
                store.regenerateToken()
                refreshServerUi()
                Toast.makeText(this@McpBridgeActivity, getString(R.string.mcp_token_regenerated), Toast.LENGTH_SHORT).show()
            }
        }
        tokBtns.addView(revealBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 8) })
        tokBtns.addView(copyTokBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 8) })
        tokBtns.addView(regenBtn)
        tokenCard.addView(tokBtns)
        sec.addView(tokenCard)

        // Audit card
        val auditCard = UiKit.card(this)
        val auditHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        auditHead.addView(
            UiKit.sectionTitle(this, getString(R.string.mcp_audit_title)),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        val refreshBtn = UiKit.pillButton(this, getString(R.string.mcp_refresh_btn), primary = false).apply {
            textSize = 12f
            minHeight = UiKit.dp(this@McpBridgeActivity, 32)
            setPadding(UiKit.dp(this@McpBridgeActivity, 12), 0, UiKit.dp(this@McpBridgeActivity, 12), 0)
            setOnClickListener { refreshServerUi() }
        }
        auditHead.addView(refreshBtn)
        auditCard.addView(auditHead)
        auditContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 8), 0, 0)
        }
        auditCard.addView(auditContainer)
        sec.addView(auditCard)
        return sec
    }

    private fun buildClientSection(): LinearLayout {
        val sec = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sec.addView(
            UiKit.caption(this, getString(R.string.mcp_client_intro)).apply {
                setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 12))
            },
        )
        clientServersContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sec.addView(clientServersContainer, MATCH_PARENT, WRAP_CONTENT)

        clientEmptyState = UiKit.caption(this, getString(R.string.mcp_client_empty)).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setPadding(UiKit.dp(this@McpBridgeActivity, 20), UiKit.dp(this@McpBridgeActivity, 28), UiKit.dp(this@McpBridgeActivity, 20), UiKit.dp(this@McpBridgeActivity, 28))
            background = UiKit.roundedBg(this@McpBridgeActivity, UiKit.SURFACE, 16, UiKit.BORDER)
        }
        sec.addView(clientEmptyState, MATCH_PARENT, WRAP_CONTENT)
        return sec
    }

    private fun refreshServerUi() {
        ignoreToggleCallback = true
        serverToggle.isChecked = store.serverEnabled
        ignoreToggleCallback = false

        val active = McpServerService.isRunning || store.serverEnabled
        val port = if (McpServerService.isRunning) McpServerService.listeningPort else store.serverPort
        if (McpServerService.isRunning) {
            statusBadge.text = getString(R.string.mcp_status_running, port)
            statusBadge.setTextColor(UiKit.GREEN)
            statusBadge.background = UiKit.roundedBg(this, 0x2622c55e, 999, 0)
        } else if (active) {
            statusBadge.text = getString(R.string.mcp_status_starting)
            statusBadge.setTextColor(UiKit.AMBER)
            statusBadge.background = UiKit.roundedBg(this, 0x26f59e0b, 999, 0)
        } else {
            statusBadge.text = getString(R.string.mcp_status_stopped)
            statusBadge.setTextColor(UiKit.MUTED)
            statusBadge.background = UiKit.roundedBg(this, 0x2664748b, 999, 0)
        }

        urlListContainer.removeAllViews()
        val addrs = McpConfigStore.detectLocalAddresses()
        if (addrs.isEmpty()) {
            urlListContainer.addView(UiKit.caption(this, getString(R.string.mcp_no_network)))
        } else {
            addrs.forEach { (tag, ip) ->
                val url = "http://$ip:$port/mcp"
                val row = TextView(this).apply {
                    text = "$tag  ·  $url"
                    setTextColor(if (tag == "Tailscale") UiKit.CYAN else UiKit.TEXT)
                    textSize = 13f
                    typeface = Typeface.MONOSPACE
                    setPadding(0, UiKit.dp(this@McpBridgeActivity, 4), 0, UiKit.dp(this@McpBridgeActivity, 4))
                    setOnClickListener {
                        copyText("AirPilot MCP URL", url)
                        Toast.makeText(this@McpBridgeActivity, getString(R.string.mcp_url_copied), Toast.LENGTH_SHORT).show()
                    }
                }
                urlListContainer.addView(row)
            }
        }

        val token = store.getOrCreateToken()
        tokenValueView.text = if (revealToken) token else "${token.take(4)}••••••••••••••••••••${token.takeLast(4)}"

        auditContainer.removeAllViews()
        val logs = McpToolBridge.recentAudit()
        if (logs.isEmpty()) {
            auditContainer.addView(UiKit.caption(this, getString(R.string.mcp_audit_empty)))
        } else {
            val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
            logs.forEach { entry ->
                val color = if (entry.ok) UiKit.GREEN else UiKit.AMBER
                val line = TextView(this).apply {
                    text = "${fmt.format(Date(entry.timestampMs))}  ·  ${entry.toolName}\n${entry.detail}"
                    setTextColor(if (entry.ok) UiKit.TEXT else color)
                    textSize = 12f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, UiKit.dp(this@McpBridgeActivity, 5), 0, UiKit.dp(this@McpBridgeActivity, 5))
                }
                auditContainer.addView(line)
            }
        }
    }

    private fun refreshClientUi() {
        val servers = store.listClientServers()
        clientServersContainer.removeAllViews()
        clientEmptyState.visibility = if (servers.isEmpty()) View.VISIBLE else View.GONE
        servers.forEach { srv ->
            clientServersContainer.addView(buildClientCard(srv))
        }
    }

    private fun buildClientCard(server: McpClientServerConfig): View {
        val card = UiKit.card(this)
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(
            TextView(this).apply {
                text = server.name
                setTextColor(if (server.enabled) UiKit.TEXT else UiKit.MUTED)
                textSize = 15.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            },
        )
        col.addView(
            UiKit.caption(this, server.url).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, UiKit.dp(this@McpBridgeActivity, 2), 0, 0)
            },
        )
        topRow.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val sw = Switch(this).apply {
            isChecked = server.enabled
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(UiKit.CYAN, 0xff6b7280.toInt()),
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(0x4422d3ee, 0x336b7280),
            )
            setOnCheckedChangeListener { _, checked ->
                store.setClientServerEnabled(server.id, checked)
                uiScope.launch { McpClientManager.refreshAllTools(applicationContext) }
                refreshClientUi()
            }
        }
        topRow.addView(sw)
        card.addView(topRow)

        card.addView(
            UiKit.badge(
                this,
                getString(R.string.mcp_tools_badge, server.cachedToolCount),
                0x2622d3ee,
                UiKit.CYAN,
            ),
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@McpBridgeActivity, 8)
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 10)
            },
        )

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val syncBtn = UiKit.pillButton(
            this,
            getString(R.string.mcp_test_sync_btn),
            primary = false,
            fill = 0x1a22d3ee,
            ink = UiKit.CYAN,
            strokeColor = 0x4422d3ee,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@McpBridgeActivity, 36)
            setPadding(UiKit.dp(this@McpBridgeActivity, 14), 0, UiKit.dp(this@McpBridgeActivity, 14), 0)
            setOnClickListener {
                isEnabled = false
                uiScope.launch {
                    val res = withContext(Dispatchers.IO) { McpClient().testAndListTools(server) }
                    isEnabled = true
                    res.onSuccess { list ->
                        store.updateCachedToolCount(server.id, list.size)
                        McpClientManager.refreshAllTools(applicationContext)
                        Toast.makeText(
                            this@McpBridgeActivity,
                            getString(R.string.mcp_sync_ok, list.size, server.name),
                            Toast.LENGTH_SHORT,
                        ).show()
                        refreshClientUi()
                    }.onFailure { err ->
                        Toast.makeText(
                            this@McpBridgeActivity,
                            err.message ?: "Connection failed",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
        val editBtn = UiKit.pillButton(this, getString(R.string.sched_edit_btn), primary = false).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@McpBridgeActivity, 36)
            setPadding(UiKit.dp(this@McpBridgeActivity, 14), 0, UiKit.dp(this@McpBridgeActivity, 14), 0)
            setOnClickListener { showServerEditorDialog(server) }
        }
        val delBtn = UiKit.pillButton(
            this,
            getString(R.string.sched_delete_btn),
            primary = false,
            fill = 0x1aef4444,
            ink = UiKit.DANGER,
            strokeColor = 0x44ef4444,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@McpBridgeActivity, 36)
            setPadding(UiKit.dp(this@McpBridgeActivity, 14), 0, UiKit.dp(this@McpBridgeActivity, 14), 0)
            setOnClickListener {
                store.deleteClientServer(server.id)
                uiScope.launch { McpClientManager.refreshAllTools(applicationContext) }
                refreshClientUi()
            }
        }
        btnRow.addView(syncBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 8) })
        btnRow.addView(editBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 8) })
        btnRow.addView(delBtn)
        card.addView(btnRow)
        return card
    }

    private fun showServerEditorDialog(existing: McpClientServerConfig?) {
        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                setDimAmount(0.68f)
            }
        }
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(UiKit.SURFACE)
                val r = UiKit.dp(this@McpBridgeActivity, 24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(maxOf(1, UiKit.dp(this@McpBridgeActivity, 1)), UiKit.BORDER)
            }
            val hPad = UiKit.dp(this@McpBridgeActivity, 20)
            setPadding(hPad, UiKit.dp(this@McpBridgeActivity, 12), hPad, UiKit.dp(this@McpBridgeActivity, 22))
        }
        shell.addView(
            View(this).apply {
                background = UiKit.roundedBg(this@McpBridgeActivity, 0xff3b4252.toInt(), 999, 0)
            },
            LinearLayout.LayoutParams(UiKit.dp(this, 38), UiKit.dp(this, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = UiKit.dp(this@McpBridgeActivity, 12)
            },
        )
        shell.addView(
            TextView(this).apply {
                text = getString(if (existing != null) R.string.mcp_edit_server_title else R.string.mcp_add_server_title)
                setTextColor(UiKit.TEXT)
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, 0, 0, UiKit.dp(this@McpBridgeActivity, 10))
            },
        )
        val errView = UiKit.caption(this, "").apply {
            setTextColor(UiKit.AMBER)
            background = UiKit.roundedBg(this@McpBridgeActivity, 0x26f59e0b, 12, 0x55f59e0b)
            setPadding(UiKit.dp(this@McpBridgeActivity, 12), UiKit.dp(this@McpBridgeActivity, 8), UiKit.dp(this@McpBridgeActivity, 12), UiKit.dp(this@McpBridgeActivity, 8))
            visibility = View.GONE
        }
        shell.addView(errView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = UiKit.dp(this@McpBridgeActivity, 8) })

        val nameField = UiKit.field(this, getString(R.string.mcp_field_name)).apply { setText(existing?.name.orEmpty()) }
        val urlField = UiKit.field(this, getString(R.string.mcp_field_url)).apply { setText(existing?.url.orEmpty()) }
        val tokField = UiKit.field(this, getString(R.string.mcp_field_token), password = true).apply { setText(existing?.bearerToken.orEmpty()) }
        shell.addView(nameField)
        shell.addView(urlField)
        shell.addView(tokField)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiKit.dp(this@McpBridgeActivity, 10), 0, 0)
        }
        val cancelBtn = UiKit.pillButton(this, getString(R.string.cancel), primary = false).apply {
            setOnClickListener { dialog.dismiss() }
        }
        val saveBtn = UiKit.pillButton(this, getString(R.string.save), primary = true).apply {
            setOnClickListener {
                val n = nameField.text?.toString().orEmpty().trim()
                val u = urlField.text?.toString().orEmpty().trim()
                val t = tokField.text?.toString().orEmpty().trim()
                if (n.isEmpty() || (!u.startsWith("http://") && !u.startsWith("https://"))) {
                    errView.text = getString(R.string.mcp_validation_err)
                    errView.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val saved = existing?.copy(name = n, url = u, bearerToken = t)
                    ?: McpClientServerConfig(name = n, url = u, bearerToken = t)
                store.upsertClientServer(saved)
                dialog.dismiss()
                refreshClientUi()
                uiScope.launch {
                    val res = withContext(Dispatchers.IO) { McpClient().testAndListTools(saved) }
                    res.onSuccess { tools ->
                        store.updateCachedToolCount(saved.id, tools.size)
                        McpClientManager.refreshAllTools(applicationContext)
                        Toast.makeText(
                            this@McpBridgeActivity,
                            getString(R.string.mcp_sync_ok, tools.size, saved.name),
                            Toast.LENGTH_SHORT,
                        ).show()
                        refreshClientUi()
                    }
                }
            }
        }
        row.addView(cancelBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = UiKit.dp(this@McpBridgeActivity, 8) })
        row.addView(saveBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        shell.addView(row)

        dialog.setContentView(shell, android.view.ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        dialog.show()
        dialog.window?.apply {
            setLayout(MATCH_PARENT, WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
    }

    private fun copyText(label: String, text: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}
