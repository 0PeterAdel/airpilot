package io.airpilot.android.ui

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import io.airpilot.android.R
import io.airpilot.android.providers.ProviderConfig
import io.airpilot.android.providers.ProviderStore
import io.airpilot.android.providers.SessionMode
import io.airpilot.android.service.AgentForegroundService
import io.airpilot.android.service.ControlAccessibilityService
import io.airpilot.android.widget.AirPilotWidget

/**
 * AirPilot v2 main activity:
 * - Joyride-caliber pure OLED 4-step tactile onboarding (Welcome -> Provider -> Access -> Home)
 * - Home Launchpad with centered glowing 204dp AirPilot Start Orb, mode toggle pill,
 *   free voice/text prompt bar for Smart Vision, minimal `•••` overflow menu, and widget prompt.
 * - Full edge-to-edge WindowInsets & RTL support.
 */
class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_AUTO_START = "auto_start"
        private const val GITHUB_URL = "https://github.com/0PeterAdel/airpilot"
    }

    private enum class Stage { WELCOME, ACCESS, HOME }

    private lateinit var store: ProviderStore
    private lateinit var rootFrame: FrameLayout
    private lateinit var stageContainer: FrameLayout

    private var currentStage = Stage.HOME
    private var triedAccessibility = false
    private var pendingMode = SessionMode.SMART_VISION
    private var pendingTask = ""

    // Home view references
    private var homeOrb: AirPilotOrbView? = null
    private var homeOrbLabel: TextView? = null
    private var homeStatus: TextView? = null
    private var homeWidgetOffer: TextView? = null
    private var homeModeVision: TextView? = null
    private var homeModeLive: TextView? = null
    private var homeComposer: LinearLayout? = null
    private var homeTaskInput: EditText? = null
    private var homeMoreBtn: ImageButton? = null

    private val providerSetupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!store.isSetupComplete()) {
            showStage(if (ControlAccessibilityService.instance == null) Stage.ACCESS else finishOnboarding())
        } else {
            refreshHome()
        }
    }

    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty().trim()
            if (spoken.isNotEmpty()) {
                homeTaskInput?.setText(spoken)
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
            refreshHome()
        } else {
            Toast.makeText(this, "Screen capture permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ProviderStore(this)

        rootFrame = FrameLayout(this).apply { setBackgroundColor(UiKit.BG) }
        stageContainer = FrameLayout(this)
        rootFrame.addView(stageContainer, MATCH_PARENT, MATCH_PARENT)
        UiKit.applySystemBarPadding(rootFrame, stageContainer, horizDp = 24, topExtraDp = 12, bottomExtraDp = 20)
        setContentView(rootFrame)

        val initial = if (!store.isSetupComplete()) Stage.WELCOME else Stage.HOME
        showStage(initial)

        ControlAccessibilityService.onStatusChanged = {
            runOnUiThread {
                if (currentStage == Stage.ACCESS && ControlAccessibilityService.instance != null) {
                    showStage(finishOnboarding())
                } else if (currentStage == Stage.HOME) {
                    refreshHome()
                }
            }
        }

        if (intent?.getBooleanExtra(EXTRA_AUTO_START, false) == true && currentStage == Stage.HOME) {
            val cfg = store.load()
            if (cfg.mode == SessionMode.GEMINI_LIVE) beginStartFlow(SessionMode.GEMINI_LIVE, "")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false) && currentStage == Stage.HOME) {
            val cfg = store.load()
            if (cfg.mode == SessionMode.GEMINI_LIVE) beginStartFlow(SessionMode.GEMINI_LIVE, "")
        }
    }

    override fun onResume() {
        super.onResume()
        if (currentStage == Stage.ACCESS) {
            if (ControlAccessibilityService.instance != null) {
                showStage(finishOnboarding())
            } else if (triedAccessibility) {
                // Re-render access stage with animated Restricted Settings guide.
                showStage(Stage.ACCESS)
            }
        } else if (currentStage == Stage.HOME) {
            refreshHome()
        }
    }

    override fun onDestroy() {
        ControlAccessibilityService.onStatusChanged = null
        super.onDestroy()
    }

    private fun finishOnboarding(): Stage {
        store.setSetupComplete(true)
        return Stage.HOME
    }

    private fun showStage(stage: Stage) {
        currentStage = stage
        stageContainer.removeAllViews()
        val view = when (stage) {
            Stage.WELCOME -> buildWelcomeView()
            Stage.ACCESS -> buildAccessView()
            Stage.HOME -> buildHomeView()
        }
        view.alpha = 0f
        stageContainer.addView(view, MATCH_PARENT, MATCH_PARENT)
        view.animate().alpha(1f).setDuration(220L).start()
        if (stage == Stage.HOME) refreshHome()
    }

    // ─────────────────── Step 1: Welcome Stage ───────────────────

    private fun buildWelcomeView(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(UiKit.dp(this@MainActivity, 6), 0, UiKit.dp(this@MainActivity, 6), 0)
        }
        val spacerTop = View(this)
        col.addView(spacerTop, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val orb = AirPilotOrbView(this)
        col.addView(orb, LinearLayout.LayoutParams(UiKit.dp(this, 220), UiKit.dp(this, 220)))

        val title = UiKit.pageTitle(this, getString(R.string.welcome_title)).apply {
            gravity = Gravity.CENTER
            textSize = 30f
            setPadding(0, UiKit.dp(this@MainActivity, 20), 0, UiKit.dp(this@MainActivity, 10))
        }
        val body = UiKit.caption(this, getString(R.string.welcome_body)).apply {
            gravity = Gravity.CENTER
            textSize = 15.5f
            setPadding(UiKit.dp(this@MainActivity, 12), 0, UiKit.dp(this@MainActivity, 12), 0)
        }
        col.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        col.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val spacerMid = View(this)
        col.addView(spacerMid, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.2f))

        val startBtn = UiKit.pillButton(this, getString(R.string.get_started), primary = true).apply {
            setOnClickListener {
                providerSetupLauncher.launch(
                    Intent(this@MainActivity, ProviderSettingsActivity::class.java)
                        .putExtra(ProviderSettingsActivity.EXTRA_ONBOARDING, true),
                )
            }
        }
        val skipBtn = TextView(this).apply {
            text = getString(R.string.skip_for_now)
            setTextColor(UiKit.MUTED)
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(0, UiKit.dp(this@MainActivity, 16), 0, UiKit.dp(this@MainActivity, 6))
            setOnClickListener {
                showStage(if (ControlAccessibilityService.instance == null) Stage.ACCESS else finishOnboarding())
            }
        }
        col.addView(startBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        col.addView(skipBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return col
    }

    // ─────────────────── Step 3: Access / Orbit Stage ───────────────────

    private fun buildAccessView(): View {
        val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Top back button
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            UiKit.backButton(this) { showStage(Stage.WELCOME) },
            LinearLayout.LayoutParams(UiKit.dp(this, 42), UiKit.dp(this, 42)),
        )
        col.addView(topRow)

        val headingText = getString(if (triedAccessibility) R.string.setup_restricted_title else R.string.setup_access_title)
        col.addView(
            UiKit.pageTitle(this, headingText).apply {
                setPadding(0, UiKit.dp(this@MainActivity, 14), 0, 0)
            },
        )

        // Stage art: Orbiting real apps first, animated Restricted Settings guide if user returned blocked
        val stageArt: View = if (triedAccessibility) {
            RestrictedSettingsGuideView(this)
        } else {
            AppOrbitView(this)
        }
        col.addView(
            stageArt,
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
                topMargin = UiKit.dp(this@MainActivity, 12)
                bottomMargin = UiKit.dp(this@MainActivity, 12)
            },
        )

        val controlsName = getString(R.string.controls_name)
        val bodyText = when {
            triedAccessibility && isSamsung -> getString(R.string.setup_galaxy_body, controlsName)
            triedAccessibility -> getString(R.string.setup_restricted_body, controlsName)
            else -> getString(R.string.setup_access_body)
        }
        col.addView(
            UiKit.caption(this, bodyText).apply {
                textSize = 14.5f
                setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 18))
            },
        )

        val primaryBtn: Button = if (triedAccessibility) {
            UiKit.pillButton(this, getString(R.string.open_app_info), primary = true).apply {
                setOnClickListener { openAppInfo() }
            }
        } else {
            UiKit.pillButton(this, getString(R.string.open_accessibility), primary = true).apply {
                setOnClickListener {
                    triedAccessibility = true
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
        }
        col.addView(primaryBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val secondaryBtn = UiKit.pillButton(
            this,
            if (triedAccessibility) getString(R.string.open_accessibility) else getString(R.string.skip_for_now),
            primary = false,
        ).apply {
            setOnClickListener {
                if (triedAccessibility) {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    showStage(finishOnboarding())
                }
            }
        }
        col.addView(
            secondaryBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 10)
            },
        )
        return col
    }

    // ─────────────────── Step 4: Home Launchpad ───────────────────

    private fun buildHomeView(): View {
        val frame = FrameLayout(this)

        // Top bar: brand label + overflow ••• button
        val more = ImageButton(this).apply {
            setImageResource(R.drawable.ic_more)
            contentDescription = getString(R.string.more_options)
            background = UiKit.roundedBg(this@MainActivity, UiKit.SURFACE_ALT, 999, UiKit.BORDER)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10))
            setOnClickListener { showOverflowMenu(it) }
        }
        homeMoreBtn = more
        frame.addView(more, FrameLayout.LayoutParams(UiKit.dp(this, 44), UiKit.dp(this, 44), Gravity.TOP or Gravity.END))

        val brand = TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(UiKit.TEXT)
            textSize = 18f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }
        frame.addView(brand, FrameLayout.LayoutParams(WRAP_CONTENT, UiKit.dp(this, 44), Gravity.TOP or Gravity.START))

        // Center column: Orb + status + segmented mode switcher + widget offer
        val centerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val orbSize = UiKit.dp(this, 204)
        val orbContainer = object : FrameLayout(this) {
            override fun setPressed(pressed: Boolean) {
                super.setPressed(pressed)
                val s = if (pressed) 0.94f else 1f
                animate().scaleX(s).scaleY(s)
                    .setInterpolator(if (pressed) null else OvershootInterpolator(1.8f))
                    .setDuration(if (pressed) 80L else 230L)
                    .start()
            }
        }.apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { handleOrbTap() }
            setOnLongClickListener { showOverflowMenu(more); true }
        }

        val orbView = AirPilotOrbView(this).apply { configureGlider(visible = true, offsetYFraction = -0.14f) }
        homeOrb = orbView
        val orbText = TextView(this).apply {
            text = getString(R.string.start)
            setTextColor(0xffffffff.toInt())
            textSize = 21f
            letterSpacing = -0.015f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 38))
        }
        homeOrbLabel = orbText
        orbContainer.addView(orbView, MATCH_PARENT, MATCH_PARENT)
        orbContainer.addView(orbText, MATCH_PARENT, MATCH_PARENT)
        centerCol.addView(orbContainer, LinearLayout.LayoutParams(orbSize, orbSize))

        val status = UiKit.caption(this, "").apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 12), 0)
        }
        homeStatus = status
        centerCol.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Segmented mode toggle pill
        val modePill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.roundedBg(this@MainActivity, UiKit.SURFACE, 999, UiKit.BORDER)
            setPadding(UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 4))
        }
        homeModeVision = modeSegment(getString(R.string.mode_vision)) {
            store.save(store.load().copy(mode = SessionMode.SMART_VISION))
            refreshHome()
        }
        homeModeLive = modeSegment(getString(R.string.mode_live)) {
            store.save(store.load().copy(mode = SessionMode.GEMINI_LIVE))
            refreshHome()
        }
        modePill.addView(homeModeVision, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        modePill.addView(homeModeLive, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        centerCol.addView(
            modePill,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 20)
            },
        )

        val widgetOffer = TextView(this).apply {
            text = getString(R.string.add_widget)
            setTextColor(UiKit.CYAN)
            textSize = 13.5f
            visibility = View.GONE
            setPadding(0, UiKit.dp(this@MainActivity, 14), 0, 0)
            setOnClickListener {
                AirPilotWidget.requestPin(this@MainActivity)
                visibility = View.GONE
            }
        }
        homeWidgetOffer = widgetOffer
        centerCol.addView(widgetOffer, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        frame.addView(
            centerCol,
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 32)
            },
        )

        // Bottom area: Smart Vision quick composer + subtle footer credit
        val bottomCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedBg(this@MainActivity, UiKit.SURFACE, 999, UiKit.BORDER)
            setPadding(UiKit.dp(this@MainActivity, 14), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 6), UiKit.dp(this@MainActivity, 4))
        }
        val taskInput = EditText(this).apply {
            hint = getString(R.string.task_hint)
            setHintTextColor(0xff6b7280.toInt())
            setTextColor(UiKit.TEXT)
            textSize = 14.5f
            background = null
            isSingleLine = true
            setPadding(UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 10))
        }
        homeTaskInput = taskInput
        val micBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_mic)
            contentDescription = getString(R.string.speak_task)
            background = UiKit.roundedBg(this@MainActivity, UiKit.SURFACE_ALT, 999, 0)
            setPadding(UiKit.dp(this@MainActivity, 9), UiKit.dp(this@MainActivity, 9), UiKit.dp(this@MainActivity, 9), UiKit.dp(this@MainActivity, 9))
            setOnClickListener { launchFreeSpeechRecognizer() }
        }
        composer.addView(taskInput, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        composer.addView(micBtn, LinearLayout.LayoutParams(UiKit.dp(this, 40), UiKit.dp(this, 40)).apply {
            marginStart = UiKit.dp(this@MainActivity, 6)
        })
        homeComposer = composer
        bottomCol.addView(composer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = UiKit.dp(this@MainActivity, 12)
        })

        bottomCol.addView(
            UiKit.caption(this, getString(R.string.home_credit)).apply {
                textSize = 12.5f
                gravity = Gravity.CENTER
            },
        )
        frame.addView(bottomCol, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        return frame
    }

    private fun modeSegment(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 13.5f
        gravity = Gravity.CENTER
        setPadding(UiKit.dp(this@MainActivity, 16), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 16), UiKit.dp(this@MainActivity, 8))
        setOnClickListener { onClick() }
    }

    private fun refreshHome() {
        val cfg = store.load()
        val running = AgentForegroundService.active != null
        val axOk = ControlAccessibilityService.instance != null

        homeOrb?.setLive(running)
        homeOrbLabel?.text = getString(if (running) R.string.stop else R.string.start)

        val visionActive = cfg.mode == SessionMode.SMART_VISION
        homeModeVision?.setTextColor(if (visionActive) UiKit.CTA_INK else UiKit.MUTED)
        homeModeVision?.background = if (visionActive) UiKit.roundedBg(this, UiKit.CTA_FILL, 999, 0) else null
        homeModeLive?.setTextColor(if (!visionActive) UiKit.CTA_INK else UiKit.MUTED)
        homeModeLive?.background = if (!visionActive) UiKit.roundedBg(this, UiKit.CTA_FILL, 999, 0) else null

        homeComposer?.visibility = if (visionActive && !running) View.VISIBLE else View.GONE

        homeStatus?.text = when {
            running -> AgentForegroundService.status.value
            !axOk -> "Tap Start or enable Accessibility in Settings"
            visionActive -> "${cfg.providerType.displayName.substringBefore(" (")} · ${cfg.visionModel}"
            else -> "Gemini Live · ${cfg.geminiLiveModel}"
        }
        homeStatus?.setTextColor(
            when {
                running -> UiKit.CYAN
                !axOk -> UiKit.AMBER
                else -> UiKit.MUTED
            },
        )
        homeWidgetOffer?.visibility = if (!running && AirPilotWidget.shouldOfferWidget(this)) View.VISIBLE else View.GONE
    }

    private fun handleOrbTap() {
        val running = AgentForegroundService.active
        if (running != null) {
            running.stopSession("Stopped by user")
            refreshHome()
            return
        }
        val cfg = store.load()
        if (cfg.mode == SessionMode.GEMINI_LIVE) {
            beginStartFlow(SessionMode.GEMINI_LIVE, "")
        } else {
            val typed = homeTaskInput?.text?.toString()?.trim().orEmpty()
            if (typed.isNotEmpty()) {
                beginStartFlow(SessionMode.SMART_VISION, typed)
            } else {
                launchFreeSpeechRecognizer()
            }
        }
    }

    private fun showOverflowMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, getString(R.string.menu_providers))
        popup.menu.add(0, 2, 1, getString(R.string.menu_memory))
        popup.menu.add(0, 3, 2, getString(R.string.menu_widget))
        popup.menu.add(0, 4, 3, getString(R.string.menu_replay_setup))
        popup.menu.add(0, 5, 4, getString(R.string.menu_github))
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> startActivity(Intent(this, ProviderSettingsActivity::class.java))
                2 -> startActivity(Intent(this, MemoryActivity::class.java))
                3 -> {
                    if (!AirPilotWidget.requestPin(this)) {
                        Toast.makeText(this, "Pin widgets from your launcher's widget drawer", Toast.LENGTH_SHORT).show()
                    }
                }
                4 -> {
                    triedAccessibility = false
                    showStage(Stage.WELCOME)
                }
                5 -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL))) }
            }
            true
        }
        popup.show()
    }

    private fun openAppInfo() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", packageName, null))
        startActivity(intent)
    }

    private fun launchFreeSpeechRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.task_hint))
        }
        runCatching { speechLauncher.launch(intent) }.onFailure {
            Toast.makeText(this, "No speech recognizer found; type your task below", Toast.LENGTH_LONG).show()
        }
    }

    private fun beginStartFlow(mode: SessionMode, task: String) {
        if (ControlAccessibilityService.instance == null) {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.setup_access_title))
                .setMessage(getString(R.string.setup_access_body))
                .setPositiveButton(getString(R.string.open_accessibility)) { _, _ ->
                    triedAccessibility = true
                    showStage(Stage.ACCESS)
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .setNegativeButton("Cancel", null)
                .show()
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
            Toast.makeText(this, "Speak or type a task first", Toast.LENGTH_SHORT).show()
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
}
