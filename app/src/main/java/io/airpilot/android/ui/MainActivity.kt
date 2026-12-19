package io.airpilot.android.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import io.airpilot.android.providers.ProviderConfig
import io.airpilot.android.providers.ProviderStore
import io.airpilot.android.providers.SessionMode
import io.airpilot.android.service.AgentForegroundService
import io.airpilot.android.service.ControlAccessibilityService

/**
 * Main AirPilot screen:
 * - Accessibility readiness indicator (including Samsung Galaxy instructions)
 * - Quick switcher between Mode 1 (Gemini Live) and Mode 2 (Smart Vision Multi-Provider)
 * - Free Android SpeechRecognizer voice button + task box for Smart Vision
 * - One-tap Start / Stop with runtime mic and MediaProjection permissions
 */
class MainActivity : ComponentActivity() {
    private lateinit var store: ProviderStore
    private lateinit var statusText: TextView
    private lateinit var accessStatus: TextView
    private lateinit var accessBtn: Button
    private lateinit var providerSummary: TextView
    private lateinit var modeGroup: RadioGroup
    private lateinit var radioVision: RadioButton
    private lateinit var radioLive: RadioButton
    private lateinit var taskBoxContainer: LinearLayout
    private lateinit var taskInput: EditText
    private lateinit var startStopBtn: Button

    private var pendingMode: SessionMode = SessionMode.SMART_VISION
    private var pendingTask: String = ""

    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            val matches = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull().orEmpty().trim()
            if (spoken.isNotEmpty()) {
                taskInput.setText(spoken)
                beginStartFlow(SessionMode.SMART_VISION, spoken)
            }
        }
    }

    private val micPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            requestScreenCapture()
        } else {
            Toast.makeText(this, "Microphone permission is required for Gemini Live mode", Toast.LENGTH_LONG).show()
        }
    }

    private val screenCaptureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == RESULT_OK && data != null) {
            val svc = Intent(this, AgentForegroundService::class.java)
                .putExtra(AgentForegroundService.EXTRA_PROJECTION, data)
                .putExtra(AgentForegroundService.EXTRA_MODE, pendingMode.id)
                .putExtra(AgentForegroundService.EXTRA_TASK, pendingTask)
            startForegroundService(svc)
            refreshUi()
        } else {
            Toast.makeText(this, "Screen capture permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ProviderStore(this)
        buildLayout()
        ControlAccessibilityService.onStatusChanged = { runOnUiThread { refreshUi() } }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    override fun onDestroy() {
        ControlAccessibilityService.onStatusChanged = null
        super.onDestroy()
    }

    private fun buildLayout() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG)
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiKit.dp(this@MainActivity, 18)
            setPadding(pad, pad, pad, pad * 2)
        }
        scroll.addView(root, MATCH_PARENT, WRAP_CONTENT)

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 14))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(
            TextView(this).apply {
                text = "AirPilot"
                setTextColor(UiKit.TEXT)
                textSize = 24f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            },
        )
        statusText = UiKit.caption(this, "Open-source multi-provider Android agent")
        titleCol.addView(statusText)
        header.addView(titleCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        val settingsBtn = UiKit.actionButton(this, "Providers", UiKit.SURFACE_ALT, UiKit.ACCENT)
        settingsBtn.setOnClickListener {
            startActivity(Intent(this, ProviderSettingsActivity::class.java))
        }
        header.addView(settingsBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        root.addView(header)

        // Accessibility Card
        val axCard = UiKit.card(this)
        axCard.addView(UiKit.sectionTitle(this, "1. Accessibility Control (No Root)"))
        accessStatus = UiKit.caption(this, "")
        axCard.addView(accessStatus)
        accessBtn = UiKit.actionButton(this, "Enable AirPilot Controls", UiKit.SURFACE_ALT, UiKit.TEXT).apply {
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        axCard.addView(
            accessBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 8)
            },
        )
        root.addView(axCard)

        // Provider & Mode Card
        val modeCard = UiKit.card(this)
        modeCard.addView(UiKit.sectionTitle(this, "2. Execution Mode"))
        providerSummary = UiKit.caption(this, "")
        modeCard.addView(providerSummary)

        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(0, UiKit.dp(this@MainActivity, 8), 0, 0)
        }
        radioVision = RadioButton(this).apply {
            id = ViewId.RADIO_VISION
            text = "Smart Vision Mode (Gemini / OpenRouter / Groq / Ollama + UI Tree)"
            setTextColor(UiKit.TEXT)
            textSize = 14f
        }
        radioLive = RadioButton(this).apply {
            id = ViewId.RADIO_LIVE
            text = "Gemini Live Mode (Real-Time Voice + Screen WebSocket)"
            setTextColor(UiKit.TEXT)
            textSize = 14f
        }
        modeGroup.addView(radioVision)
        modeGroup.addView(radioLive)
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = if (checkedId == ViewId.RADIO_LIVE) SessionMode.GEMINI_LIVE else SessionMode.SMART_VISION
            val cfg = store.load().copy(mode = mode)
            store.save(cfg)
            updateModeVisibility(mode)
        }
        modeCard.addView(modeGroup)
        root.addView(modeCard)

        // Smart Vision Task Card
        taskBoxContainer = UiKit.card(this)
        taskBoxContainer.addView(UiKit.sectionTitle(this, "3. What should AirPilot do?"))
        taskBoxContainer.addView(UiKit.caption(this, "Type or speak in Arabic or English. Instant commands run locally with 0 tokens."))
        taskInput = UiKit.field(this, "e.g. Open Settings and turn on Dark Mode / افتح الإعدادات")
        taskBoxContainer.addView(taskInput)

        val voiceBtn = UiKit.actionButton(this, "Speak Task (Free Android STT)", UiKit.SURFACE_ALT, UiKit.GREEN)
        voiceBtn.setOnClickListener { launchFreeSpeechRecognizer() }
        taskBoxContainer.addView(voiceBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(taskBoxContainer)

        // Start / Stop Button
        startStopBtn = UiKit.actionButton(this, "Start AirPilot", UiKit.ACCENT, Color.BLACK)
        startStopBtn.setOnClickListener {
            if (AgentForegroundService.active != null) {
                AgentForegroundService.active?.stopSession("Stopped by user")
                refreshUi()
            } else {
                val cfg = store.load()
                val mode = if (radioLive.isChecked) SessionMode.GEMINI_LIVE else SessionMode.SMART_VISION
                val task = if (mode == SessionMode.SMART_VISION) taskInput.text.toString().trim() else ""
                beginStartFlow(mode, task)
            }
        }
        root.addView(
            startStopBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 6)
            },
        )

        setContentView(scroll)
    }

    private fun refreshUi() {
        val cfg = store.load()
        val axConnected = ControlAccessibilityService.instance != null
        val running = AgentForegroundService.active != null

        accessStatus.text = if (axConnected) {
            "Connected — ready to control apps safely (passwords & system dialogs blocked)."
        } else {
            "Off — open Accessibility settings and enable AirPilot Controls (Samsung: Accessibility → Installed apps → AirPilot Controls)."
        }
        accessStatus.setTextColor(if (axConnected) UiKit.GREEN else UiKit.AMBER)
        accessBtn.visibility = if (axConnected) android.view.View.GONE else android.view.View.VISIBLE

        providerSummary.text = "Active provider: ${cfg.providerType.displayName} · Model: ${cfg.visionModel}"
        if (cfg.mode == SessionMode.GEMINI_LIVE) {
            modeGroup.check(ViewId.RADIO_LIVE)
        } else {
            modeGroup.check(ViewId.RADIO_VISION)
        }
        updateModeVisibility(cfg.mode)

        statusText.text = if (running) "Running: ${AgentForegroundService.status.value}" else "Ready · MIT Open Source"
        startStopBtn.text = if (running) "Stop AirPilot" else {
            if (cfg.mode == SessionMode.GEMINI_LIVE) "Start Gemini Live Session" else "Run Smart Vision Task"
        }
        startStopBtn.background = UiKit.roundedBg(
            this,
            if (running) UiKit.DANGER else UiKit.ACCENT,
            12,
            strokeColor = 0,
        )
        startStopBtn.setTextColor(if (running) Color.WHITE else Color.BLACK)
    }

    private fun updateModeVisibility(mode: SessionMode) {
        taskBoxContainer.visibility = if (mode == SessionMode.SMART_VISION) android.view.View.VISIBLE else android.view.View.GONE
        if (AgentForegroundService.active == null) {
            startStopBtn.text = if (mode == SessionMode.GEMINI_LIVE) "Start Gemini Live Session" else "Run Smart Vision Task"
        }
    }

    private fun launchFreeSpeechRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your task for AirPilot")
        }
        runCatching { speechLauncher.launch(intent) }.onFailure {
            Toast.makeText(this, "No on-device speech recognizer found; type your task instead", Toast.LENGTH_LONG).show()
        }
    }

    private fun beginStartFlow(mode: SessionMode, task: String) {
        if (ControlAccessibilityService.instance == null) {
            Toast.makeText(this, "Enable AirPilot Controls in Accessibility first", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val cfg: ProviderConfig = store.load()
        val error = cfg.validateForMode(mode)
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, ProviderSettingsActivity::class.java))
            return
        }
        if (mode == SessionMode.SMART_VISION && task.isBlank()) {
            Toast.makeText(this, "Enter or speak a task first", Toast.LENGTH_SHORT).show()
            return
        }

        pendingMode = mode
        pendingTask = task
        if (mode == SessionMode.GEMINI_LIVE &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        requestScreenCapture()
    }

    private fun requestScreenCapture() {
        val mgr = getSystemService(MediaProjectionManager::class.java)
        screenCaptureLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private object ViewId {
        const val RADIO_VISION = 1001
        const val RADIO_LIVE = 1002
    }
}
