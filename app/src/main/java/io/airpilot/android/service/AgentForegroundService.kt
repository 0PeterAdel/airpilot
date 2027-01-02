// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.service

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import io.airpilot.android.R
import io.airpilot.android.agent.AgentAction
import io.airpilot.android.agent.AgentOrchestrator
import io.airpilot.android.agent.AppLauncher
import io.airpilot.android.agent.AppSkillsRegistry
import io.airpilot.android.agent.CaptureCommands
import io.airpilot.android.agent.InstantCommands
import io.airpilot.android.agent.LiveRequest
import io.airpilot.android.agent.ActionEvidence
import io.airpilot.android.agent.LiveTranscriptFastPath
import io.airpilot.android.agent.PromptBuilder
import io.airpilot.android.capture.AccessibilityScreenCapturer
import io.airpilot.android.capture.AudioStreamer
import io.airpilot.android.capture.FrameCapturer
import io.airpilot.android.capture.ScreenCapturer
import io.airpilot.android.input.GestureDispatcher
import io.airpilot.android.memory.MemoryDatabase
import io.airpilot.android.memory.MemoryEngine
import io.airpilot.android.overlay.OverlayManager
import io.airpilot.android.overlay.VoiceLevels
import io.airpilot.android.providers.GeminiLiveTransport
import io.airpilot.android.providers.NetworkQualityMonitor
import io.airpilot.android.providers.ProviderStore
import io.airpilot.android.providers.SessionMode
import io.airpilot.android.providers.SpeedProfile
import io.airpilot.android.providers.VisionProviderFactory
import io.airpilot.android.scheduler.ScheduledTask
import io.airpilot.android.scheduler.ScheduledTaskDatabase
import io.airpilot.android.scheduler.TaskRunStatus
import io.airpilot.android.ui.MainActivity
import io.airpilot.android.update.AppUpdateManager
import io.airpilot.android.wake.WakeWordService
import io.airpilot.android.widget.AirPilotWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Foreground service managing the full lifecycle of an AirPilot session
 * in either Mode 1 (Gemini Live real-time WebSocket) or Mode 2 (Smart Vision multi-provider).
 */
class AgentForegroundService : Service() {
    companion object {
        const val ACTION_STOP = "io.airpilot.android.ACTION_STOP"
        const val EXTRA_PROJECTION = "projection"
        const val EXTRA_MODE = "mode"
        const val EXTRA_TASK = "task"
        const val EXTRA_STAY_IN_APP = "stay_in_app"
        const val EXTRA_SCHEDULED_TASK_ID = "scheduled_task_id"
        private const val EXTRA_EVENT_TRIGGER = "event_trigger"
        private const val SESSION_MAX_MS = 10 * 60 * 1000L
        private const val SCHEDULED_SESSION_MAX_MS = 2 * 60 * 1000L

        fun scheduledTaskIntent(context: Context, task: ScheduledTask): Intent {
            val cfg = runCatching { ProviderStore(context).load() }.getOrNull()
            val mode = if (cfg != null && cfg.validateForMode(SessionMode.SMART_VISION) == null) {
                SessionMode.SMART_VISION
            } else {
                cfg?.mode ?: SessionMode.SMART_VISION
            }
            return Intent(context, AgentForegroundService::class.java)
                .putExtra(EXTRA_MODE, mode.id)
                .putExtra(EXTRA_TASK, task.prompt)
                .putExtra(EXTRA_SCHEDULED_TASK_ID, task.id)
                .putExtra(EXTRA_STAY_IN_APP, true)
        }

        fun triggerPromptIntent(context: Context, title: String, prompt: String): Intent {
            val cfg = runCatching { ProviderStore(context).load() }.getOrNull()
            val mode = if (cfg != null && cfg.validateForMode(SessionMode.SMART_VISION) == null) {
                SessionMode.SMART_VISION
            } else {
                cfg?.mode ?: SessionMode.SMART_VISION
            }
            return Intent(context, AgentForegroundService::class.java)
                .putExtra(EXTRA_MODE, mode.id)
                .putExtra(EXTRA_TASK, prompt)
                .putExtra(EXTRA_EVENT_TRIGGER, true)
                .putExtra(EXTRA_STAY_IN_APP, true)
        }

        private val _status = MutableStateFlow("Idle")
        val status = _status.asStateFlow()

        @Volatile
        var active: AgentForegroundService? = null
            private set

        /**
         * Returns the latest JPEG frame captured by the active live session without
         * opening a second screen capture pipeline or contending with `takeScreenshot()`.
         */
        fun latestLiveFrameJpeg(maxAgeMs: Long = 3_500L): ByteArray? {
            val frame = active?.capturer?.latestFrame() ?: return null
            val age = System.currentTimeMillis() - frame.timestampMs
            return if (age in 0L..maxAgeMs && frame.jpeg.isNotEmpty()) frame.jpeg else null
        }

        /**
         * Shares the active session's [FrameCapturer] to grab a frame on the single
         * capture channel when Screen AirPilot runs alongside a live session.
         */
        suspend fun captureSharedFrameJpeg(timeoutMs: Long = 1_600L): ByteArray? {
            val cap = active?.capturer ?: return null
            latestLiveFrameJpeg(2_500L)?.let { return it }
            return runCatching { cap.captureFreshFrame(afterMs = 0L, timeoutMs = timeoutMs)?.jpeg }.getOrNull()
        }

        fun hasActiveLiveVoice(): Boolean = active?.liveTransport != null

        /**
         * Routes a Screen AirPilot command directly into the running Gemini Live voice session
         * so AirPilot Live stays the single speaker and executor with zero voice overlap.
         */
        fun dispatchLiveCommand(prompt: String): Boolean {
            val svc = active ?: return false
            val live = svc.liveTransport ?: return false
            val trimmed = prompt.trim()
            if (trimmed.isEmpty()) return false
            val cap = svc.capturer ?: return false
            svc.periodicJob?.cancel()
            svc.liveRequest.reset()
            val ticket = svc.liveRequest.ticket()
            svc.liveScreen.submit(svc.scope) {
                val brain = svc.orchestrator ?: return@submit
                val visible = svc.liveScreen.awaitPanelDismissal {
                    !svc.ax.canControlScreen()
                }
                if (ticket != svc.liveRequest.ticket() || active !== svc) return@submit
                if (!visible) {
                    svc.main.post { svc.overlay?.announce("Command panel still visible. No action taken.") }
                    return@submit
                }
                brain.beginLiveRequest()
                brain.onLiveUserUtterance(trimmed)
                if (svc.executeDirect(brain, trimmed, ticket) != null) return@submit
                val queued = svc.liveScreen.refresh(cap, System.currentTimeMillis()) { frame ->
                    if (frame.isBlankBlack) false else live.sendObservation(frame.jpeg, frame.visualHash)
                }
                live.sendTextContext(if (queued != null) trimmed else "No fresh screen available. Ignore previous images.\n$trimmed")
            }
            return true
        }

        internal fun resolveForegroundServiceTypes(
            hasProjection: Boolean,
            isLiveVoice: Boolean,
            sdkInt: Int,
        ): Int {
            var types = 0
            if (hasProjection) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (isLiveVoice) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (types == 0 && sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            return types
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var ax: ControlAccessibilityService
    private lateinit var screenBounds: Rect

    private var overlay: OverlayManager? = null
    private var activeGestures: GestureDispatcher? = null
    @Volatile
    private var capturer: FrameCapturer? = null
    private var orchestrator: AgentOrchestrator? = null
    private var audioStreamer: AudioStreamer? = null
    @Volatile
    private var liveTransport: GeminiLiveTransport? = null
    private var networkMonitor: NetworkQualityMonitor? = null
    private val liveScreen = LiveScreenSession(captureBudgetMs = 1_350L)
    private val liveRequest = LiveRequest()
    @Volatile private var periodicJob: Job? = null
    @Volatile private var windowFrameJob: Job? = null
    private var framePumpJob: Job? = null
    private var fastPathJob: Job? = null
    private var liveFastPath: LiveTranscriptFastPath? = null
    private var tts: TextToSpeech? = null
    private var receiverRegistered = false
    private var activeScheduledTaskId: String? = null
    private var scheduledStartedAtMs: Long = 0L

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            stopSession("Screen locked")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSession("Stopped")
            return START_NOT_STICKY
        }
        if (active != null) return START_NOT_STICKY

        val pendingUpdate = AppUpdateManager(this)
            .loadPendingUpdate(AppUpdateManager.installedVersionName(this))
        if (pendingUpdate != null) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            stopSelf()
            return START_NOT_STICKY
        }

        val projection = extractProjectionIntent(intent)
        val access = ControlAccessibilityService.instance
        if (access == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val scheduledTaskId = intent?.getStringExtra(EXTRA_SCHEDULED_TASK_ID)?.takeIf { it.isNotBlank() }
        val unattended = scheduledTaskId != null || intent?.getBooleanExtra(EXTRA_EVENT_TRIGGER, false) == true
        val config = ProviderStore(this).load().forSession(unattended)
        val canUseZeroPrompt = config.useZeroPromptCapture && access.canTakeScreenshotNow()
        if (projection == null && !canUseZeroPrompt) {
            stopSelf()
            return START_NOT_STICKY
        }
        val modeId = intent?.getStringExtra(EXTRA_MODE) ?: config.mode.id
        val mode = SessionMode.entries.firstOrNull { it.id == modeId } ?: config.mode
        val task = intent?.getStringExtra(EXTRA_TASK).orEmpty().trim()
        activeScheduledTaskId = scheduledTaskId
        scheduledStartedAtMs = if (scheduledTaskId != null) System.currentTimeMillis() else 0L

        val validationError = config.validateForMode(mode)
        if (validationError != null) {
            Toast.makeText(this, validationError, Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }

        ax = access
        ax.dismissEndAlert()
        WakeWordService.pauseForSession()
        active = this
        AppLauncher.warmCacheAsync(applicationContext)
        _status.value = getString(R.string.connecting)

        val nm = getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(
            NotificationChannel("airpilot_session", getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW),
        )
        val stopPending = PendingIntent.getService(
            this,
            0,
            Intent(this, javaClass).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val note = Notification.Builder(this, "airpilot_session")
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(getString(R.string.session_active))
            .setContentText(getString(R.string.session_tap_stop))
            .setContentIntent(stopPending)
            .setOngoing(true)
            .build()

        val fgTypes = resolveForegroundServiceTypes(
            hasProjection = projection != null,
            isLiveVoice = mode == SessionMode.GEMINI_LIVE,
            sdkInt = Build.VERSION.SDK_INT,
        )
        if (fgTypes != 0) {
            startForeground(1, note, fgTypes)
        } else {
            startForeground(1, note)
        }

        val screenOffFilter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, screenOffFilter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenOffReceiver, screenOffFilter)
        }
        receiverRegistered = true

        try {
            val wm = ax.getSystemService(WindowManager::class.java)!!
            screenBounds = Rect(wm.maximumWindowMetrics.bounds)
            val density = resources.displayMetrics.densityDpi

            val ov = OverlayManager(
                service = ax,
                useAnswerCard = config.useAnswerCard,
                onStopRequested = { main.post { stopSession("Stopped") } },
            ).also { overlay = it }
            val gestures = GestureDispatcher(ax, screenBounds, ov).also { activeGestures = it }
            val memoryEngine = if (config.memoryEnabled) MemoryEngine(MemoryDatabase(this)) else null
            val netMon = NetworkQualityMonitor(this).also {
                it.refreshFromSystem()
                networkMonitor = it
            }
            AirPilotWidget.refresh(this)
            val captureEdge = if (config.speedProfile == SpeedProfile.AUTO) {
                ScreenCapturer.DETAIL_MAX_EDGE
            } else ScreenCapturer.DEFAULT_MAX_EDGE
            val cap: FrameCapturer = if (projection != null) {
                ScreenCapturer(
                    context = this,
                    projectionData = projection,
                    maxEdge = captureEdge,
                    screenWidth = screenBounds.width(),
                    screenHeight = screenBounds.height(),
                    densityDpi = density,
                    onStopped = { main.post { stopSession("Screen sharing stopped") } },
                )
            } else {
                AccessibilityScreenCapturer(
                    maxEdge = captureEdge,
                    service = ax,
                    onNoAccess = {
                        main.post { stopSession("Re-enable AirPilot Controls to allow screen capture") }
                    },
                )
            }.also {
                capturer = it
                val forceLow = config.speedProfile == SpeedProfile.DATA_SAVER ||
                    (config.speedProfile == SpeedProfile.AUTO && netMon.isSlowNetwork())
                it.setLowBandwidth(forceLow)
                // Keep MediaProjection hot (250ms); AccessibilityScreenCapturer enforces its own >=950ms idle poll.
                it.start(minIntervalMs = 250L)
            }

            if (config.speakReplies && mode == SessionMode.SMART_VISION) {
                tts = TextToSpeech(this) { /* ready on callback */ }
            }

            val runtimeCtx = PromptBuilder.RuntimeContext(
                appVersion = AppUpdateManager.installedVersionName(this),
                androidRelease = Build.VERSION.RELEASE.orEmpty().ifBlank { "unknown" },
                sdkInt = Build.VERSION.SDK_INT,
                deviceModel = "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}".trim().ifBlank { "Android device" },
                captureMode = if (projection != null) "MediaProjection" else "Zero-Prompt Accessibility Capture",
                providerName = config.providerType.displayName.substringBefore(" ("),
                modelName = if (mode == SessionMode.GEMINI_LIVE) config.geminiLiveModel else config.visionModel,
                speedProfile = config.speedProfile.label,
                memoryEnabled = config.memoryEnabled,
                confirmationsEnabled = config.confirmationsEnabled,
            )
            val runtimeBlock = PromptBuilder.buildRuntimeContextBlock(runtimeCtx)

            val brain = AgentOrchestrator(
                service = ax,
                screenBounds = screenBounds,
                capturer = cap,
                overlay = ov,
                gestures = gestures,
                config = config,
                onSpeak = { text ->
                    runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "airpilot_reply") }
                },
                onStatus = { statusText ->
                    _status.value = statusText
                    main.post {
                        ov.setPillState(statusText, 0xff22d3ee.toInt())
                        ov.announce(statusText)
                    }
                },
                memory = memoryEngine,
                onPostActionFramePush = { settledAtMs ->
                    netMon.refreshFromSystem()
                    liveTransport?.queueSizeBytes()?.let(netMon::recordQueueBytes)
                    val forceLow = config.speedProfile == SpeedProfile.DATA_SAVER ||
                        (config.speedProfile == SpeedProfile.AUTO && netMon.isSlowNetwork())
                    cap.setLowBandwidth(forceLow)
                    liveScreen.refresh(cap, settledAtMs) { frame ->
                        if (frame.isBlankBlack) false else liveTransport?.sendObservation(frame.jpeg, frame.visualHash) == true
                    }
                },
                networkMonitor = netMon,
                runtimeContextBlock = runtimeBlock,
                onCapture = if (unattended) null else ::handleCapture,
                onScrollSchedule = if (mode == SessionMode.GEMINI_LIVE && !unattended) ::scheduleScroll else null,
            ).also { orchestrator = it }

            val stayInApp = intent?.getBooleanExtra(EXTRA_STAY_IN_APP, false) == true ||
                config.stayInCurrentApp || ActionEvidence.namedDestination(task) != null || InstantCommands.asksForInstructions(task) || InstantCommands.refersToScreen(task) || CaptureCommands.match(task) != null
            val preHomeRev = ax.currentUiRevision()
            if (!stayInApp) {
                ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            }
            val maxMs = if (scheduledTaskId != null) SCHEDULED_SESSION_MAX_MS else SESSION_MAX_MS
            main.postDelayed({ stopSession(getString(R.string.pill_timeout), timedOut = true) }, maxMs)

            if (mode == SessionMode.GEMINI_LIVE) {
                startGeminiLive(config, brain, cap, ov, memoryEngine, runtimeBlock)
            } else {
                startSmartVision(config, task, brain, ov, waitForHome = !stayInApp, preHomeRev = preHomeRev)
            }
        } catch (e: Exception) {
            Log.e("AirPilot", "Failed to start session", e)
            stopSession("Startup failed: ${e.message ?: e.javaClass.simpleName}")
        }

        return START_NOT_STICKY
    }

    private fun startSmartVision(
        config: io.airpilot.android.providers.ProviderConfig,
        task: String,
        brain: AgentOrchestrator,
        ov: OverlayManager,
        waitForHome: Boolean,
        preHomeRev: Long,
    ) {
        if (task.isBlank()) {
            stopSession("Enter or speak a task first")
            return
        }
        ov.connected(voice = false)
        ov.targetChanged(true)
        ov.setCursorBusy(true)
        ov.setPillState(getString(R.string.working), 0xff3b82f6.toInt())
        _status.value = getString(R.string.working)

        val pulseJob = scope.launch {
            var phase = 0f
            while (isActive) {
                VoiceLevels.pulse(0.42f, phase)
                phase += 0.35f
                delay(70L)
            }
        }

        scope.launch {
            if (waitForHome) {
                ax.awaitUiSettle(
                    sinceRevision = preHomeRev,
                    expectPackageChangeFrom = packageName,
                    minSettleMs = 80L,
                    maxWaitMs = 450L,
                )
            }
            val provider = VisionProviderFactory.createResilient(
                config = config,
                onLatencySample = { ms -> networkMonitor?.recordRtt(ms) },
            ) { from, to, reason ->
                val label = if (reason == "slow primary") "Turbo switch → ${to.substringAfter(':')}" else "Switching to ${to.substringAfter(':')}"
                main.post { ov.setPillState(label, 0xfff59e0b.toInt()) }
                Log.i("AirPilot", "Fallback from $from to $to ($reason)")
            }
            val thinking = VisionProviderFactory.createThinking(config)
            val result = try {
                brain.runSmartVisionTask(task, provider, thinking)
            } finally {
                main.post { ov.setCursorBusy(false) }
            }
            pulseJob.cancel()
            VoiceLevels.reset()
            main.post { stopSession(result, timedOut = false) }
        }
    }

    private fun startGeminiLive(
        config: io.airpilot.android.providers.ProviderConfig,
        brain: AgentOrchestrator,
        cap: FrameCapturer,
        ov: OverlayManager,
        memory: MemoryEngine?,
        runtimeBlock: String = "",
    ) {
        val memBlock = buildString {
            if (runtimeBlock.isNotBlank()) appendLine(runtimeBlock)
            val oem = AppSkillsRegistry.oemHint(Build.MANUFACTURER)
            if (oem.isNotBlank()) {
                if (isNotEmpty()) appendLine()
                appendLine(oem)
            }
            val recalled = memory?.recall(task = "", activeApp = null)?.toFencedBlock().orEmpty()
            if (recalled.isNotBlank()) {
                if (isNotEmpty()) appendLine()
                append(recalled)
            }
        }
        val initialLowNet = networkMonitor?.isSlowNetwork() == true
        val liveMediaRes = if (config.speedProfile == SpeedProfile.AUTO && !initialLowNet) {
            "MEDIA_RESOLUTION_MEDIUM"
        } else {
            "MEDIA_RESOLUTION_LOW"
        }
        val fastPath = LiveTranscriptFastPath().also { liveFastPath = it }
        val transport = GeminiLiveTransport(
            model = config.geminiLiveModel,
            apiKey = config.effectiveGeminiLiveKey(),
            memoryBlock = memBlock,
            mediaResolution = liveMediaRes,
            networkMonitor = networkMonitor,
            callbacks = object : GeminiLiveTransport.Callbacks {
                override fun onReady() {
                    main.post {
                        ov.connected(voice = true)
                        ov.targetChanged(true)
                        ov.setPillState(getString(R.string.listening), 0xff22d3ee.toInt())
                        _status.value = getString(R.string.listening)
                    }
                    val audioManager = getSystemService(AudioManager::class.java)
                    audioStreamer = AudioStreamer(scope, audioManager) { pcm ->
                        VoiceLevels.pushPcm16(pcm, AudioStreamer.IN_SAMPLE_RATE)
                        liveTransport?.sendAudioChunk(pcm)
                    }.also { it.start() }

                    if (ax.canControlScreen()) {
                        val connectedAt = System.currentTimeMillis()
                        liveScreen.submit(scope) { changed ->
                            if (!changed && ax.canControlScreen()) {
                                liveScreen.refresh(cap, connectedAt, observationOnly = true) { frame ->
                                    if (frame.isBlankBlack) false else liveTransport?.sendObservation(frame.jpeg, frame.visualHash) == true
                                }
                            }
                        }
                    }

                    framePumpJob = scope.launch {
                        var refreshNetworkAt = 0L
                        while (isActive) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now >= refreshNetworkAt) networkMonitor?.let { nm ->
                                refreshNetworkAt = now + 1000L
                                nm.refreshFromSystem()
                                liveTransport?.queueSizeBytes()?.let(nm::recordQueueBytes)
                                val forceLow = config.speedProfile == SpeedProfile.DATA_SAVER ||
                                    (config.speedProfile == SpeedProfile.AUTO && nm.isSlowNetwork())
                                cap.setLowBandwidth(forceLow)
                            }
                            val suppressIdle = config.speedProfile == SpeedProfile.DATA_SAVER ||
                                networkMonitor?.isSlowNetwork() == true
                            if (!suppressIdle && ax.canControlScreen()) {
                                liveScreen.sendIdle(cap) { frame ->
                                    if (!frame.isBlankBlack) {
                                        liveTransport?.sendScreenFrame(
                                            jpeg = frame.jpeg,
                                            visualHash = frame.visualHash,
                                            uiFingerprint = brain.latestUiFingerprint(),
                                        )
                                    }
                                }
                            }
                            // Sample the latest video buffer more often than we transmit. The transport still
                            // enforces the idle FPS limit, skips unchanged views and prioritizes microphone audio.
                            delay(if (suppressIdle) 1000L else 250L)
                        }
                    }
                }

                override fun onAudioOut(pcm24k: ByteArray) {
                    VoiceLevels.pushPcm16(pcm24k, AudioStreamer.OUT_SAMPLE_RATE)
                    audioStreamer?.playPcm24k(pcm24k)
                }

                override fun onTranscript(text: String) {
                    main.post { ov.announce(text) }
                }

                private var awaitingSpeech = true

                override fun onUserTranscript(text: String, isFinal: Boolean) {
                    // Refresh once per spoken request, including Data Saver where idle video is off.
                    // Never run capture on the audio or websocket callback thread.
                    if (awaitingSpeech && text.isNotBlank()) {
                        periodicJob?.cancel()
                        liveRequest.reset()
                        fastPath.reset()
                        awaitingSpeech = false
                        val started = System.currentTimeMillis()
                        liveScreen.submit(scope) { changed ->
                            brain.beginLiveRequest()
                            if (!changed && ax.canControlScreen()) {
                                liveScreen.refresh(cap, started, observationOnly = true) { frame ->
                                    if (frame.isBlankBlack) false else liveTransport?.sendObservation(frame.jpeg, frame.visualHash) == true
                                }
                            }
                        }
                    }
                    if (isFinal) awaitingSpeech = true
                    val utterance = fastPath.appendChunk(text, isFinal)
                    if (utterance.isBlank()) return
                    fastPathJob?.cancel()
                    if (isFinal) {
                        val ticket = liveRequest.ticket()
                        liveScreen.submit(scope) {
                            if (ticket != liveRequest.ticket()) return@submit
                            brain.onLiveUserUtterance(utterance)
                            when {
                                CaptureCommands.match(utterance) != null -> executeDirect(brain, utterance, ticket)
                                ActionEvidence.namedDestination(utterance) != null -> liveRequest.remember(ticket, utterance)
                                else -> fastPath.tryMatchCandidate(utterance, isFinal = true)?.let { runInstant(it) }
                            }
                        }
                        return
                    }
                    val ticket = liveRequest.ticket()
                    fastPathJob = scope.launch {
                        delay(LiveTranscriptFastPath.DEBOUNCE_MS)
                        val debounce = coroutineContext[Job]
                        liveScreen.submit(scope) { changed ->
                            if (changed || debounce?.isCancelled == true || ticket != liveRequest.ticket()) return@submit
                            val action = fastPath.tryMatchCandidate(utterance, isFinal = false) ?: return@submit
                            brain.onLiveUserUtterance(utterance)
                            runInstant(action)
                        }
                    }
                }

                private suspend fun runInstant(action: AgentAction) {
                    main.post {
                        ov.setCursorBusy(true)
                        ov.setPillState("⚡ Instant…", 0xff22c55e.toInt())
                    }
                    try {
                        brain.executeFastPathAction(action)
                    } finally {
                        main.post {
                            if (active === this@AgentForegroundService) {
                                ov.setCursorBusy(false)
                                ov.setPillState(getString(R.string.listening), 0xff22d3ee.toInt())
                            }
                        }
                    }
                }

                override fun onTurnEnd() {
                    val ticket = liveRequest.ticket()
                    liveScreen.submit(scope) {
                        val text = liveRequest.takeFallback(ticket) ?: return@submit
                        executeDirect(brain, text, ticket)
                    }
                }

                override fun onInterrupted() {
                    periodicJob?.cancel()
                    awaitingSpeech = true
                    fastPathJob?.cancel()
                    fastPath.reset()
                    liveRequest.reset()
                    brain.discardLiveTask()
                    audioStreamer?.flushPlayback()
                    VoiceLevels.reset()
                    main.post { ov.setCursorBusy(false) }
                }

                override fun onToolCall(callId: String, name: String, args: JSONObject) {
                    fastPathJob?.cancel()
                    val pending = fastPath.takePendingUtterance()
                    val ticket = liveRequest.ticket()
                    main.post {
                        ov.setCursorBusy(true)
                        ov.setPillState("Acting…", 0xff22c55e.toInt())
                    }
                    liveScreen.submit(scope) {
                        try {
                            if (ticket != liveRequest.ticket()) {
                                liveTransport?.sendToolResponse(callId, name, JSONObject().put("ok", false).put("detail", "Interrupted"))
                                return@submit
                            }
                            if (pending.isNotBlank()) {
                                brain.onLiveUserUtterance(pending)
                                liveRequest.remember(ticket, pending)
                            }
                            val response = liveRequest.onTool(ticket, name) ?: brain.executeLiveToolCall(name, args)
                            liveTransport?.sendToolResponse(callId, name, response)
                        } finally {
                            main.post {
                                if (active === this@AgentForegroundService) {
                                    ov.setCursorBusy(false)
                                    ov.setPillState(getString(R.string.listening), 0xff22d3ee.toInt())
                                }
                            }
                        }
                    }
                }

                override fun onError(message: String) {
                    main.post { stopSession(message) }
                }

                override fun onClosed() {
                    main.post { stopSession("Live session ended") }
                }
            },
        )
        liveTransport = transport
        transport.connect()
    }

    fun onWindowStateChanged() {
        if (active !== this) return
        val hasTarget = runCatching { ax.canControlScreen() }.getOrDefault(false)
        main.post { overlay?.targetChanged(hasTarget) }
        val cap = capturer
        val live = liveTransport
        if (hasTarget && live != null && cap != null) {
            windowFrameJob?.cancel()
            windowFrameJob = scope.launch {
                delay(220L)
                if (active !== this@AgentForegroundService || liveTransport !== live || !ax.canControlScreen()) {
                    return@launch
                }
                val settledAt = System.currentTimeMillis()
                liveScreen.submit(scope) { changed ->
                    if (!changed && active === this@AgentForegroundService && liveTransport === live && ax.canControlScreen()) {
                        liveScreen.refresh(cap, settledAt, observationOnly = true) { frame ->
                            if (frame.isBlankBlack) false else live.sendObservation(frame.jpeg, frame.visualHash)
                        }
                    }
                }
            }
        }
    }

    // Voice, typed requests and early model tools share this serialized, once-per-request route.
    private suspend fun executeDirect(
        brain: AgentOrchestrator,
        text: String,
        ticket: Long,
    ): JSONObject? {
        if (text.isBlank() || active !== this || liveRequest.ticket() != ticket) return null
        val capture = CaptureCommands.match(text)
        val label = if (capture == null) brain.visibleDestination(text) else null
        if (capture == null && label == null) return null
        val result = if (capture != null) {
            brain.executeLiveToolCall(capture, JSONObject())
        } else {
            brain.executeLiveToolCall("find_and_tap", JSONObject().put("label", label))
        }
        if (capture != null) liveRequest.cacheCapture(ticket, result)
        if (capture != null) main.post {
            if (active === this && ticket == liveRequest.ticket()) overlay?.announce(result.optString("detail"))
        }
        return result
    }

    private suspend fun handleCapture(kind: String): Pair<Boolean, String> {
        if (active !== this) return false to "Session ended."
        periodicJob?.cancel()
        return when (kind) {
            CaptureCommands.SCREENSHOT -> saveScreenshot()
            CaptureCommands.START -> if (liveTransport == null) {
                false to "Recording requires an active Live session."
            } else if (capturer is ScreenCapturer) {
                false to "Android screen projection is already in use for Live. No recording started."
            } else ScreenRecorderService.request(ax)
            CaptureCommands.STOP -> ScreenRecorderService.finishRecording()
            else -> false to "Unknown capture request."
        }
    }

    private suspend fun saveScreenshot(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val camera = capturer ?: return@withContext false to "No active screen capture."
        val initialState = ax.currentControlState()
        if (initialState is ControlAccessibilityService.ScreenControlState.Blocked) {
            return@withContext false to "No accessible app."
        }
        val initialTarget = (initialState as? ControlAccessibilityService.ScreenControlState.Accessible)?.target
        val now = System.currentTimeMillis()
        val bytes = if (camera is AccessibilityScreenCapturer) camera.takePhoto() else {
            camera.captureFreshFrame(now, 1_400L)?.takeIf { it.timestampMs >= now }?.jpeg
        }
        val afterState = ax.currentControlState()
        val stillValid = when {
            afterState is ControlAccessibilityService.ScreenControlState.Blocked -> false
            initialTarget != null -> (afterState as? ControlAccessibilityService.ScreenControlState.Accessible)?.target == initialTarget
            else -> true
        }
        if (bytes == null || bytes.isEmpty() || active !== this@AgentForegroundService || !stillValid) {
            return@withContext false to "No fresh image for this window. Nothing saved."
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "AirPilot-$now.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AirPilot")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = contentResolver
        val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
            ?: return@withContext false to "Cannot create a screenshot in Pictures."
        val published = runCatching {
            checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null) == 1
        }.getOrDefault(false)
        if (!published) runCatching { resolver.delete(uri, null, null) }
        if (published) true to "Screenshot saved in Pictures/AirPilot." else false to "Screenshot was not saved."
    }

    private fun scheduleScroll(move: AgentAction.Swipe?) {
        periodicJob?.cancel()
        if (move == null) return
        val initialState = ax.currentControlState()
        if (initialState is ControlAccessibilityService.ScreenControlState.Blocked) return
        val initialTarget = (initialState as? ControlAccessibilityService.ScreenControlState.Accessible)?.target
        val brain = orchestrator ?: return
        periodicJob = scope.launch {
            val owner = coroutineContext[Job] ?: return@launch
            repeat(move.count - 1) {
                delay(move.intervalSeconds * 1000L)
                val moved = kotlinx.coroutines.CompletableDeferred<Boolean>()
                liveScreen.submit(scope) { changed ->
                    val currentState = ax.currentControlState()
                    val sameSurface = when {
                        currentState is ControlAccessibilityService.ScreenControlState.Blocked -> false
                        initialTarget != null -> (currentState as? ControlAccessibilityService.ScreenControlState.Accessible)?.target == initialTarget
                        else -> currentState is ControlAccessibilityService.ScreenControlState.VisualOnly
                    }
                    val allowed = owner.isActive && !changed && active === this@AgentForegroundService &&
                        sameSurface && !brain.isCancelled()
                    moved.complete(allowed && brain.periodicStep(move))
                }
                if (!moved.await()) return@launch
            }
        }
    }

    fun onHumanTouchTakeover(fromTouchEvent: Boolean = true) {
        if (active !== this) return
        if (fromTouchEvent && activeGestures?.isDispatchingOrRecent() == true) return
        // Immediately stop assistant audio playback and politely yield the cursor when the user touches the screen.
        audioStreamer?.flushPlayback()
        periodicJob?.cancel()
        main.post { overlay?.returnCursorToDock() }
        if (liveTransport == null) {
            orchestrator?.cancel()
            main.post { overlay?.announce("Paused: human touch detected") }
        }
    }

    fun stopSession(reason: String? = null, timedOut: Boolean = false) {
        if (active !== this) return
        active = null
        ScreenRecorderService.endSession()
        activeGestures = null
        main.removeCallbacksAndMessages(null)
        periodicJob?.cancel()
        windowFrameJob?.cancel()
        windowFrameJob = null
        framePumpJob?.cancel()
        fastPathJob?.cancel()
        liveFastPath?.reset()
        runCatching { orchestrator?.flushLiveMemory() }
        orchestrator?.cancel()
        liveTransport?.close()
        audioStreamer?.close()
        capturer?.close()
        runCatching { tts?.stop(); tts?.shutdown() }
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            receiverRegistered = false
        }
        ax.clearBinding()
        val shownPill = if (reason != null && timedOut) overlay?.showEndPill(reason) == true else false
        if (!shownPill) overlay?.close()
        overlay = null
        VoiceLevels.reset()
        AirPilotWidget.markSessionCompleted(this)
        AirPilotWidget.refresh(this)
        _status.value = reason ?: "Idle"
        if (reason != null && !shownPill) {
            Toast.makeText(this, reason, Toast.LENGTH_SHORT).show()
        }
        val finishedScheduledId = activeScheduledTaskId
        val startedAt = scheduledStartedAtMs
        activeScheduledTaskId = null
        scheduledStartedAtMs = 0L
        if (finishedScheduledId != null) {
            val summary = reason ?: "Completed"
            val failed = timedOut ||
                summary.startsWith("Provider error", ignoreCase = true) ||
                summary.startsWith("Startup failed", ignoreCase = true) ||
                summary.startsWith("Stopped", ignoreCase = true) ||
                summary.startsWith("Screen locked", ignoreCase = true) ||
                summary.startsWith("Reached max steps", ignoreCase = true) ||
                summary.startsWith("Re-enable", ignoreCase = true)
            val status = if (failed) TaskRunStatus.FAILED else TaskRunStatus.SUCCESS
            runCatching {
                ScheduledTaskDatabase(applicationContext).markRunResult(
                    taskId = finishedScheduledId,
                    status = status,
                    summary = summary,
                    startedAt = if (startedAt > 0L) startedAt else System.currentTimeMillis(),
                    finishedAt = System.currentTimeMillis(),
                )
            }
        }
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        WakeWordService.onAgentSessionEnded(applicationContext)
        stopSelf()
    }

    override fun onDestroy() {
        stopSession()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun extractProjectionIntent(intent: Intent?): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_PROJECTION, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_PROJECTION)
        }
}
