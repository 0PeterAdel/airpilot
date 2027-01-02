// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.Manifest
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import io.airpilot.android.R
import io.airpilot.android.accessibility.AccessibilityHealth
import io.airpilot.android.accessibility.AccessibilityState
import io.airpilot.android.accessibility.SecureSettingsRebinder
import io.airpilot.android.accessibility.ShizukuRebinder
import io.airpilot.android.agent.AppLauncher
import io.airpilot.android.providers.ProviderConfig
import io.airpilot.android.providers.ProviderStore
import io.airpilot.android.providers.ProviderType
import io.airpilot.android.providers.SessionMode
import io.airpilot.android.service.AgentForegroundService
import io.airpilot.android.service.ControlAccessibilityService
import io.airpilot.android.service.KeepAliveService
import io.airpilot.android.update.AppUpdateManager
import io.airpilot.android.update.UpdateInfo
import io.airpilot.android.wake.WakeModelManager
import io.airpilot.android.wake.WakeProfileStore
import io.airpilot.android.wake.WakeWordService
import io.airpilot.android.widget.AirPilotWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

/**
 * AirPilot v2 main activity:
 * - Pure OLED onboarding (Provider -> App info (Android 13+) -> Accessibility -> Optional battery settings)
 * - Clean Home Launchpad launching Gemini Live Voice + Screen directly from the 204dp Orb
 * - Sleek Dark OLED connected-provider switcher pill when more than one provider key is linked
 * - Dark OLED bottom sheets for overflow options and dialogs (zero stock light popups)
 */
class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_AUTO_START = "auto_start"
        const val EXTRA_STAY_IN_APP = "stay_in_app"
        private const val GITHUB_URL = "https://github.com/0PeterAdel/airpilot"
    }

    private val setupBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = backFromSetup()
    }

    private lateinit var store: ProviderStore
    private lateinit var updateManager: AppUpdateManager
    private lateinit var rootFrame: FrameLayout
    private lateinit var stageContainer: FrameLayout
    private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var updateDialog: MandatoryUpdateDialog? = null

    private var currentStage = SetupStage.HOME
    private var triedAccessibility = false
    private var restrictedBeforeAppInfo = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var axCheckStartedAtMs = 0L
    private var pendingStartAfterReconnect = false
    private var pendingStayInApp = false
    private var leavingForExternalFlow = false
    private var lastSelfHealAttemptMs = 0L
    private var selfHealingInFlight = false

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuRebinder.REQUEST_CODE) {
            runOnUiThread {
                val granted = grantResult == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    store.setShizukuSelfHeal(true)
                    Toast.makeText(this, "Shizuku auto-reconnect enabled", Toast.LENGTH_SHORT).show()
                    if (currentAccessibilityState() == AccessibilityState.KILLED_BY_SYSTEM) {
                        attemptAutoSelfHeal(startAfter = false)
                    } else if (currentStage == SetupStage.HOME) {
                        refreshHome()
                    }
                } else {
                    store.setShizukuSelfHeal(false)
                    Toast.makeText(this, "Shizuku permission denied", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private val reconnectRecheckRunnable = Runnable {
        if (currentStage == SetupStage.HOME) {
            refreshHome()
        }
        if (pendingStartAfterReconnect) {
            pendingStartAfterReconnect = false
            if (ControlAccessibilityService.instance != null) {
                beginLiveSession()
            } else {
                showAccessibilityRecoverySheet()
            }
        }
    }

    private val accessibilityListener: () -> Unit = {
        runOnUiThread {
            if (ControlAccessibilityService.instance != null) {
                mainHandler.removeCallbacks(reconnectRecheckRunnable)
                val shouldStart = pendingStartAfterReconnect
                pendingStartAfterReconnect = false
                val next = currentStage.onControlsChanged(connected = true)
                when {
                    next != currentStage -> showStage(next)
                    canFinishSetup(currentStage) -> finishOnboarding()
                    currentStage == SetupStage.HOME -> refreshHome()
                }
                if (shouldStart) {
                    beginLiveSession()
                }
            } else if (currentStage == SetupStage.HOME) {
                axCheckStartedAtMs = SystemClock.elapsedRealtime()
                refreshHome()
            }
        }
    }

    // Home view references
    private var homeOrb: AirPilotOrbView? = null
    private var homeOrbLabel: TextView? = null
    private var homeStatus: TextView? = null
    private var homeProviderPill: LinearLayout? = null
    private var homeProviderDot: View? = null
    private var homeProviderText: TextView? = null
    private var homeWidgetOffer: TextView? = null
    private var homeZeroKeyRow: LinearLayout? = null
    private var homeMoreBtn: ImageButton? = null

    private val providerSetupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) startControlsSetup()
    }

    private val micPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startCaptureOrLaunch()
        } else {
            Toast.makeText(this, "Microphone permission is required for Gemini Live voice", Toast.LENGTH_LONG).show()
        }
    }

    private val screenCaptureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        val stayInApp = pendingStayInApp || store.load().stayInCurrentApp
        pendingStayInApp = false
        if (res.resultCode == RESULT_OK && data != null) {
            launchAgentService(projectionData = data, stayInApp = stayInApp)
        } else {
            Toast.makeText(this, "Screen capture permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchAgentService(projectionData: Intent?, stayInApp: Boolean) {
        val svc = Intent(this, AgentForegroundService::class.java)
            .putExtra(AgentForegroundService.EXTRA_MODE, SessionMode.GEMINI_LIVE.id)
            .putExtra(AgentForegroundService.EXTRA_TASK, "")
            .putExtra(AgentForegroundService.EXTRA_STAY_IN_APP, stayInApp)
        if (projectionData != null) {
            svc.putExtra(AgentForegroundService.EXTRA_PROJECTION, projectionData)
        }
        startForegroundService(svc)
        if (stayInApp) {
            moveTaskToBack(true)
        } else {
            refreshHome()
        }
    }

    private fun startCaptureOrLaunch() {
        val cfg = store.load()
        val ax = ControlAccessibilityService.instance
        val stayInApp = pendingStayInApp || cfg.stayInCurrentApp
        if (cfg.useZeroPromptCapture && ax != null && ax.canTakeScreenshotNow()) {
            pendingStayInApp = false
            launchAgentService(projectionData = null, stayInApp = stayInApp)
        } else {
            requestScreenCapture()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ProviderStore(this)
        updateManager = AppUpdateManager(this)

        rootFrame = FrameLayout(this).apply { setBackgroundColor(UiKit.BG) }
        stageContainer = FrameLayout(this)
        rootFrame.addView(stageContainer, MATCH_PARENT, MATCH_PARENT)
        UiKit.applySystemBarPadding(rootFrame, stageContainer, horizDp = 24, topExtraDp = 12, bottomExtraDp = 20)
        setContentView(rootFrame)

        axCheckStartedAtMs = SystemClock.elapsedRealtime()
        ControlAccessibilityService.addStatusListener(accessibilityListener)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        KeepAliveService.sync(this)
        AppLauncher.warmCacheAsync(applicationContext)

        onBackPressedDispatcher.addCallback(this, setupBack)
        val restored = SetupStage.entries.firstOrNull { it.name == savedInstanceState?.getString("setup_stage") }
        triedAccessibility = savedInstanceState?.getBoolean("tried_accessibility") == true
        restrictedBeforeAppInfo = savedInstanceState?.getBoolean("restricted_before_app_info") == true
        showStage(restored ?: if (store.isSetupComplete()) SetupStage.HOME else SetupStage.WELCOME)

        if (handleRoutineImportIntent(intent)) {
            triggerUpdateCheck(force = true)
            return
        }
        val cachedUpdate = updateManager.loadPendingUpdate(AppUpdateManager.installedVersionName(this))
        if (cachedUpdate != null) {
            showMandatoryUpdate(cachedUpdate)
        } else if (intent?.getBooleanExtra(EXTRA_AUTO_START, false) == true && currentStage == SetupStage.HOME) {
            pendingStayInApp = intent?.getBooleanExtra(EXTRA_STAY_IN_APP, false) == true
            beginLiveSession()
        }
        triggerUpdateCheck(force = true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (handleRoutineImportIntent(intent)) return
        val cachedUpdate = updateManager.loadPendingUpdate(AppUpdateManager.installedVersionName(this))
        if (cachedUpdate != null) {
            showMandatoryUpdate(cachedUpdate)
            return
        }
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false) && currentStage == SetupStage.HOME) {
            pendingStayInApp = intent.getBooleanExtra(EXTRA_STAY_IN_APP, false)
            beginLiveSession()
        }
    }

    private fun handleRoutineImportIntent(intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        if (data.scheme != "airpilot" || data.host != "routine") return false
        startActivity(
            Intent(this, RoutinesActivity::class.java)
                .putExtra(RoutinesActivity.EXTRA_IMPORT_RECIPE, data.toString()),
        )
        intent.data = null
        return true
    }

    override fun onResume() {
        super.onResume()
        updateDialog?.resumePendingInstallIfReady()
        val cachedUpdate = updateManager.loadPendingUpdate(AppUpdateManager.installedVersionName(this))
        if (cachedUpdate != null) {
            showMandatoryUpdate(cachedUpdate)
        } else {
            updateDialog?.dismissQuietly()
            updateDialog = null
        }
        triggerUpdateCheck(force = false)
        if (AgentForegroundService.active == null) {
            val wakeStore = WakeProfileStore(this)
            if (wakeStore.isWakeEnabled() &&
                wakeStore.hasEnrolledProfile() &&
                WakeModelManager.isPackReady(this) &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ) {
                WakeWordService.start(this)
            }
        }

        axCheckStartedAtMs = SystemClock.elapsedRealtime()
        leavingForExternalFlow = false
        syncRecentsShield()
        val allowed = if (currentStage == SetupStage.APP_INFO && restrictedBeforeAppInfo) {
            AccessibilityHealth.restrictedSettingsAllowed(this)
        } else null
        val next = currentStage.onControlsChanged(ControlAccessibilityService.instance != null)
            .onAppInfoReturn(restrictedBeforeAppInfo, allowed)
        restrictedBeforeAppInfo = false
        when {
            next != currentStage -> showStage(next)
            canFinishSetup(currentStage) -> finishOnboarding()
            currentStage == SetupStage.ACCESS && triedAccessibility -> showStage(currentStage)
            currentStage == SetupStage.HOME -> refreshHome()
        }
    }

    override fun onPause() {
        syncRecentsShield()
        super.onPause()
    }

    private fun syncRecentsShield() {
        val exclude = AccessibilityHealth.shouldExcludeFromRecents(
            setupComplete = store.isSetupComplete(),
            isHomeStage = currentStage == SetupStage.HOME,
            alwaysReadyKeepAlive = store.load().alwaysReadyKeepAlive,
            leavingForExternalFlow = leavingForExternalFlow,
        )
        runCatching {
            getSystemService(ActivityManager::class.java)?.appTasks?.forEach { task ->
                task.setExcludeFromRecents(exclude)
            }
        }
    }

    private fun openProviderSettings(onboarding: Boolean = false) {
        leavingForExternalFlow = true
        syncRecentsShield()
        val intent = Intent(this, ProviderSettingsActivity::class.java)
        if (onboarding) {
            intent.putExtra(ProviderSettingsActivity.EXTRA_ONBOARDING, true)
            providerSetupLauncher.launch(intent)
        } else {
            startActivity(intent)
        }
    }

    override fun onDestroy() {
        updateDialog?.dismissQuietly()
        updateDialog = null
        updateScope.cancel()
        mainHandler.removeCallbacks(reconnectRecheckRunnable)
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        ControlAccessibilityService.removeStatusListener(accessibilityListener)
        super.onDestroy()
    }

    private fun triggerUpdateCheck(force: Boolean, notifyUpToDate: Boolean = false) {
        val currentVersion = AppUpdateManager.installedVersionName(this)
        updateScope.launch {
            val found = updateManager.checkForUpdate(currentVersion = currentVersion, force = force)
            if (isFinishing || isDestroyed) return@launch
            if (found != null) {
                AgentForegroundService.active?.stopSession("Update required")
                showMandatoryUpdate(found)
                updateDialog?.showCheckingFailedOrClearStatus()
            } else {
                updateDialog?.dismissQuietly()
                updateDialog = null
                if (notifyUpToDate) {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.update_up_to_date, currentVersion),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun showMandatoryUpdate(info: UpdateInfo) {
        if (isFinishing || isDestroyed) return
        val currentVersion = AppUpdateManager.installedVersionName(this)
        val existing = updateDialog
        if (existing != null && existing.isShowing) {
            existing.updateInfo(info)
            return
        }
        val dialog = MandatoryUpdateDialog(
            activity = this,
            updateManager = updateManager,
            scope = updateScope,
            info = info,
            currentVersion = currentVersion,
            onRecheck = { triggerUpdateCheck(force = true) },
        )
        updateDialog = dialog
        dialog.show()
    }

    private fun startControlsSetup() {
        triedAccessibility = false
        showStage(
            SetupStage.afterProvider(
                Build.VERSION.SDK_INT,
                connected = ControlAccessibilityService.instance != null,
                enabledInSettings = AccessibilityHealth.isEnabledInSettings(this),
            ),
        )
    }

    private fun finishOnboarding() {
        store.setSetupComplete(true)
        showStage(SetupStage.HOME)
    }

    private fun backFromSetup() {
        when {
            currentStage == SetupStage.KEEP_ALIVE -> finishOnboarding()
            currentStage == SetupStage.ACCESS && Build.VERSION.SDK_INT >= 33 -> showStage(SetupStage.APP_INFO)
            currentStage == SetupStage.WELCOME || store.isSetupComplete() -> showStage(SetupStage.HOME)
            else -> showStage(SetupStage.WELCOME)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("setup_stage", currentStage.name)
        outState.putBoolean("tried_accessibility", triedAccessibility)
        outState.putBoolean("restricted_before_app_info", restrictedBeforeAppInfo)
        super.onSaveInstanceState(outState)
    }

    private fun canFinishSetup(stage: SetupStage): Boolean =
        stage == SetupStage.KEEP_ALIVE && stage.canFinishAutomatically(
            connected = ControlAccessibilityService.instance != null,
            batteryExempt = AccessibilityHealth.isIgnoringBatteryOptimizations(this),
        )

    private fun showStage(stage: SetupStage) {
        if (canFinishSetup(stage)) {
            finishOnboarding()
            return
        }
        currentStage = stage
        setupBack.isEnabled = stage != SetupStage.HOME && (stage != SetupStage.WELCOME || store.isSetupComplete())
        if (stage == SetupStage.HOME) leavingForExternalFlow = false
        syncRecentsShield()
        stageContainer.removeAllViews()
        val view = when (stage) {
            SetupStage.WELCOME -> buildWelcomeView()
            SetupStage.APP_INFO, SetupStage.ACCESS, SetupStage.KEEP_ALIVE -> buildControlsSetup(stage)
            SetupStage.HOME -> buildHomeView()
        }
        view.alpha = 0f
        stageContainer.addView(view, MATCH_PARENT, MATCH_PARENT)
        view.animate().alpha(1f).setDuration(220L).start()
        if (stage == SetupStage.HOME) refreshHome()
    }

    // ─────────────────── Step 1: Welcome ───────────────────

    private fun buildWelcomeView(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(UiKit.dp(this@MainActivity, 6), 0, UiKit.dp(this@MainActivity, 6), 0)
        }
        col.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        col.addView(AirPilotOrbView(this), LinearLayout.LayoutParams(UiKit.dp(this, 220), UiKit.dp(this, 220)))

        col.addView(
            UiKit.pageTitle(this, getString(R.string.welcome_title)).apply {
                gravity = Gravity.CENTER
                textSize = 30f
                setPadding(0, UiKit.dp(this@MainActivity, 20), 0, UiKit.dp(this@MainActivity, 10))
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        col.addView(
            UiKit.caption(this, getString(R.string.welcome_body)).apply {
                gravity = Gravity.CENTER
                textSize = 15.5f
                setPadding(UiKit.dp(this@MainActivity, 12), 0, UiKit.dp(this@MainActivity, 12), 0)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        col.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.2f))

        val startBtn = UiKit.pillButton(this, getString(R.string.get_started), primary = true).apply {
            setOnClickListener {
                openProviderSettings(onboarding = true)
            }
        }
        val skipBtn = TextView(this).apply {
            text = getString(R.string.skip_for_now)
            setTextColor(UiKit.MUTED)
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(0, UiKit.dp(this@MainActivity, 16), 0, UiKit.dp(this@MainActivity, 6))
            setOnClickListener {
                startControlsSetup()
            }
        }
        col.addView(startBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        col.addView(skipBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return col
    }

    private fun buildControlsSetup(stage: SetupStage): View {
        val appInfo = stage == SetupStage.APP_INFO
        val keepAlive = stage == SetupStage.KEEP_ALIVE
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val size = UiKit.dp(this, 44)
        header.addView(UiKit.backButton(this, ::backFromSetup), size, size)
        if (keepAlive) {
            header.addView(UiKit.badge(this, getString(R.string.setup_optional), 0x2622d3ee, UiKit.CYAN))
        }
        col.addView(header, MATCH_PARENT, WRAP_CONTENT)
        val title = when {
            appInfo -> R.string.setup_restricted_title
            keepAlive -> R.string.menu_keep_alive
            else -> R.string.setup_access_title
        }
        col.addView(UiKit.pageTitle(this, getString(title)).apply {
            setPadding(0, UiKit.dp(context, 14), 0, 0)
        }, MATCH_PARENT, WRAP_CONTENT)

        val art = SetupGuideView(this, stage)
        art.minimumHeight = UiKit.dp(this, 208)
        col.addView(art, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f).apply {
            topMargin = UiKit.dp(this@MainActivity, 12)
            bottomMargin = UiKit.dp(this@MainActivity, 12)
        })
        val body = when {
            appInfo -> getString(R.string.setup_restricted_body)
            keepAlive -> getString(R.string.setup_battery_body)
            else -> getString(R.string.setup_access_body, getString(R.string.controls_name))
        }
        col.addView(UiKit.caption(this, body).apply { textSize = 15f }, MATCH_PARENT, WRAP_CONTENT)

        fun button(label: Int, primary: Boolean = false, action: () -> Unit) {
            val view = UiKit.pillButton(this, getString(label), primary).apply {
                setOnClickListener { action() }
            }
            col.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 10)
            })
        }
        when {
            appInfo -> {
                button(R.string.open_app_info, true) {
                    restrictedBeforeAppInfo = AccessibilityHealth.restrictedSettingsAllowed(this) == false
                    openAppInfo()
                }
                button(R.string.setup_next) { showStage(SetupStage.ACCESS) }
            }
            keepAlive -> {
                button(R.string.setup_battery_open, true) { openBatterySettings() }
                button(R.string.setup_more_options) { showKeepAliveSheet(needsReconnect = false) }
                button(R.string.setup_next) { finishOnboarding() }
            }
            else -> {
                button(R.string.open_accessibility, true) {
                    DarkSheets.showAccessibilityDisclosure(this) {
                        triedAccessibility = true
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                }
                // Some phones only show the restricted settings option after the first attempt.
                if (triedAccessibility && Build.VERSION.SDK_INT >= 33) {
                    button(R.string.setup_blocked) { showStage(SetupStage.APP_INFO) }
                }
                button(R.string.skip_for_now) { finishOnboarding() }
            }
        }
        return ScrollView(this).apply {
            isFillViewport = true
            addView(col, MATCH_PARENT, WRAP_CONTENT)
        }
    }

    private fun openBatterySettings() {
        runCatching { startActivity(AccessibilityHealth.buildBatteryUnrestrictedIntent(this)) }
            .onFailure { openAppInfo() }
    }

    private fun buildHomeView(): View {
        val frame = FrameLayout(this)

        val more = ImageButton(this).apply {
            setImageResource(R.drawable.ic_more)
            contentDescription = getString(R.string.more_options)
            background = UiKit.roundedBg(this@MainActivity, UiKit.SURFACE_ALT, 999, UiKit.BORDER)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10))
            setOnClickListener { showOverflowMenu() }
        }
        homeMoreBtn = more
        frame.addView(more, FrameLayout.LayoutParams(UiKit.dp(this, 44), UiKit.dp(this, 44), Gravity.TOP or Gravity.END))

        val brand = TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(UiKit.TEXT)
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }
        frame.addView(brand, FrameLayout.LayoutParams(WRAP_CONTENT, UiKit.dp(this, 44), Gravity.TOP or Gravity.START))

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
            setOnLongClickListener { showOverflowMenu(); true }
        }

        val orbView = AirPilotOrbView(this).apply { configureGlider(visible = true, offsetYFraction = -0.14f) }
        homeOrb = orbView
        val orbText = TextView(this).apply {
            text = getString(R.string.start)
            setTextColor(0xffffffff.toInt())
            textSize = 22f
            letterSpacing = -0.015f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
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
            setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 16), UiKit.dp(this@MainActivity, 12), 0)
        }
        homeStatus = status
        centerCol.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Connected multi-provider switcher pill (visible when 2+ provider keys are linked)
        val provPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = UiKit.roundedBg(this@MainActivity, UiKit.SURFACE, 999, UiKit.BORDER)
            setPadding(UiKit.dp(this@MainActivity, 14), UiKit.dp(this@MainActivity, 9), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 9))
            setOnClickListener { showConnectedProvidersSheet() }
        }
        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(UiKit.GREEN)
            }
        }
        homeProviderDot = dot
        val provLabel = TextView(this).apply {
            setTextColor(UiKit.TEXT)
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        homeProviderText = provLabel
        provPill.addView(dot, LinearLayout.LayoutParams(UiKit.dp(this, 8), UiKit.dp(this, 8)).apply {
            marginEnd = UiKit.dp(this@MainActivity, 8)
        })
        provPill.addView(provLabel)
        provPill.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_down)
                contentDescription = "Switch provider"
            },
            LinearLayout.LayoutParams(UiKit.dp(this, 18), UiKit.dp(this, 18)).apply {
                marginStart = UiKit.dp(this@MainActivity, 6)
            },
        )
        homeProviderPill = provPill
        centerCol.addView(
            provPill,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 16)
            },
        )

        // Zero-key first 60 seconds row (shown only before user links an AI key)
        val zeroKeyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        val offlineBtn = UiKit.pillButton(
            this,
            getString(R.string.home_zero_key_routines),
            primary = false,
            fill = 0x1a22c55e,
            ink = UiKit.GREEN,
            strokeColor = 0x4422c55e,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@MainActivity, 38)
            setPadding(UiKit.dp(this@MainActivity, 14), 0, UiKit.dp(this@MainActivity, 14), 0)
            setOnClickListener { startActivity(Intent(this@MainActivity, RoutinesActivity::class.java)) }
        }
        val connectBtn = UiKit.pillButton(
            this,
            getString(R.string.home_zero_key_connect),
            primary = false,
            fill = 0x1a22d3ee,
            ink = UiKit.CYAN,
            strokeColor = 0x4422d3ee,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@MainActivity, 38)
            setPadding(UiKit.dp(this@MainActivity, 14), 0, UiKit.dp(this@MainActivity, 14), 0)
            setOnClickListener { openProviderSettings() }
        }
        zeroKeyRow.addView(
            offlineBtn,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = UiKit.dp(this@MainActivity, 8)
            },
        )
        zeroKeyRow.addView(connectBtn)
        homeZeroKeyRow = zeroKeyRow
        centerCol.addView(
            zeroKeyRow,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 16)
            },
        )

        val widgetOffer = TextView(this).apply {
            text = getString(R.string.add_widget)
            setTextColor(UiKit.CYAN)
            textSize = 13.5f
            visibility = View.GONE
            setPadding(0, UiKit.dp(this@MainActivity, 16), 0, 0)
            setOnClickListener {
                AirPilotWidget.requestPin(this@MainActivity)
                visibility = View.GONE
            }
        }
        homeWidgetOffer = widgetOffer
        centerCol.addView(widgetOffer, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        frame.addView(
            centerCol,
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER),
        )

        frame.addView(
            UiKit.caption(this, getString(R.string.home_credit)).apply {
                textSize = 12.5f
                gravity = Gravity.CENTER
            },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM),
        )
        return frame
    }

    private fun currentAccessibilityState(): AccessibilityState {
        val elapsed = (SystemClock.elapsedRealtime() - axCheckStartedAtMs).coerceAtLeast(0L)
        return AccessibilityHealth.currentState(this, elapsed)
    }

    private fun scheduleReconnectRecheckIfNeeded(state: AccessibilityState) {
        mainHandler.removeCallbacks(reconnectRecheckRunnable)
        if (state == AccessibilityState.RECONNECTING) {
            val elapsed = (SystemClock.elapsedRealtime() - axCheckStartedAtMs).coerceAtLeast(0L)
            val remaining = (AccessibilityHealth.RECONNECT_GRACE_MS - elapsed).coerceAtLeast(100L)
            mainHandler.postDelayed(reconnectRecheckRunnable, remaining)
        }
    }

    private fun refreshHome() {
        val cfg = store.load()
        val running = AgentForegroundService.active != null
        val axState = currentAccessibilityState()
        if (!running && axState == AccessibilityState.KILLED_BY_SYSTEM && canAutoSelfHeal(cfg)) {
            attemptAutoSelfHeal(startAfter = false)
        }
        scheduleReconnectRecheckIfNeeded(axState)
        val hasLiveKey = cfg.effectiveGeminiLiveKey().isNotBlank()
        val connected = store.connectedProviders()

        homeOrb?.setLive(running)
        homeOrbLabel?.text = getString(if (running) R.string.stop else R.string.start)

        homeStatus?.text = when {
            running -> AgentForegroundService.status.value
            selfHealingInFlight -> getString(R.string.home_auto_healing)
            axState == AccessibilityState.RECONNECTING -> getString(R.string.home_reconnecting_accessibility)
            axState == AccessibilityState.KILLED_BY_SYSTEM -> getString(R.string.home_accessibility_killed)
            axState == AccessibilityState.DISABLED -> getString(R.string.home_enable_accessibility)
            !hasLiveKey -> getString(R.string.home_connect_gemini_key)
            else -> "Gemini Live · ${cfg.geminiLiveModel}"
        }
        homeStatus?.setTextColor(
            when {
                running || selfHealingInFlight || axState == AccessibilityState.RECONNECTING -> UiKit.CYAN
                axState != AccessibilityState.CONNECTED || !hasLiveKey -> UiKit.AMBER
                else -> UiKit.MUTED
            },
        )

        if (!running && connected.size > 1) {
            val activeShort = shortProviderName(cfg.providerType)
            homeProviderText?.text = "$activeShort · ${connected.size} keys"
            (homeProviderDot?.background as? GradientDrawable)?.setColor(providerColor(cfg.providerType))
            homeProviderPill?.visibility = View.VISIBLE
        } else {
            homeProviderPill?.visibility = View.GONE
        }

        homeZeroKeyRow?.visibility = if (!running && !hasLiveKey && connected.isEmpty()) View.VISIBLE else View.GONE
        homeWidgetOffer?.visibility = if (!running && AirPilotWidget.shouldOfferWidget(this)) View.VISIBLE else View.GONE
    }

    private fun showConnectedProvidersSheet() {
        val connected = store.connectedProviders()
        val active = store.load().providerType
        val options = connected.map { type ->
            val masked = store.maskedKeyFor(type)
            val model = store.loadModelFor(type)
            val role = if (type == ProviderType.GEMINI) "Live Voice" else "Saved key"
            val sub = buildString {
                if (masked.isNotEmpty()) append(masked) else append("Local endpoint")
                if (model.isNotBlank()) append(" · $model")
            }
            DarkSheets.SheetOption(
                id = type.id,
                title = type.displayName.substringBefore(" ("),
                subtitle = sub,
                badge = role,
                badgeColor = if (type == ProviderType.GEMINI) UiKit.CYAN else UiKit.GREEN,
                badgeBg = if (type == ProviderType.GEMINI) 0x2622d3ee else 0x2622c55e,
            )
        } + DarkSheets.SheetOption(
            id = "__manage__",
            title = "Manage providers & keys",
            subtitle = "Connect, replace, or remove API keys",
        )
        DarkSheets.showPickerSheet(
            context = this,
            title = "Connected providers",
            subtitle = "Gemini Live uses your Google AI Studio key by default.",
            options = options,
            selectedId = active.id,
            searchable = false,
        ) { chosen ->
            if (chosen.id == "__manage__") {
                openProviderSettings()
            } else {
                store.setActiveProvider(ProviderType.fromId(chosen.id))
                refreshHome()
                Toast.makeText(this, "Active provider: ${chosen.title}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handleOrbTap() {
        val running = AgentForegroundService.active
        if (running != null) {
            running.stopSession("Stopped by user")
            refreshHome()
            return
        }
        beginLiveSession()
    }

    private fun showOverflowMenu() {
        val currentVer = AppUpdateManager.installedVersionName(this)
        val status = currentAccessibilityState()
        val statusLabel = when (status) {
            AccessibilityState.CONNECTED -> R.string.menu_controls_active
            AccessibilityState.DISABLED -> R.string.menu_controls_disabled
            AccessibilityState.RECONNECTING -> R.string.home_reconnecting_accessibility
            AccessibilityState.KILLED_BY_SYSTEM -> R.string.menu_controls_paused
        }
        fun item(id: String, icon: Int, title: Int, subtitle: Int, color: Int) =
            DarkSheets.GridOption(id, icon, getString(title), getString(subtitle), color)

        val highlights = listOf(
            item("providers", R.drawable.ic_key, R.string.menu_providers, R.string.menu_provider_hint, UiKit.CYAN),
            item("wake", R.drawable.ic_mic, R.string.menu_wake_word, R.string.menu_wake_hint, 0xff60a5fa.toInt()),
            item("keep_alive", R.drawable.ic_menu_shield, R.string.menu_keep_alive, statusLabel, 0xff34d399.toInt()),
        )
        val muted = 0xff94a3b8.toInt()
        val gridItems = listOf(
            item("copilot", R.drawable.ic_spark, R.string.menu_copilot, R.string.menu_screen_hint, UiKit.CYAN),
            item("routines", R.drawable.ic_menu_routines, R.string.menu_automation, R.string.menu_tasks_hint, UiKit.GREEN),
            item("memory", R.drawable.ic_menu_memory, R.string.menu_memory, R.string.menu_memory_hint, 0xffa78bfa.toInt()),
            item("widget", R.drawable.ic_menu_widget, R.string.menu_widget, R.string.menu_widget_hint, muted),
            item("replay", R.drawable.ic_menu_replay, R.string.menu_replay_setup, R.string.menu_replay_hint, muted),
            item("mcp", R.drawable.ic_menu_mcp, R.string.menu_mcp, R.string.menu_soon, 0xff64748b.toInt()),
        )
        val footerItems = listOf(
            DarkSheets.GridOption("check_update", R.drawable.ic_menu_update, "v$currentVer"),
            DarkSheets.GridOption("github", R.drawable.ic_menu_code, "GitHub"),
            DarkSheets.GridOption("privacy", R.drawable.ic_menu_shield, getString(R.string.privacy_policy_link)),
        )
        DarkSheets.showGridMenuSheet(
            this,
            getString(R.string.app_name),
            highlights,
            gridItems,
            footerItems,
        ) { id ->
            when (id) {
                "privacy" -> runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://0peteradel.github.io/airpilot/privacy.html")))
                }
                "providers" -> openProviderSettings()
                "copilot" -> {
                    io.airpilot.android.copilot.CopilotContextHolder.captureBeforeLaunch(this, ControlAccessibilityService.instance)
                    startActivity(Intent(this, SpotlightCopilotActivity::class.java))
                }
                "wake" -> startActivity(Intent(this, WakeWordSetupActivity::class.java))
                "routines" -> startActivity(Intent(this, RoutinesActivity::class.java))
                "memory" -> startActivity(Intent(this, MemoryActivity::class.java))
                "mcp" -> Toast.makeText(this, getString(R.string.menu_mcp_soon_toast), Toast.LENGTH_SHORT).show()
                "keep_alive" -> showKeepAliveSheet(needsReconnect = currentAccessibilityState() == AccessibilityState.KILLED_BY_SYSTEM)
                "check_update" -> {
                    Toast.makeText(this, getString(R.string.update_checking), Toast.LENGTH_SHORT).show()
                    triggerUpdateCheck(force = true, notifyUpToDate = true)
                }
                "widget" -> {
                    if (!AirPilotWidget.requestPin(this)) {
                        Toast.makeText(this, "Pin widgets from your launcher's widget drawer", Toast.LENGTH_SHORT).show()
                    }
                }
                "replay" -> {
                    triedAccessibility = false
                    showStage(SetupStage.WELCOME)
                }
                "github" -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL))) }
            }
        }
    }

    private fun openAppInfo() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", packageName, null))
        startActivity(intent)
    }

    private fun showAccessibilityRecoverySheet() {
        showKeepAliveSheet(needsReconnect = true)
    }

    private fun canAutoSelfHeal(cfg: ProviderConfig): Boolean {
        if (selfHealingInFlight) return false
        val now = SystemClock.elapsedRealtime()
        if (lastSelfHealAttemptMs != 0L && now - lastSelfHealAttemptMs < 15_000L) return false
        return SecureSettingsRebinder.hasPermission(this) ||
            (cfg.shizukuSelfHeal && ShizukuRebinder.hasPermission())
    }

    private fun attemptAutoSelfHeal(startAfter: Boolean) {
        if (selfHealingInFlight) return
        val useSecureSettings = SecureSettingsRebinder.hasPermission(this)
        val useShizuku = store.load().shizukuSelfHeal && ShizukuRebinder.hasPermission()
        if (!useSecureSettings && !useShizuku) {
            if (startAfter) showAccessibilityRecoverySheet()
            return
        }
        lastSelfHealAttemptMs = SystemClock.elapsedRealtime()
        selfHealingInFlight = true
        if (startAfter) pendingStartAfterReconnect = true
        homeStatus?.text = getString(if (useSecureSettings) R.string.home_auto_healing else R.string.home_shizuku_healing)
        homeStatus?.setTextColor(UiKit.CYAN)
        updateScope.launch {
            val ok = when {
                useSecureSettings -> runCatching { SecureSettingsRebinder.rebindControls(this@MainActivity) }.getOrDefault(false)
                else -> runCatching { ShizukuRebinder.rebindControls(this@MainActivity) }.getOrDefault(false)
            }
            selfHealingInFlight = false
            if (isFinishing || isDestroyed) return@launch
            if (ok) {
                axCheckStartedAtMs = SystemClock.elapsedRealtime()
                scheduleReconnectRecheckIfNeeded(AccessibilityState.RECONNECTING)
                if (currentStage == SetupStage.HOME) refreshHome()
            } else {
                val shouldShowSheet = pendingStartAfterReconnect
                pendingStartAfterReconnect = false
                if (currentStage == SetupStage.HOME) refreshHome()
                if (shouldShowSheet) showAccessibilityRecoverySheet()
            }
        }
    }

    private fun showKeepAliveSheet(needsReconnect: Boolean) {
        val cfg = store.load()
        val standbyOn = cfg.alwaysReadyKeepAlive
        val standbyActive = standbyOn && KeepAliveService.isRunning
        val secureHealGranted = SecureSettingsRebinder.hasPermission(this)
        val unusedOff = AccessibilityHealth.isUnusedAppRestrictionsDisabled(this)
        val shizukuRunning = ShizukuRebinder.isShizukuRunning()
        val shizukuReady = ShizukuRebinder.hasPermission()
        val batteryOk = AccessibilityHealth.isIgnoringBatteryOptimizations(this)
        val autostartIntent = AccessibilityHealth.buildXiaomiAutostartIntent(this)
        val isXiaomi = AccessibilityHealth.isXiaomiFamily() || autostartIntent != null
        val controlsName = getString(R.string.controls_name)

        val options = buildList {
            if (currentAccessibilityState() == AccessibilityState.DISABLED) {
                add(
                    DarkSheets.SheetOption(
                        id = "enable",
                        title = getString(R.string.setup_access_title),
                        subtitle = getString(R.string.menu_controls_disabled),
                    ),
                )
            } else if (needsReconnect) {
                add(
                    DarkSheets.SheetOption(
                        id = "reconnect",
                        title = getString(R.string.keep_alive_reconnect_title),
                        subtitle = getString(R.string.keep_alive_reconnect_sub, controlsName),
                        badge = getString(R.string.badge_fix_now),
                        badgeColor = UiKit.AMBER,
                        badgeBg = 0x26f59e0b,
                    ),
                )
            }
            add(
                DarkSheets.SheetOption(
                    id = "standby",
                    title = getString(R.string.keep_alive_standby_title),
                    subtitle = getString(R.string.keep_alive_standby_sub),
                    badge = getString(
                        when {
                            standbyActive -> R.string.badge_active
                            standbyOn -> R.string.badge_enabled
                            else -> R.string.badge_recommended
                        },
                    ),
                    badgeColor = if (standbyOn) UiKit.GREEN else UiKit.CYAN,
                    badgeBg = if (standbyOn) 0x2622c55e else 0x2622d3ee,
                ),
            )
            add(
                DarkSheets.SheetOption(
                    id = "battery",
                    title = getString(R.string.keep_alive_battery_title),
                    subtitle = getString(R.string.keep_alive_battery_sub),
                    badge = getString(if (batteryOk) R.string.badge_enabled else R.string.setup_optional),
                    badgeColor = if (batteryOk) UiKit.GREEN else UiKit.AMBER,
                    badgeBg = if (batteryOk) 0x2622c55e else 0x26f59e0b,
                ),
            )
            add(
                DarkSheets.SheetOption(
                    id = "app_info",
                    title = getString(R.string.keep_alive_unused_title),
                    subtitle = getString(if (unusedOff) R.string.keep_alive_unused_ok_sub else R.string.keep_alive_unused_sub),
                    badge = getString(if (unusedOff) R.string.badge_enabled else R.string.setup_optional),
                    badgeColor = if (unusedOff) UiKit.GREEN else UiKit.AMBER,
                    badgeBg = if (unusedOff) 0x2622c55e else 0x26f59e0b,
                ),
            )
            if (isXiaomi) {
                add(
                    DarkSheets.SheetOption(
                        id = "autostart",
                        title = getString(R.string.keep_alive_autostart_title),
                        subtitle = getString(R.string.keep_alive_autostart_sub),
                        badge = "HyperOS",
                        badgeColor = UiKit.CYAN,
                        badgeBg = 0x2622d3ee,
                    ),
                )
                add(
                    DarkSheets.SheetOption(
                        id = "recents_lock",
                        title = getString(R.string.keep_alive_lock_title),
                        subtitle = getString(R.string.keep_alive_lock_sub),
                        badge = getString(R.string.badge_tip),
                        badgeColor = UiKit.CYAN,
                        badgeBg = 0x2622d3ee,
                    ),
                )
            }
            add(
                DarkSheets.SheetOption(
                    id = "advanced",
                    title = getString(R.string.setup_advanced),
                    subtitle = getString(R.string.setup_advanced_hint),
                ),
            )
        }
        val advancedOptions = buildList {
            add(
                DarkSheets.SheetOption(
                    id = "secure_heal",
                    title = getString(R.string.keep_alive_secure_heal_title),
                    subtitle = getString(
                        if (secureHealGranted) R.string.keep_alive_secure_heal_active_sub else R.string.keep_alive_secure_heal_sub,
                    ),
                    badge = getString(if (secureHealGranted) R.string.badge_active else R.string.badge_optional_adb),
                    badgeColor = if (secureHealGranted) UiKit.GREEN else UiKit.CYAN,
                    badgeBg = if (secureHealGranted) 0x2622c55e else 0x2622d3ee,
                ),
            )
            if (shizukuRunning || cfg.shizukuSelfHeal) {
                add(
                    DarkSheets.SheetOption(
                        id = "shizuku",
                        title = getString(R.string.keep_alive_shizuku_title),
                        subtitle = getString(R.string.keep_alive_shizuku_sub),
                        badge = getString(if (shizukuReady && cfg.shizukuSelfHeal) R.string.badge_active else R.string.badge_fix_now),
                        badgeColor = if (shizukuReady && cfg.shizukuSelfHeal) UiKit.GREEN else UiKit.CYAN,
                        badgeBg = if (shizukuReady && cfg.shizukuSelfHeal) 0x2622c55e else 0x2622d3ee,
                    ),
                )
            }
        }

        fun handleOption(chosen: DarkSheets.SheetOption) {
            when (chosen.id) {
                "enable" -> startControlsSetup()
                "advanced" -> DarkSheets.showMenuSheet(
                    this, getString(R.string.setup_advanced), advancedOptions, ::handleOption,
                )
                "reconnect" -> DarkSheets.showAccessibilityDisclosure(this) {
                    runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                }
                "standby" -> {
                    val next = !store.load().alwaysReadyKeepAlive
                    store.setAlwaysReadyKeepAlive(next)
                    KeepAliveService.sync(this)
                    syncRecentsShield()
                    Toast.makeText(
                        this,
                        if (next) "Always-Ready Standby enabled" else "Always-Ready Standby paused",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                "secure_heal" -> {
                    if (SecureSettingsRebinder.hasPermission(this)) {
                        if (needsReconnect) {
                            attemptAutoSelfHeal(startAfter = false)
                        } else {
                            Toast.makeText(this, "Instant Auto-Heal is already active", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        val cmd = SecureSettingsRebinder.adbGrantCommand(packageName)
                        val cm = getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("AirPilot ADB grant", cmd))
                        Toast.makeText(this, "Copied ADB command to clipboard", Toast.LENGTH_LONG).show()
                    }
                }
                "shizuku" -> {
                    if (!ShizukuRebinder.isShizukuRunning()) {
                        Toast.makeText(this, "Start Shizuku first to enable auto-reconnect", Toast.LENGTH_SHORT).show()
                    } else if (!ShizukuRebinder.hasPermission()) {
                        ShizukuRebinder.requestPermission()
                    } else {
                        val enable = !cfg.shizukuSelfHeal || needsReconnect
                        store.setShizukuSelfHeal(enable)
                        if (needsReconnect && enable) {
                            attemptAutoSelfHeal(startAfter = false)
                        } else {
                            Toast.makeText(
                                this,
                                if (enable) "Shizuku auto-reconnect enabled" else "Shizuku auto-reconnect disabled",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
                "battery" -> openBatterySettings()
                "autostart" -> runCatching {
                    startActivity(autostartIntent ?: AccessibilityHealth.buildKeepAliveIntent(this))
                }.onFailure { openAppInfo() }
                "recents_lock", "app_info" -> openAppInfo()
            }
        }
        DarkSheets.showPickerSheet(
            context = this,
            title = getString(R.string.keep_alive_title),
            subtitle = getString(if (needsReconnect) R.string.keep_alive_killed_subtitle else R.string.keep_alive_subtitle),
            options = options,
            searchable = false,
            onSelect = ::handleOption,
        )
    }

    private fun beginLiveSession() {
        val pendingUpdate = updateManager.loadPendingUpdate(AppUpdateManager.installedVersionName(this))
        if (pendingUpdate != null) {
            showMandatoryUpdate(pendingUpdate)
            return
        }
        when (val axState = currentAccessibilityState()) {
            AccessibilityState.CONNECTED -> Unit
            AccessibilityState.RECONNECTING -> {
                pendingStartAfterReconnect = true
                scheduleReconnectRecheckIfNeeded(axState)
                Toast.makeText(this, getString(R.string.home_reconnecting_accessibility), Toast.LENGTH_SHORT).show()
                return
            }
            AccessibilityState.KILLED_BY_SYSTEM -> {
                if (canAutoSelfHeal(store.load())) {
                    attemptAutoSelfHeal(startAfter = true)
                    return
                }
                showAccessibilityRecoverySheet()
                return
            }
            AccessibilityState.DISABLED -> {
                startControlsSetup()
                return
            }
        }
        val cfg: ProviderConfig = store.load()
        val error = cfg.validateForMode(SessionMode.GEMINI_LIVE)
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
            openProviderSettings()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            DarkSheets.showConfirmSheet(
                context = this,
                title = getString(R.string.permission_mic_title),
                message = getString(R.string.permission_mic_disclosure),
                confirmLabel = getString(R.string.permission_continue),
                cancelLabel = getString(R.string.permission_decline),
            ) { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
            return
        }
        startCaptureOrLaunch()
    }

    private fun requestScreenCapture() {
        DarkSheets.showConfirmSheet(
            context = this,
            title = getString(R.string.permission_screen_title),
            message = getString(R.string.permission_screen_disclosure),
            confirmLabel = getString(R.string.permission_continue),
            cancelLabel = getString(R.string.permission_decline),
        ) {
            val mgr = getSystemService(MediaProjectionManager::class.java)
            val captureIntent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                mgr.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                mgr.createScreenCaptureIntent()
            }
            screenCaptureLauncher.launch(captureIntent)
        }
    }

    private fun shortProviderName(type: ProviderType): String = when (type) {
        ProviderType.GEMINI -> "Gemini"
        ProviderType.OPENROUTER -> "OpenRouter"
        ProviderType.GROQ -> "Groq"
        ProviderType.OLLAMA -> "Ollama"
        ProviderType.OPENAI_COMPATIBLE -> "Custom"
    }

    private fun providerColor(type: ProviderType): Int = when (type) {
        ProviderType.GEMINI -> UiKit.CYAN
        ProviderType.OPENROUTER -> 0xffa78bfa.toInt()
        ProviderType.GROQ -> UiKit.AMBER
        ProviderType.OLLAMA -> UiKit.GREEN
        ProviderType.OPENAI_COMPATIBLE -> UiKit.ACCENT
    }
}
