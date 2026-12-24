// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.app.Dialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import io.airpilot.android.R
import io.airpilot.android.scheduler.LockPolicy
import io.airpilot.android.scheduler.ScheduleCalculator
import io.airpilot.android.scheduler.ScheduleType
import io.airpilot.android.scheduler.ScheduledTask
import io.airpilot.android.scheduler.ScheduledTaskDatabase
import io.airpilot.android.scheduler.TaskAlarmReceiver
import io.airpilot.android.scheduler.TaskRunStatus
import io.airpilot.android.scheduler.TaskScheduler
import io.airpilot.android.service.AgentForegroundService
import io.airpilot.android.service.ControlAccessibilityService
import io.airpilot.android.service.KeepAliveService
import java.util.Locale

/**
 * Pure OLED management dashboard for AirPilot's Autonomous Task Scheduler.
 * Displays Exact Alarm health, 1-tap quick recipes, active task cards with
 * 7-run status dots, and a full task creation dialog.
 */
class ScheduledTasksActivity : ComponentActivity() {
    private data class Recipe(
        val titleRes: Int,
        val prompt: String,
        val badgeRes: Int,
        val type: ScheduleType,
        val hour: Int,
        val minute: Int,
        val intervalMinutes: Int,
        val lockPolicy: LockPolicy,
        val requireWifi: Boolean,
        val quietStart: Int = -1,
        val quietEnd: Int = -1,
    )

    private lateinit var db: ScheduledTaskDatabase
    private lateinit var exactBanner: LinearLayout
    private lateinit var tasksContainer: LinearLayout
    private lateinit var emptyState: TextView
    private var activeSpeechField: EditText? = null

    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        val target = activeSpeechField
        activeSpeechField = null
        if (!spoken.isNullOrEmpty() && target != null) {
            val cur = target.text?.toString().orEmpty().trim()
            val merged = if (cur.isEmpty()) spoken else "$cur $spoken"
            target.setText(merged)
            target.setSelection(merged.length)
        }
    }

    private val recipes by lazy {
        listOf(
            Recipe(
                titleRes = R.string.sched_recipe_weather_title,
                prompt = "Search Google for today's weather forecast and show a concise summary card",
                badgeRes = R.string.sched_recipe_weather_badge,
                type = ScheduleType.DAILY,
                hour = 8,
                minute = 0,
                intervalMinutes = 60,
                lockPolicy = LockPolicy.RUN_ON_UNLOCK,
                requireWifi = false,
            ),
            Recipe(
                titleRes = R.string.sched_recipe_hourly_title,
                prompt = "Check my phone battery level and top visible alert, then show a 1-line status card",
                badgeRes = R.string.sched_recipe_hourly_badge,
                type = ScheduleType.INTERVAL,
                hour = 8,
                minute = 0,
                intervalMinutes = 60,
                lockPolicy = LockPolicy.SKIP_IF_LOCKED,
                requireWifi = false,
                quietStart = 23,
                quietEnd = 7,
            ),
            Recipe(
                titleRes = R.string.sched_recipe_news_title,
                prompt = "Search Google for top tech news headlines today and summarize the 3 main points in an answer card",
                badgeRes = R.string.sched_recipe_news_badge,
                type = ScheduleType.DAILY,
                hour = 9,
                minute = 0,
                intervalMinutes = 60,
                lockPolicy = LockPolicy.NOTIFY_ONLY,
                requireWifi = true,
            ),
            Recipe(
                titleRes = R.string.sched_recipe_night_title,
                prompt = "Open Settings sound or display and remind me to rest my eyes with a short card",
                badgeRes = R.string.sched_recipe_night_badge,
                type = ScheduleType.DAILY,
                hour = 23,
                minute = 0,
                intervalMinutes = 60,
                lockPolicy = LockPolicy.NOTIFY_ONLY,
                requireWifi = false,
            ),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = ScheduledTaskDatabase(this)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG)
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT)
        UiKit.applySystemBarPadding(scroll, content, horizDp = 20, topExtraDp = 12, bottomExtraDp = 28)

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@ScheduledTasksActivity, 14))
        }
        header.addView(UiKit.backButton(this) { finish() })
        header.addView(
            UiKit.pageTitle(this, getString(R.string.sched_title)).apply {
                textSize = 21f
                setPadding(
                    UiKit.dp(this@ScheduledTasksActivity, 12),
                    0,
                    UiKit.dp(this@ScheduledTasksActivity, 8),
                    0,
                )
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        val addBtn = UiKit.pillButton(
            this,
            getString(R.string.sched_new_btn),
            primary = true,
        ).apply {
            textSize = 13.5f
            minHeight = UiKit.dp(this@ScheduledTasksActivity, 40)
            setPadding(
                UiKit.dp(this@ScheduledTasksActivity, 16),
                UiKit.dp(this@ScheduledTasksActivity, 6),
                UiKit.dp(this@ScheduledTasksActivity, 16),
                UiKit.dp(this@ScheduledTasksActivity, 6),
            )
            setOnClickListener { showCreateTaskDialog() }
        }
        header.addView(addBtn)
        content.addView(header)

        content.addView(
            UiKit.caption(this, getString(R.string.sched_subtitle)).apply {
                setPadding(0, 0, 0, UiKit.dp(this@ScheduledTasksActivity, 14))
            },
        )

        // Exact Alarm Banner
        exactBanner = UiKit.card(this).apply {
            background = UiKit.roundedBg(this@ScheduledTasksActivity, 0x1ff59e0b, 14, 0x55f59e0b)
            visibility = View.GONE
        }
        val bannerTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bannerText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bannerText.addView(
            UiKit.sectionTitle(this, getString(R.string.sched_exact_title)).apply {
                setTextColor(UiKit.AMBER)
            },
        )
        bannerText.addView(UiKit.caption(this, getString(R.string.sched_exact_sub)))
        bannerTop.addView(bannerText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val allowBtn = UiKit.pillButton(
            this,
            getString(R.string.sched_exact_btn),
            primary = false,
            fill = 0x33f59e0b,
            ink = UiKit.AMBER,
            strokeColor = 0x66f59e0b,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@ScheduledTasksActivity, 36)
            setPadding(
                UiKit.dp(this@ScheduledTasksActivity, 14),
                UiKit.dp(this@ScheduledTasksActivity, 4),
                UiKit.dp(this@ScheduledTasksActivity, 14),
                UiKit.dp(this@ScheduledTasksActivity, 4),
            )
            setOnClickListener { openExactAlarmSettings() }
        }
        bannerTop.addView(
            allowBtn,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@ScheduledTasksActivity, 10)
            },
        )
        exactBanner.addView(bannerTop)
        content.addView(exactBanner)

        // 1-Tap Quick Recipes
        content.addView(
            UiKit.sectionTitle(this, getString(R.string.sched_recipes_title)).apply {
                setPadding(0, UiKit.dp(this@ScheduledTasksActivity, 4), 0, UiKit.dp(this@ScheduledTasksActivity, 6))
            },
        )
        val recipeScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, UiKit.dp(this@ScheduledTasksActivity, 14))
        }
        val recipeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        recipes.forEach { r ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiKit.roundedBg(this@ScheduledTasksActivity, UiKit.SURFACE, 14, UiKit.BORDER)
                setPadding(
                    UiKit.dp(this@ScheduledTasksActivity, 14),
                    UiKit.dp(this@ScheduledTasksActivity, 12),
                    UiKit.dp(this@ScheduledTasksActivity, 14),
                    UiKit.dp(this@ScheduledTasksActivity, 12),
                )
                setOnClickListener { addRecipeTask(r) }
            }
            card.addView(
                TextView(this).apply {
                    text = getString(r.titleRes)
                    setTextColor(UiKit.TEXT)
                    textSize = 14f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                },
            )
            card.addView(
                TextView(this).apply {
                    text = getString(r.badgeRes)
                    setTextColor(UiKit.CYAN)
                    textSize = 12f
                    setPadding(0, UiKit.dp(this@ScheduledTasksActivity, 4), 0, 0)
                },
            )
            recipeRow.addView(
                card,
                LinearLayout.LayoutParams(UiKit.dp(this@ScheduledTasksActivity, 180), WRAP_CONTENT).apply {
                    marginEnd = UiKit.dp(this@ScheduledTasksActivity, 10)
                },
            )
        }
        recipeScroll.addView(recipeRow)
        content.addView(recipeScroll)

        // Task List Header
        content.addView(
            UiKit.sectionTitle(this, getString(R.string.sched_your_tasks_title)).apply {
                setPadding(0, UiKit.dp(this@ScheduledTasksActivity, 2), 0, UiKit.dp(this@ScheduledTasksActivity, 8))
            },
        )
        tasksContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(tasksContainer, MATCH_PARENT, WRAP_CONTENT)

        emptyState = UiKit.caption(this, getString(R.string.sched_empty)).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setPadding(
                UiKit.dp(this@ScheduledTasksActivity, 20),
                UiKit.dp(this@ScheduledTasksActivity, 28),
                UiKit.dp(this@ScheduledTasksActivity, 20),
                UiKit.dp(this@ScheduledTasksActivity, 28),
            )
            background = UiKit.roundedBg(this@ScheduledTasksActivity, UiKit.SURFACE, 16, UiKit.BORDER)
        }
        content.addView(emptyState, MATCH_PARENT, WRAP_CONTENT)

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun isArabicLocale(): Boolean =
        resources.configuration.locales[0]?.language == "ar"

    private fun refreshUi() {
        exactBanner.visibility = if (TaskScheduler.canScheduleExactAlarms(this)) View.GONE else View.VISIBLE
        val tasks = db.listAll()
        tasksContainer.removeAllViews()
        emptyState.visibility = if (tasks.isEmpty()) View.VISIBLE else View.GONE
        val isAr = isArabicLocale()
        val now = System.currentTimeMillis()
        tasks.forEach { task ->
            tasksContainer.addView(buildTaskCard(task, now, isAr))
        }
    }

    private fun buildTaskCard(task: ScheduledTask, nowMs: Long, isAr: Boolean): View {
        val card = UiKit.card(this)
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(
            TextView(this).apply {
                text = task.title
                setTextColor(if (task.enabled) UiKit.TEXT else UiKit.MUTED)
                textSize = 15.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            },
        )
        val metaLine = buildString {
            append(ScheduleCalculator.formatScheduleBadge(task, isAr))
            if (task.enabled) {
                append(" · ")
                append(ScheduleCalculator.formatCountdown(task.triggerAtMs, nowMs, isAr))
            }
            if (task.requireWifi) append(" · Wi-Fi")
            if (task.requireCharging) append(" · ⚡")
            if (task.quietStartHour >= 0 && task.quietEndHour >= 0) {
                append(" · ")
                append(if (isAr) "هدوء ${task.quietStartHour}–${task.quietEndHour}" else "Quiet ${task.quietStartHour}–${task.quietEndHour}")
            }
        }
        titleCol.addView(
            TextView(this).apply {
                text = metaLine
                setTextColor(UiKit.CYAN)
                textSize = 12f
                setPadding(0, UiKit.dp(this@ScheduledTasksActivity, 2), 0, 0)
            },
        )
        topRow.addView(titleCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        val sw = Switch(this).apply {
            isChecked = task.enabled
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(UiKit.CYAN, 0xff9ca3af.toInt()),
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(0x5522d3ee, UiKit.BORDER),
            )
            setOnCheckedChangeListener { _, checked ->
                val updated = if (checked) {
                    val next = ScheduleCalculator.computeNextTriggerMs(task.copy(enabled = true), System.currentTimeMillis())
                    task.copy(enabled = true, triggerAtMs = next, pendingUnlock = false)
                } else {
                    task.copy(enabled = false, pendingUnlock = false)
                }
                db.upsert(updated)
                if (checked) TaskScheduler.scheduleTask(this@ScheduledTasksActivity, updated)
                else TaskScheduler.cancelTask(this@ScheduledTasksActivity, updated.id)
                refreshUi()
            }
        }
        topRow.addView(sw)
        card.addView(topRow)

        card.addView(
            UiKit.caption(this, task.prompt).apply {
                maxLines = 2
                setPadding(0, UiKit.dp(this@ScheduledTasksActivity, 8), 0, UiKit.dp(this@ScheduledTasksActivity, 8))
            },
        )

        // 7-run status dot strip + lock policy badge
        val dotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@ScheduledTasksActivity, 8))
        }
        val dots = TaskStatusDotsView(this)
        val runs = db.recentRuns(task.id, limit = 7).map { it.status }
        dots.setStatuses(runs)
        dotsRow.addView(dots)
        val policyText = when (task.lockPolicy) {
            LockPolicy.RUN_ON_UNLOCK -> getString(R.string.sched_lock_unlock)
            LockPolicy.NOTIFY_ONLY -> getString(R.string.sched_lock_notify)
            LockPolicy.SKIP_IF_LOCKED -> getString(R.string.sched_lock_skip)
        }
        val policyBadgeColor = when (task.lastStatus) {
            TaskRunStatus.SUCCESS -> UiKit.GREEN
            TaskRunStatus.FAILED -> UiKit.DANGER
            TaskRunStatus.PENDING_UNLOCK -> UiKit.AMBER
            else -> UiKit.MUTED
        }
        val spacer = View(this)
        dotsRow.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        dotsRow.addView(
            UiKit.badge(
                this,
                policyText,
                0x1a22d3ee,
                policyBadgeColor,
            ),
        )
        card.addView(dotsRow)

        if (task.lastSummary.isNotBlank()) {
            card.addView(
                TextView(this).apply {
                    text = "${task.lastStatus.id}: ${task.lastSummary}"
                    setTextColor(UiKit.MUTED)
                    textSize = 11.5f
                    maxLines = 2
                    setPadding(0, 0, 0, UiKit.dp(this@ScheduledTasksActivity, 8))
                },
            )
        }

        // Actions Row: Run Now + Delete
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val runBtn = UiKit.pillButton(
            this,
            getString(R.string.sched_action_run_now),
            primary = false,
            fill = 0x2622d3ee,
            ink = UiKit.CYAN,
            strokeColor = 0x4422d3ee,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@ScheduledTasksActivity, 36)
            setOnClickListener { runTaskNow(task) }
        }
        actionsRow.addView(
            runBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = UiKit.dp(this@ScheduledTasksActivity, 6)
            },
        )
        val editBtn = UiKit.pillButton(
            this,
            getString(R.string.sched_edit_btn),
            primary = false,
            fill = UiKit.SURFACE_ALT,
            ink = UiKit.TEXT,
            strokeColor = UiKit.BORDER,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@ScheduledTasksActivity, 36)
            setOnClickListener { showCreateTaskDialog(existing = task) }
        }
        actionsRow.addView(
            editBtn,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = UiKit.dp(this@ScheduledTasksActivity, 6)
            },
        )
        val deleteBtn = UiKit.pillButton(
            this,
            getString(R.string.sched_delete_btn),
            primary = false,
            fill = UiKit.SURFACE_ALT,
            ink = UiKit.DANGER,
            strokeColor = 0x33ef4444,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@ScheduledTasksActivity, 36)
            setOnClickListener {
                TaskScheduler.cancelTask(this@ScheduledTasksActivity, task.id)
                db.delete(task.id)
                refreshUi()
            }
        }
        actionsRow.addView(deleteBtn)
        card.addView(actionsRow)
        return card
    }

    private fun runTaskNow(task: ScheduledTask) {
        if (AgentForegroundService.active != null) {
            Toast.makeText(this, getString(R.string.sched_busy_toast), Toast.LENGTH_SHORT).show()
            return
        }
        val access = ControlAccessibilityService.instance
        if (access == null || !access.canTakeScreenshotNow()) {
            Toast.makeText(this, getString(R.string.sched_notif_needs_controls_body), Toast.LENGTH_LONG).show()
            return
        }
        val now = System.currentTimeMillis()
        db.markRunResult(task.id, TaskRunStatus.RUNNING, "Running…", now, now)
        val intent = AgentForegroundService.scheduledTaskIntent(this, task)
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, getString(R.string.sched_started_toast, task.title), Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun addRecipeTask(recipe: Recipe) {
        val base = ScheduledTask(
            title = getString(recipe.titleRes),
            prompt = recipe.prompt,
            scheduleType = recipe.type,
            hourOfDay = recipe.hour,
            minuteOfHour = recipe.minute,
            intervalMinutes = recipe.intervalMinutes,
            lockPolicy = recipe.lockPolicy,
            requireWifi = recipe.requireWifi,
            quietStartHour = recipe.quietStart,
            quietEndHour = recipe.quietEnd,
        )
        val next = ScheduleCalculator.computeNextTriggerMs(base, System.currentTimeMillis())
        val saved = base.copy(triggerAtMs = next)
        db.upsert(saved)
        TaskScheduler.scheduleTask(this, saved)
        Toast.makeText(this, getString(R.string.sched_created_toast, saved.title), Toast.LENGTH_SHORT).show()
        refreshUi()
    }

    private fun launchVoiceDictation(target: EditText) {
        activeSpeechField = target
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (isArabicLocale()) "ar-EG" else "en-US")
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.sched_field_prompt))
        }
        runCatching { speechLauncher.launch(intent) }
            .onFailure {
                activeSpeechField = null
                Toast.makeText(this, getString(R.string.voice_dictate_unavailable), Toast.LENGTH_SHORT).show()
            }
    }

    private fun showCreateTaskDialog(existing: ScheduledTask? = null) {
        var selectedType = existing?.scheduleType ?: ScheduleType.DAILY
        var selectedLock = existing?.lockPolicy ?: LockPolicy.RUN_ON_UNLOCK
        var selectedHour = existing?.hourOfDay ?: 8
        var selectedMinute = existing?.minuteOfHour ?: 0
        var selectedIntervalMin = existing?.intervalMinutes ?: 60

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
                val r = UiKit.dp(this@ScheduledTasksActivity, 24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(maxOf(1, UiKit.dp(this@ScheduledTasksActivity, 1)), UiKit.BORDER)
            }
            val hPad = UiKit.dp(this@ScheduledTasksActivity, 20)
            setPadding(hPad, UiKit.dp(this@ScheduledTasksActivity, 12), hPad, UiKit.dp(this@ScheduledTasksActivity, 22))
        }
        shell.addView(
            View(this).apply {
                background = UiKit.roundedBg(this@ScheduledTasksActivity, 0xff3b4252.toInt(), 999, 0)
            },
            LinearLayout.LayoutParams(UiKit.dp(this, 38), UiKit.dp(this, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = UiKit.dp(this@ScheduledTasksActivity, 12)
            },
        )
        shell.addView(
            TextView(this).apply {
                text = getString(if (existing != null) R.string.sched_edit_title else R.string.sched_new_btn)
                setTextColor(UiKit.TEXT)
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, 0, 0, UiKit.dp(this@ScheduledTasksActivity, 10))
            },
        )

        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val errorBanner = UiKit.caption(this, "").apply {
            setTextColor(UiKit.AMBER)
            background = UiKit.roundedBg(this@ScheduledTasksActivity, 0x26f59e0b, 12, 0x55f59e0b)
            setPadding(UiKit.dp(this@ScheduledTasksActivity, 12), UiKit.dp(this@ScheduledTasksActivity, 8), UiKit.dp(this@ScheduledTasksActivity, 12), UiKit.dp(this@ScheduledTasksActivity, 8))
            visibility = View.GONE
        }
        container.addView(
            errorBanner,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@ScheduledTasksActivity, 10)
            },
        )

        val titleField = UiKit.field(this, getString(R.string.sched_field_title)).apply {
            setText(existing?.title.orEmpty())
        }
        val promptField = UiKit.field(this, getString(R.string.sched_field_prompt)).apply {
            isSingleLine = false
            minLines = 2
            maxLines = 4
            setText(existing?.prompt.orEmpty())
        }
        val promptRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        promptRow.addView(promptField, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val micBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_mic)
            imageTintList = ColorStateList.valueOf(UiKit.CYAN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = getString(R.string.voice_dictate_cd)
            background = UiKit.roundedBg(this@ScheduledTasksActivity, 0x2222d3ee, 14, 0x4422d3ee)
            setPadding(UiKit.dp(this@ScheduledTasksActivity, 10), UiKit.dp(this@ScheduledTasksActivity, 10), UiKit.dp(this@ScheduledTasksActivity, 10), UiKit.dp(this@ScheduledTasksActivity, 10))
            setOnClickListener { launchVoiceDictation(promptField) }
        }
        promptRow.addView(
            micBtn,
            LinearLayout.LayoutParams(UiKit.dp(this, 44), UiKit.dp(this, 44)).apply {
                marginStart = UiKit.dp(this@ScheduledTasksActivity, 8)
                bottomMargin = UiKit.dp(this@ScheduledTasksActivity, 10)
            },
        )
        container.addView(titleField)
        container.addView(promptRow)

        lateinit var typeBtn: LinearLayout
        lateinit var timeBtn: LinearLayout
        lateinit var lockBtn: LinearLayout

        fun setRowText(row: LinearLayout, value: String) {
            row.findViewWithTag<TextView>("value")?.text = value
        }

        fun syncPickers() {
            setRowText(
                typeBtn,
                when (selectedType) {
                    ScheduleType.ONCE -> getString(R.string.sched_type_once)
                    ScheduleType.INTERVAL -> getString(R.string.sched_type_interval)
                    ScheduleType.DAILY -> getString(R.string.sched_type_daily)
                    ScheduleType.WEEKLY -> getString(R.string.sched_type_weekly)
                },
            )
            setRowText(
                timeBtn,
                if (selectedType == ScheduleType.INTERVAL) {
                    if (selectedIntervalMin == 60) getString(R.string.sched_every_1h)
                    else if (selectedIntervalMin % 60 == 0) "${selectedIntervalMin / 60}h"
                    else "${selectedIntervalMin}m"
                } else {
                    String.format(Locale.US, "%02d:%02d", selectedHour, selectedMinute)
                },
            )
            setRowText(
                lockBtn,
                when (selectedLock) {
                    LockPolicy.RUN_ON_UNLOCK -> getString(R.string.sched_lock_unlock)
                    LockPolicy.NOTIFY_ONLY -> getString(R.string.sched_lock_notify)
                    LockPolicy.SKIP_IF_LOCKED -> getString(R.string.sched_lock_skip)
                },
            )
        }

        typeBtn = UiKit.selectorRow(this, getString(R.string.sched_type_daily)) {
            val opts = listOf(
                DarkSheets.SheetOption("daily", getString(R.string.sched_type_daily), ""),
                DarkSheets.SheetOption("interval", getString(R.string.sched_type_interval), ""),
                DarkSheets.SheetOption("once", getString(R.string.sched_type_once), ""),
                DarkSheets.SheetOption("weekly", getString(R.string.sched_type_weekly), ""),
            )
            DarkSheets.showPickerSheet(this, getString(R.string.sched_pick_type), "", opts, selectedType.id, false) {
                selectedType = ScheduleType.fromId(it.id)
                syncPickers()
            }
        }

        timeBtn = UiKit.selectorRow(this, String.format(Locale.US, "%02d:%02d", selectedHour, selectedMinute)) {
            if (selectedType == ScheduleType.INTERVAL) {
                val opts = listOf(
                    DarkSheets.SheetOption("15", "15m", ""),
                    DarkSheets.SheetOption("30", "30m", ""),
                    DarkSheets.SheetOption("60", getString(R.string.sched_every_1h), ""),
                    DarkSheets.SheetOption("120", "2h", ""),
                    DarkSheets.SheetOption("180", "3h", ""),
                    DarkSheets.SheetOption("360", "6h", ""),
                )
                DarkSheets.showPickerSheet(this, getString(R.string.sched_pick_interval), "", opts, selectedIntervalMin.toString(), false) {
                    selectedIntervalMin = it.id.toIntOrNull() ?: 60
                    syncPickers()
                }
            } else {
                TimePickerDialog(this, { _, h, m ->
                    selectedHour = h
                    selectedMinute = m
                    syncPickers()
                }, selectedHour, selectedMinute, true).show()
            }
        }

        lockBtn = UiKit.selectorRow(this, getString(R.string.sched_lock_unlock)) {
            val opts = listOf(
                DarkSheets.SheetOption("run_on_unlock", getString(R.string.sched_lock_unlock), getString(R.string.sched_lock_unlock_sub)),
                DarkSheets.SheetOption("notify_only", getString(R.string.sched_lock_notify), getString(R.string.sched_lock_notify_sub)),
                DarkSheets.SheetOption("skip_if_locked", getString(R.string.sched_lock_skip), getString(R.string.sched_lock_skip_sub)),
            )
            DarkSheets.showPickerSheet(this, getString(R.string.sched_pick_lock), "", opts, selectedLock.id, false) {
                selectedLock = LockPolicy.fromId(it.id)
                syncPickers()
            }
        }

        container.addView(typeBtn)
        container.addView(timeBtn)
        container.addView(lockBtn)

        val wifiSwitch = Switch(this).apply {
            text = getString(R.string.sched_opt_wifi)
            setTextColor(UiKit.TEXT)
            isChecked = existing?.requireWifi ?: false
            setPadding(0, UiKit.dp(this@ScheduledTasksActivity, 8), 0, UiKit.dp(this@ScheduledTasksActivity, 4))
        }
        val chargingSwitch = Switch(this).apply {
            text = getString(R.string.sched_opt_charging)
            setTextColor(UiKit.TEXT)
            isChecked = existing?.requireCharging ?: false
            setPadding(0, UiKit.dp(this@ScheduledTasksActivity, 4), 0, UiKit.dp(this@ScheduledTasksActivity, 4))
        }
        val quietSwitch = Switch(this).apply {
            text = getString(R.string.sched_opt_quiet)
            setTextColor(UiKit.TEXT)
            isChecked = existing != null && existing.quietStartHour >= 0
            setPadding(0, UiKit.dp(this@ScheduledTasksActivity, 4), 0, UiKit.dp(this@ScheduledTasksActivity, 10))
        }
        container.addView(wifiSwitch)
        container.addView(chargingSwitch)
        container.addView(quietSwitch)
        syncPickers()

        val btnsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cancelBtn = UiKit.pillButton(this, getString(R.string.cancel), primary = false).apply {
            setOnClickListener { dialog.dismiss() }
        }
        val saveBtn = UiKit.pillButton(this, getString(R.string.save), primary = true).apply {
            setOnClickListener {
                val title = titleField.text?.toString().orEmpty().trim()
                val prompt = promptField.text?.toString().orEmpty().trim()
                // Validate inline WITHOUT closing the sheet so typed fields are never lost!
                if (title.isEmpty() || prompt.isEmpty()) {
                    errorBanner.text = getString(R.string.sched_required_fields)
                    errorBanner.visibility = View.VISIBLE
                    if (title.isEmpty()) titleField.requestFocus() else promptField.requestFocus()
                    return@setOnClickListener
                }
                val base = if (existing != null) {
                    existing.copy(
                        title = title,
                        prompt = prompt,
                        scheduleType = selectedType,
                        hourOfDay = selectedHour,
                        minuteOfHour = selectedMinute,
                        intervalMinutes = selectedIntervalMin,
                        lockPolicy = selectedLock,
                        requireWifi = wifiSwitch.isChecked,
                        requireCharging = chargingSwitch.isChecked,
                        quietStartHour = if (quietSwitch.isChecked) 23 else -1,
                        quietEndHour = if (quietSwitch.isChecked) 7 else -1,
                    )
                } else {
                    ScheduledTask(
                        title = title,
                        prompt = prompt,
                        scheduleType = selectedType,
                        hourOfDay = selectedHour,
                        minuteOfHour = selectedMinute,
                        intervalMinutes = selectedIntervalMin,
                        lockPolicy = selectedLock,
                        requireWifi = wifiSwitch.isChecked,
                        requireCharging = chargingSwitch.isChecked,
                        quietStartHour = if (quietSwitch.isChecked) 23 else -1,
                        quietEndHour = if (quietSwitch.isChecked) 7 else -1,
                    )
                }
                val next = ScheduleCalculator.computeNextTriggerMs(base, System.currentTimeMillis())
                val saved = base.copy(triggerAtMs = next)
                db.upsert(saved)
                if (saved.enabled) {
                    TaskScheduler.scheduleTask(this@ScheduledTasksActivity, saved)
                } else {
                    TaskScheduler.cancelTask(this@ScheduledTasksActivity, saved.id)
                }
                // Keep autonomous background readiness active even when app is closed.
                KeepAliveService.sync(this@ScheduledTasksActivity)
                Toast.makeText(
                    this@ScheduledTasksActivity,
                    getString(if (existing != null) R.string.sched_updated_toast else R.string.sched_created_toast, saved.title),
                    Toast.LENGTH_SHORT,
                ).show()
                dialog.dismiss()
                refreshUi()
            }
        }
        btnsRow.addView(cancelBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginEnd = UiKit.dp(this@ScheduledTasksActivity, 8)
        })
        btnsRow.addView(saveBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        container.addView(btnsRow)

        val maxH = (resources.displayMetrics.heightPixels * 0.72f).toInt()
        val dialogScroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            addView(container, MATCH_PARENT, WRAP_CONTENT)
        }
        shell.addView(dialogScroll, MATCH_PARENT, WRAP_CONTENT)
        dialog.setContentView(shell, android.view.ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        dialog.show()
        dialog.window?.apply {
            setLayout(MATCH_PARENT, WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                        .setData(Uri.parse("package:$packageName")),
                )
            }
        }
    }
}
