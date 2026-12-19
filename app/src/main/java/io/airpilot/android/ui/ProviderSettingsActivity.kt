package io.airpilot.android.ui

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.airpilot.android.R
import io.airpilot.android.providers.ModelCatalog
import io.airpilot.android.providers.OpenRouterOAuth
import io.airpilot.android.providers.ProviderConfig
import io.airpilot.android.providers.ProviderStore
import io.airpilot.android.providers.ProviderType
import io.airpilot.android.providers.SmartModelSelector
import io.airpilot.android.providers.VisionProviderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Frictionless AI Provider setup:
 * - Selectable provider chips (OpenRouter OAuth, Gemini Free Tier, Groq, Local Ollama, Custom)
 * - 1-tap "Sign in with OpenRouter" (official PKCE S256 loopback flow)
 * - Auto-fetches live models as soon as a key is pasted or OAuth finishes
 * - Smartly auto-selects fast Vision, Thinking, and Live Voice models (with 1-tap override)
 */
class ProviderSettingsActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ONBOARDING = "onboarding"
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var store: ProviderStore
    private lateinit var currentConfig: ProviderConfig
    private var selectedType: ProviderType = ProviderType.GEMINI
    private var isOnboarding = false

    private val oauth = OpenRouterOAuth()
    private var activeOAuth: OpenRouterOAuth.Session? = null
    private var fetchDebounceJob: Job? = null
    private var suppressWatcher = false

    private val chipViews = mutableMapOf<ProviderType, TextView>()
    private lateinit var providerHint: TextView
    private lateinit var oauthBtn: Button
    private lateinit var getKeyBtn: Button
    private lateinit var pasteBtn: Button
    private lateinit var baseUrlContainer: LinearLayout
    private lateinit var baseUrlInput: EditText
    private lateinit var apiKeyContainer: LinearLayout
    private lateinit var apiKeyInput: EditText
    private lateinit var autoStatus: TextView
    private lateinit var summaryCard: LinearLayout
    private lateinit var summaryText: TextView
    private lateinit var overrideToggle: TextView
    private lateinit var overrideSection: LinearLayout
    private lateinit var visionModelSpinner: Spinner
    private lateinit var visionModelInput: EditText
    private lateinit var thinkingModelInput: EditText
    private lateinit var liveModelSpinner: Spinner
    private lateinit var liveModelInput: EditText
    private lateinit var geminiLiveKeyInput: EditText
    private lateinit var liveCard: LinearLayout
    private lateinit var confirmSwitch: Switch
    private lateinit var speakSwitch: Switch
    private lateinit var memorySwitch: Switch
    private lateinit var maxStepsInput: EditText
    private lateinit var testStatus: TextView

    private var fetchedVisionModels: List<ModelCatalog.ModelItem> = emptyList()
    private var fetchedLiveModels: List<ModelCatalog.ModelItem> = emptyList()
    private var autoFallbacks: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isOnboarding = intent.getBooleanExtra(EXTRA_ONBOARDING, false)
        store = ProviderStore(this)
        currentConfig = store.load()
        selectedType = currentConfig.providerType
        autoFallbacks = currentConfig.fallbackModels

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
            setPadding(0, 0, 0, UiKit.dp(this@ProviderSettingsActivity, 14))
        }
        header.addView(UiKit.backButton(this) { finish() }, LinearLayout.LayoutParams(UiKit.dp(this, 42), UiKit.dp(this, 42)))
        header.addView(
            UiKit.pageTitle(this, getString(if (isOnboarding) R.string.setup_provider_title else R.string.settings_title)).apply {
                textSize = 22f
                setPadding(UiKit.dp(this@ProviderSettingsActivity, 12), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        content.addView(header)

        // Provider chips row
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiKit.dp(this@ProviderSettingsActivity, 14))
        }
        ProviderType.entries.forEach { type ->
            val short = when (type) {
                ProviderType.OPENROUTER -> "OpenRouter"
                ProviderType.GEMINI -> "Gemini"
                ProviderType.GROQ -> "Groq"
                ProviderType.OLLAMA -> "Ollama"
                ProviderType.OPENAI_COMPATIBLE -> "Custom"
            }
            val chip = TextView(this).apply {
                text = short
                textSize = 13.5f
                setPadding(UiKit.dp(this@ProviderSettingsActivity, 16), UiKit.dp(this@ProviderSettingsActivity, 9), UiKit.dp(this@ProviderSettingsActivity, 16), UiKit.dp(this@ProviderSettingsActivity, 9))
                setOnClickListener { selectProvider(type) }
            }
            chipViews[type] = chip
            chipRow.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = UiKit.dp(this@ProviderSettingsActivity, 8)
            })
        }
        chipScroll.addView(chipRow)
        content.addView(chipScroll)

        // Connect card
        val connectCard = UiKit.card(this)
        providerHint = UiKit.caption(this, "")
        connectCard.addView(providerHint)

        // 1-Tap OpenRouter OAuth button
        oauthBtn = UiKit.pillButton(this, "Sign in with OpenRouter", primary = true).apply {
            setOnClickListener { startOpenRouterOAuth() }
        }
        connectCard.addView(oauthBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = UiKit.dp(this@ProviderSettingsActivity, 12)
        })

        // Key helper row
        val helperRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 10), 0, 0)
        }
        getKeyBtn = UiKit.pillButton(this, "Get free key", primary = false).apply {
            setOnClickListener { openKeyPortal() }
        }
        pasteBtn = UiKit.pillButton(this, "Paste key", primary = false).apply {
            setOnClickListener { pasteKeyFromClipboard() }
        }
        helperRow.addView(getKeyBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginEnd = UiKit.dp(this@ProviderSettingsActivity, 8)
        })
        helperRow.addView(pasteBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        connectCard.addView(helperRow)

        // Base URL (shown prominently for Ollama/Custom)
        baseUrlContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 10), 0, 0)
        }
        baseUrlContainer.addView(UiKit.caption(this, "Server URL"))
        baseUrlInput = UiKit.field(this, "http://192.168.1.100:11434/v1").apply {
            setText(currentConfig.baseUrl)
        }
        baseUrlContainer.addView(baseUrlInput)
        connectCard.addView(baseUrlContainer)

        // API key input
        apiKeyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 8), 0, 0)
        }
        apiKeyContainer.addView(UiKit.caption(this, "API key (encrypted with AndroidKeyStore)"))
        apiKeyInput = UiKit.field(this, "Paste API key — models load automatically", password = true).apply {
            setText(currentConfig.apiKey)
        }
        apiKeyContainer.addView(apiKeyInput)
        connectCard.addView(apiKeyContainer)

        autoStatus = UiKit.caption(this, "").apply {
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 2), 0, UiKit.dp(this@ProviderSettingsActivity, 4))
        }
        connectCard.addView(autoStatus)
        content.addView(connectCard)

        // Smart Auto-Selected Summary Card
        summaryCard = UiKit.card(this)
        summaryCard.addView(UiKit.sectionTitle(this, "Selected models"))
        summaryText = UiKit.caption(this, "")
        summaryCard.addView(summaryText)

        overrideToggle = TextView(this).apply {
            text = "Change models"
            setTextColor(UiKit.CYAN)
            textSize = 13.5f
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 10), 0, UiKit.dp(this@ProviderSettingsActivity, 4))
            setOnClickListener {
                val show = overrideSection.visibility != View.VISIBLE
                overrideSection.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "Hide model options" else "Change models"
            }
        }
        summaryCard.addView(overrideToggle)

        overrideSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 6), 0, 0)
        }

        val refreshBtn = UiKit.pillButton(this, "Refresh live model list", primary = false).apply {
            setOnClickListener { fetchModelsNow(autoPick = true) }
        }
        overrideSection.addView(refreshBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = UiKit.dp(this@ProviderSettingsActivity, 10)
        })

        overrideSection.addView(UiKit.caption(this, "Fast Vision model"))
        visionModelSpinner = Spinner(this).apply {
            visibility = View.GONE
            background = UiKit.roundedBg(this@ProviderSettingsActivity, UiKit.SURFACE_ALT, 10)
        }
        overrideSection.addView(visionModelSpinner, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = UiKit.dp(this@ProviderSettingsActivity, 4)
            bottomMargin = UiKit.dp(this@ProviderSettingsActivity, 6)
        })
        visionModelInput = UiKit.field(this, "e.g. gemini-3.5-flash-lite").apply {
            setText(currentConfig.visionModel)
        }
        overrideSection.addView(visionModelInput)

        overrideSection.addView(UiKit.caption(this, "Deep Thinking fallback (optional)"))
        thinkingModelInput = UiKit.field(this, "Auto-picked for multi-step recovery").apply {
            setText(currentConfig.thinkingModel)
        }
        overrideSection.addView(thinkingModelInput)

        overrideSection.addView(UiKit.caption(this, "Base URL (advanced)"))
        val advUrlBtn = TextView(this).apply {
            text = "Edit endpoint URL"
            setTextColor(UiKit.MUTED)
            textSize = 12.5f
            setOnClickListener {
                baseUrlContainer.visibility = View.VISIBLE
            }
        }
        overrideSection.addView(advUrlBtn)

        summaryCard.addView(overrideSection)

        testStatus = UiKit.caption(this, "").apply {
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 8), 0, UiKit.dp(this@ProviderSettingsActivity, 8))
        }
        summaryCard.addView(testStatus)

        val testBtn = UiKit.pillButton(this, "Verify connection", primary = false).apply {
            setOnClickListener { runConnectionTest() }
        }
        summaryCard.addView(testBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(summaryCard)

        // Gemini Live Card (optional separate live key/model)
        liveCard = UiKit.card(this)
        liveCard.addView(UiKit.sectionTitle(this, "Gemini Live Voice"))
        liveCard.addView(UiKit.caption(this, "Real-time voice + screen WebSocket. Shares your Gemini key automatically."))

        liveModelSpinner = Spinner(this).apply {
            visibility = View.GONE
            background = UiKit.roundedBg(this@ProviderSettingsActivity, UiKit.SURFACE_ALT, 10)
        }
        liveCard.addView(liveModelSpinner, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = UiKit.dp(this@ProviderSettingsActivity, 6)
            bottomMargin = UiKit.dp(this@ProviderSettingsActivity, 6)
        })
        liveModelInput = UiKit.field(this, ProviderConfig.DEFAULT_GEMINI_LIVE_MODEL).apply {
            setText(currentConfig.geminiLiveModel)
        }
        liveCard.addView(liveModelInput)

        liveCard.addView(UiKit.caption(this, "Gemini Live API key (optional if Gemini is active above)"))
        geminiLiveKeyInput = UiKit.field(this, "Free key from aistudio.google.com/apikey", password = true).apply {
            setText(currentConfig.geminiApiKey)
        }
        liveCard.addView(geminiLiveKeyInput)
        content.addView(liveCard)

        // Safety & Behavior (hidden during brief onboarding to stay clean)
        if (!isOnboarding) {
            val safetyCard = UiKit.card(this)
            safetyCard.addView(UiKit.sectionTitle(this, "Safety & Behavior"))
            confirmSwitch = Switch(this).apply {
                text = "Ask before Send / Delete / Pay / Submit"
                setTextColor(UiKit.TEXT)
                isChecked = currentConfig.confirmationsEnabled
                setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 6), 0, UiKit.dp(this@ProviderSettingsActivity, 6))
            }
            speakSwitch = Switch(this).apply {
                text = "Speak replies aloud (Android TTS)"
                setTextColor(UiKit.TEXT)
                isChecked = currentConfig.speakReplies
                setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 6), 0, UiKit.dp(this@ProviderSettingsActivity, 6))
            }
            memorySwitch = Switch(this).apply {
                text = "Enable on-device memory & learning"
                setTextColor(UiKit.TEXT)
                isChecked = currentConfig.memoryEnabled
                setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 6), 0, UiKit.dp(this@ProviderSettingsActivity, 8))
            }
            safetyCard.addView(confirmSwitch)
            safetyCard.addView(speakSwitch)
            safetyCard.addView(memorySwitch)

            safetyCard.addView(UiKit.caption(this, "Max steps per Smart Vision task (3..40)"))
            maxStepsInput = UiKit.field(this, "15").apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(currentConfig.maxSteps.toString())
            }
            safetyCard.addView(maxStepsInput)
            content.addView(safetyCard)
        } else {
            confirmSwitch = Switch(this).apply { isChecked = currentConfig.confirmationsEnabled }
            speakSwitch = Switch(this).apply { isChecked = currentConfig.speakReplies }
            memorySwitch = Switch(this).apply { isChecked = currentConfig.memoryEnabled }
            maxStepsInput = EditText(this).apply { setText(currentConfig.maxSteps.toString()) }
        }

        // Save CTA
        val saveBtn = UiKit.pillButton(this, if (isOnboarding) "Save & continue" else "Save settings", primary = true).apply {
            setOnClickListener { saveAndExit() }
        }
        content.addView(saveBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = UiKit.dp(this@ProviderSettingsActivity, 6)
        })

        // Wire spinners
        visionModelSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            var ignoreFirst = true
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (ignoreFirst) { ignoreFirst = false; return }
                fetchedVisionModels.getOrNull(position)?.let {
                    visionModelInput.setText(it.id)
                    updateSummary()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        liveModelSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            var ignoreFirst = true
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (ignoreFirst) { ignoreFirst = false; return }
                fetchedLiveModels.getOrNull(position)?.let {
                    liveModelInput.setText(it.id)
                    updateSummary()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        // Auto-fetch live models whenever a key is entered or pasted
        apiKeyInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher) return
                val key = s?.toString()?.trim().orEmpty()
                if (key.length >= 16) scheduleAutoFetch()
            }
        })

        setContentView(scroll)
        applyProviderUi(selectedType, loadSavedValues = false)
        updateSummary()
        if (currentConfig.effectiveVisionKey().isNotBlank() || !selectedType.requiresApiKey) {
            // Silently refresh live model options for an already-configured provider.
            fetchModelsNow(autoPick = false)
        }
    }

    private fun selectProvider(type: ProviderType) {
        if (selectedType == type) return
        selectedType = type
        applyProviderUi(type, loadSavedValues = true)
        updateSummary()
    }

    private fun applyProviderUi(type: ProviderType, loadSavedValues: Boolean) {
        chipViews.forEach { (t, view) ->
            val active = t == type
            view.setTextColor(if (active) UiKit.CTA_INK else UiKit.MUTED)
            view.background = UiKit.roundedBg(
                this,
                if (active) UiKit.CTA_FILL else UiKit.SURFACE,
                999,
                if (active) 0 else UiKit.BORDER,
            )
        }
        providerHint.text = type.keyHint
        oauthBtn.visibility = if (type == ProviderType.OPENROUTER) View.VISIBLE else View.GONE
        getKeyBtn.visibility = if (type.requiresApiKey) View.VISIBLE else View.GONE
        pasteBtn.visibility = if (type.requiresApiKey) View.VISIBLE else View.GONE
        apiKeyContainer.visibility = if (type == ProviderType.OLLAMA) View.GONE else View.VISIBLE
        baseUrlContainer.visibility = if (type == ProviderType.OLLAMA || type == ProviderType.OPENAI_COMPATIBLE) View.VISIBLE else View.GONE

        if (loadSavedValues) {
            suppressWatcher = true
            baseUrlInput.setText(store.loadBaseUrlFor(type))
            visionModelInput.setText(store.loadModelFor(type))
            thinkingModelInput.setText(store.loadThinkingModelFor(type))
            autoFallbacks = store.loadFallbacksFor(type)
            apiKeyInput.setText(store.loadKeyFor(type))
            suppressWatcher = false
            visionModelSpinner.visibility = View.GONE
            testStatus.text = ""
            autoStatus.text = ""
            if (store.loadKeyFor(type).isNotBlank() || !type.requiresApiKey) {
                fetchModelsNow(autoPick = false)
            }
        }
    }

    private fun scheduleAutoFetch() {
        fetchDebounceJob?.cancel()
        fetchDebounceJob = uiScope.launch {
            delay(550L)
            fetchModelsNow(autoPick = true)
        }
    }

    private fun startOpenRouterOAuth() {
        activeOAuth?.let { oauth.cancel(it) }
        val session = runCatching { oauth.begin() }.getOrElse { err ->
            Toast.makeText(this, "Could not start sign-in: ${err.message}", Toast.LENGTH_LONG).show()
            return
        }
        activeOAuth = session
        autoStatus.setTextColor(UiKit.CYAN)
        autoStatus.text = "Finish OpenRouter sign-in in your browser…"
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.authUrl)))
        }.onFailure {
            oauth.cancel(session)
            activeOAuth = null
            Toast.makeText(this, "No browser found to open OpenRouter sign-in", Toast.LENGTH_LONG).show()
            return
        }

        uiScope.launch {
            runCatching {
                val code = oauth.awaitCode(session)
                autoStatus.text = "Exchanging sign-in code securely…"
                val key = oauth.exchange(code, session.pkce.verifier)
                key
            }.onSuccess { key ->
                activeOAuth = null
                suppressWatcher = true
                apiKeyInput.setText(key)
                suppressWatcher = false
                autoStatus.setTextColor(UiKit.GREEN)
                autoStatus.text = "Signed in with OpenRouter. Checking free models…"
                fetchModelsNow(autoPick = true)
            }.onFailure { err ->
                activeOAuth = null
                autoStatus.setTextColor(UiKit.DANGER)
                autoStatus.text = err.message ?: "Sign-in cancelled"
            }
        }
    }

    private fun openKeyPortal() {
        val url = when (selectedType) {
            ProviderType.GEMINI -> "https://aistudio.google.com/apikey"
            ProviderType.OPENROUTER -> "https://openrouter.ai/keys"
            ProviderType.GROQ -> "https://console.groq.com/keys"
            else -> return
        }
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun pasteKeyFromClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
        if (clip.isEmpty()) {
            Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show()
            return
        }
        apiKeyInput.setText(clip)
        autoStatus.setTextColor(UiKit.CYAN)
        autoStatus.text = "Key pasted — checking models…"
        fetchModelsNow(autoPick = true)
    }

    private fun fetchModelsNow(autoPick: Boolean) {
        val draft = buildFormConfig()
        val urlErr = runCatching { ProviderConfig.validateBaseUrl(draft.baseUrl) }.exceptionOrNull()?.message
        if (urlErr != null) {
            autoStatus.setTextColor(UiKit.DANGER)
            autoStatus.text = urlErr
            return
        }
        if (draft.providerType.requiresApiKey && draft.effectiveVisionKey().isBlank()) return

        autoStatus.setTextColor(UiKit.CYAN)
        autoStatus.text = "Checking available models…"

        uiScope.launch {
            val result = withContext(Dispatchers.IO) { ModelCatalog.fetch(draft) }
            result.onSuccess { catalog ->
                fetchedVisionModels = catalog.visionModels
                fetchedLiveModels = catalog.liveModels

                val picked = SmartModelSelector.select(draft.providerType, catalog)
                if (autoPick || visionModelInput.text.toString().isBlank() || catalog.visionModels.none { it.id == visionModelInput.text.toString().trim() }) {
                    picked.vision?.let { visionModelInput.setText(it) }
                    picked.thinking?.let { thinkingModelInput.setText(it) }
                    autoFallbacks = picked.fallbacks
                } else if (autoFallbacks.isEmpty()) {
                    autoFallbacks = picked.fallbacks
                }

                if (catalog.visionModels.isNotEmpty()) {
                    visionModelSpinner.adapter = ArrayAdapter(
                        this@ProviderSettingsActivity,
                        android.R.layout.simple_spinner_dropdown_item,
                        catalog.visionModels,
                    )
                    val cur = visionModelInput.text.toString().trim()
                    val idx = catalog.visionModels.indexOfFirst { it.id == cur }.coerceAtLeast(0)
                    visionModelSpinner.setSelection(idx)
                    visionModelSpinner.visibility = View.VISIBLE
                }
                if (catalog.liveModels.isNotEmpty()) {
                    liveModelSpinner.adapter = ArrayAdapter(
                        this@ProviderSettingsActivity,
                        android.R.layout.simple_spinner_dropdown_item,
                        catalog.liveModels,
                    )
                    val curLive = liveModelInput.text.toString().trim()
                    if (autoPick || catalog.liveModels.none { it.id == curLive }) {
                        picked.live?.let { liveModelInput.setText(it) }
                    }
                    val idxLive = catalog.liveModels.indexOfFirst { it.id == liveModelInput.text.toString().trim() }.coerceAtLeast(0)
                    liveModelSpinner.setSelection(idxLive)
                    liveModelSpinner.visibility = View.VISIBLE
                }

                autoStatus.setTextColor(UiKit.GREEN)
                val liveInfo = if (catalog.liveModels.isNotEmpty()) " · ${catalog.liveModels.size} live voice" else ""
                autoStatus.text = "Ready — ${catalog.visionModels.size} vision models$liveInfo found. Best fast models auto-selected."
                updateSummary()
            }.onFailure { err ->
                autoStatus.setTextColor(UiKit.DANGER)
                autoStatus.text = err.message ?: "Could not fetch models"
            }
        }
    }

    private fun updateSummary() {
        val v = visionModelInput.text.toString().trim().ifBlank { selectedType.defaultVisionModel }
        val t = thinkingModelInput.text.toString().trim().ifBlank { "Same as vision" }
        val l = liveModelInput.text.toString().trim().ifBlank { ProviderConfig.DEFAULT_GEMINI_LIVE_MODEL }
        val fb = if (autoFallbacks.isNotEmpty()) "\nFallback: ${autoFallbacks.joinToString(", ")}" else ""
        summaryText.text = "Vision: $v\nThinking: $t\nLive voice: $l$fb"
    }

    private fun buildFormConfig(): ProviderConfig {
        val steps = maxStepsInput.text.toString().toIntOrNull()?.coerceIn(3, 40) ?: 15
        val key = apiKeyInput.text.toString().trim()
        val liveKey = geminiLiveKeyInput.text.toString().trim().ifBlank {
            if (selectedType == ProviderType.GEMINI) key else ""
        }
        return currentConfig.copy(
            providerType = selectedType,
            baseUrl = baseUrlInput.text.toString().trim(),
            visionModel = visionModelInput.text.toString().trim(),
            thinkingModel = thinkingModelInput.text.toString().trim(),
            fallbackModels = autoFallbacks,
            geminiLiveModel = liveModelInput.text.toString().trim().ifBlank { ProviderConfig.DEFAULT_GEMINI_LIVE_MODEL },
            apiKey = key,
            geminiApiKey = liveKey,
            confirmationsEnabled = confirmSwitch.isChecked,
            speakReplies = speakSwitch.isChecked,
            memoryEnabled = memorySwitch.isChecked,
            maxSteps = steps,
        )
    }

    private fun runConnectionTest() {
        val draft = buildFormConfig()
        val urlErr = runCatching { ProviderConfig.validateBaseUrl(draft.baseUrl) }.exceptionOrNull()?.message
        if (urlErr != null) {
            testStatus.setTextColor(UiKit.DANGER)
            testStatus.text = urlErr
            return
        }
        testStatus.setTextColor(UiKit.CYAN)
        testStatus.text = "Testing ${draft.providerType.displayName}…"
        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                VisionProviderFactory.createResilient(draft).testConnection()
            }
            result.onSuccess { msg ->
                testStatus.setTextColor(UiKit.GREEN)
                testStatus.text = msg
            }.onFailure { err ->
                testStatus.setTextColor(UiKit.DANGER)
                testStatus.text = err.message ?: "Connection failed"
            }
        }
    }

    private fun saveAndExit() {
        val draft = buildFormConfig()
        val urlErr = runCatching { ProviderConfig.validateBaseUrl(draft.baseUrl) }.exceptionOrNull()?.message
        if (urlErr != null) {
            Toast.makeText(this, urlErr, Toast.LENGTH_LONG).show()
            return
        }
        store.save(draft)
        setResult(RESULT_OK)
        Toast.makeText(this, "Saved (${draft.providerType.displayName})", Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onDestroy() {
        activeOAuth?.let { oauth.cancel(it) }
        fetchDebounceJob?.cancel()
        uiScope.cancel()
        super.onDestroy()
    }
}
