package io.airpilot.android.ui

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.airpilot.android.providers.ProviderConfig
import io.airpilot.android.providers.ProviderStore
import io.airpilot.android.providers.ProviderType
import io.airpilot.android.providers.VisionProviderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configures multi-provider credentials and models (Gemini Free Tier, OpenRouter,
 * Groq, Ollama, Custom OpenAI-Compatible) with encrypted AndroidKeyStore storage
 * and a live "Test Connection" check.
 */
class ProviderSettingsActivity : ComponentActivity() {
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var store: ProviderStore
    private lateinit var currentConfig: ProviderConfig

    private lateinit var providerSpinner: Spinner
    private lateinit var providerHint: TextView
    private lateinit var baseUrlInput: EditText
    private lateinit var visionModelInput: EditText
    private lateinit var apiKeyInput: EditText
    private lateinit var liveModelInput: EditText
    private lateinit var geminiLiveKeyInput: EditText
    private lateinit var confirmSwitch: Switch
    private lateinit var speakSwitch: Switch
    private lateinit var maxStepsInput: EditText
    private lateinit var testStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ProviderStore(this)
        currentConfig = store.load()

        val root = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG)
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiKit.dp(this@ProviderSettingsActivity, 18)
            setPadding(pad, pad, pad, pad * 2)
        }
        root.addView(content, MATCH_PARENT, WRAP_CONTENT)

        val title = TextView(this).apply {
            text = "AI Provider & Safety Settings"
            setTextColor(UiKit.TEXT)
            textSize = 20f
            setPadding(0, 0, 0, UiKit.dp(this@ProviderSettingsActivity, 12))
        }
        content.addView(title)

        // Card 1: Smart Vision Provider
        val visionCard = UiKit.card(this)
        visionCard.addView(UiKit.sectionTitle(this, "Smart Vision Provider (Mode 2)"))

        providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ProviderSettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                ProviderType.entries.map { it.displayName },
            )
            setSelection(ProviderType.entries.indexOf(currentConfig.providerType))
        }
        visionCard.addView(providerSpinner, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        providerHint = UiKit.caption(this, currentConfig.providerType.keyHint).apply {
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 4), 0, UiKit.dp(this@ProviderSettingsActivity, 8))
        }
        visionCard.addView(providerHint)

        visionCard.addView(UiKit.caption(this, "Base URL"))
        baseUrlInput = UiKit.field(this, "https://... or http://192.168.x.x:11434/v1").apply {
            setText(currentConfig.baseUrl)
        }
        visionCard.addView(baseUrlInput)

        visionCard.addView(UiKit.caption(this, "Vision Model ID"))
        visionModelInput = UiKit.field(this, "e.g. gemini-2.5-flash or qwen2.5vl:7b").apply {
            setText(currentConfig.visionModel)
        }
        visionCard.addView(visionModelInput)

        visionCard.addView(UiKit.caption(this, "API Key (encrypted via AndroidKeyStore; leave blank for local Ollama)"))
        apiKeyInput = UiKit.field(this, "Paste API key", password = true).apply {
            setText(currentConfig.apiKey)
        }
        visionCard.addView(apiKeyInput)

        testStatus = UiKit.caption(this, "").apply {
            setPadding(0, 0, 0, UiKit.dp(this@ProviderSettingsActivity, 8))
        }
        visionCard.addView(testStatus)

        val testBtn = UiKit.actionButton(this, "Test Provider Connection", UiKit.SURFACE_ALT, UiKit.ACCENT)
        testBtn.setOnClickListener { runConnectionTest() }
        visionCard.addView(testBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(visionCard)

        // Card 2: Gemini Live Settings
        val liveCard = UiKit.card(this)
        liveCard.addView(UiKit.sectionTitle(this, "Gemini Live Voice Mode (Mode 1)"))
        liveCard.addView(UiKit.caption(this, "Used when starting Live Voice + Screen over WebSocket."))

        liveCard.addView(UiKit.caption(this, "Gemini Live Model ID"))
        liveModelInput = UiKit.field(this, ProviderConfig.DEFAULT_GEMINI_LIVE_MODEL).apply {
            setText(currentConfig.geminiLiveModel)
        }
        liveCard.addView(liveModelInput)

        liveCard.addView(UiKit.caption(this, "Gemini API Key (shared if Gemini is selected above)"))
        geminiLiveKeyInput = UiKit.field(this, "Free key from aistudio.google.com/apikey", password = true).apply {
            setText(currentConfig.geminiApiKey)
        }
        liveCard.addView(geminiLiveKeyInput)
        content.addView(liveCard)

        // Card 3: Safety & Behavior
        val safetyCard = UiKit.card(this)
        safetyCard.addView(UiKit.sectionTitle(this, "Safety & Controls"))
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
            setPadding(0, UiKit.dp(this@ProviderSettingsActivity, 6), 0, UiKit.dp(this@ProviderSettingsActivity, 8))
        }
        safetyCard.addView(confirmSwitch)
        safetyCard.addView(speakSwitch)

        safetyCard.addView(UiKit.caption(this, "Max steps per Smart Vision task (3..40)"))
        maxStepsInput = UiKit.field(this, "15").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(currentConfig.maxSteps.toString())
        }
        safetyCard.addView(maxStepsInput)
        content.addView(safetyCard)

        // Save button
        val saveBtn = UiKit.actionButton(this, "Save Settings", UiKit.ACCENT, Color.BLACK)
        saveBtn.setOnClickListener { saveAndExit() }
        content.addView(saveBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            var initialized = false
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = ProviderType.entries[position]
                providerHint.text = chosen.keyHint
                if (!initialized) {
                    initialized = true
                    return
                }
                baseUrlInput.setText(store.loadBaseUrlFor(chosen))
                visionModelInput.setText(store.loadModelFor(chosen))
                apiKeyInput.setText(store.loadKeyFor(chosen))
                testStatus.text = ""
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        setContentView(root)
    }

    private fun buildFormConfig(): ProviderConfig {
        val chosenType = ProviderType.entries[providerSpinner.selectedItemPosition]
        val steps = maxStepsInput.text.toString().toIntOrNull()?.coerceIn(3, 40) ?: 15
        val key = apiKeyInput.text.toString().trim()
        val liveKey = geminiLiveKeyInput.text.toString().trim().ifBlank {
            if (chosenType == ProviderType.GEMINI) key else ""
        }
        return currentConfig.copy(
            providerType = chosenType,
            baseUrl = baseUrlInput.text.toString().trim(),
            visionModel = visionModelInput.text.toString().trim(),
            geminiLiveModel = liveModelInput.text.toString().trim().ifBlank { ProviderConfig.DEFAULT_GEMINI_LIVE_MODEL },
            apiKey = key,
            geminiApiKey = liveKey,
            confirmationsEnabled = confirmSwitch.isChecked,
            speakReplies = speakSwitch.isChecked,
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
        testStatus.setTextColor(UiKit.ACCENT)
        testStatus.text = "Testing ${draft.providerType.displayName}…"
        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                VisionProviderFactory.create(draft).testConnection()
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
        Toast.makeText(this, "Saved (${draft.providerType.displayName})", Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }
}
