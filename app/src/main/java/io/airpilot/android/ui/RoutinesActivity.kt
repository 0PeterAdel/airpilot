// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.airpilot.android.R
import io.airpilot.android.routines.RoutineDatabase
import io.airpilot.android.routines.RoutineExecutor
import io.airpilot.android.routines.RoutineRecorder
import io.airpilot.android.routines.RoutineStep
import io.airpilot.android.routines.RoutineStepType
import io.airpilot.android.routines.SavedRoutine
import io.airpilot.android.service.ControlAccessibilityService
import io.airpilot.android.scheduler.LockPolicy
import io.airpilot.android.scheduler.ScheduleCalculator
import io.airpilot.android.scheduler.ScheduleType
import io.airpilot.android.scheduler.ScheduledTask
import io.airpilot.android.scheduler.ScheduledTaskDatabase
import io.airpilot.android.scheduler.TaskScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure OLED screen for creating, running, and scheduling 0-token offline Saved Routines.
 */
class RoutinesActivity : ComponentActivity() {
    companion object {
        const val EXTRA_RECORDED_STEPS_JSON = "recorded_steps_json"
    }

    private lateinit var db: RoutineDatabase
    private lateinit var listContainer: LinearLayout
    private lateinit var emptyView: TextView
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val starters by lazy {
        listOf(
            SavedRoutine(
                name = getString(R.string.routines_starter_work),
                emoji = "💼",
                triggerPhrases = listOf("work mode", "وضع الشغل"),
                steps = listOf(
                    RoutineStep(RoutineStepType.OPEN_SETTINGS, "wifi", delayMs = 350L),
                    RoutineStep(RoutineStepType.OPEN_APP, "WhatsApp", delayMs = 150L),
                ),
            ),
            SavedRoutine(
                name = getString(R.string.routines_starter_sleep),
                emoji = "🌙",
                triggerPhrases = listOf("sleep mode", "وضع النوم"),
                steps = listOf(
                    RoutineStep(RoutineStepType.DEVICE_SHORTCUT, "media_control", "mute", delayMs = 250L),
                    RoutineStep(RoutineStepType.OPEN_SETTINGS, "sound", delayMs = 150L),
                ),
            ),
            SavedRoutine(
                name = getString(R.string.routines_starter_drive),
                emoji = "🚗",
                triggerPhrases = listOf("drive mode", "وضع القيادة"),
                steps = listOf(
                    RoutineStep(RoutineStepType.DEVICE_SHORTCUT, "media_control", "volume_up", delayMs = 200L),
                    RoutineStep(RoutineStepType.OPEN_APP, "Maps", delayMs = 150L),
                ),
            ),
            SavedRoutine(
                name = getString(R.string.routines_starter_morning),
                emoji = "☀️",
                triggerPhrases = listOf("morning brief", "ملخص الصباح"),
                steps = listOf(
                    RoutineStep(RoutineStepType.WEB_SEARCH, "today weather forecast", delayMs = 300L),
                    RoutineStep(RoutineStepType.OPEN_APP, "YouTube", delayMs = 150L),
                ),
            ),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = RoutineDatabase(this)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG)
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT)
        UiKit.applySystemBarPadding(scroll, content, horizDp = 20, topExtraDp = 12, bottomExtraDp = 28)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiKit.dp(this@RoutinesActivity, 14))
        }
        header.addView(UiKit.backButton(this) { finish() })
        header.addView(
            UiKit.pageTitle(this, getString(R.string.routines_title)).apply {
                textSize = 21f
                setPadding(
                    UiKit.dp(this@RoutinesActivity, 12),
                    0,
                    UiKit.dp(this@RoutinesActivity, 8),
                    0,
                )
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        val addBtn = UiKit.pillButton(this, getString(R.string.sched_new_btn), primary = true).apply {
            textSize = 13.5f
            minHeight = UiKit.dp(this@RoutinesActivity, 40)
            setPadding(
                UiKit.dp(this@RoutinesActivity, 16),
                UiKit.dp(this@RoutinesActivity, 6),
                UiKit.dp(this@RoutinesActivity, 16),
                UiKit.dp(this@RoutinesActivity, 6),
            )
            setOnClickListener { showCreateDialog() }
        }
        header.addView(addBtn)
        content.addView(header)

        content.addView(
            UiKit.caption(this, getString(R.string.routines_subtitle)).apply {
                setPadding(0, 0, 0, UiKit.dp(this@RoutinesActivity, 12))
            },
        )

        // Show-Me-Once Record by Demonstration Card
        val recCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(0x1f22d3ee)
                cornerRadius = UiKit.dp(this@RoutinesActivity, 16).toFloat()
                setStroke(maxOf(1, UiKit.dp(this@RoutinesActivity, 1)), 0x6622d3ee)
            }
            setPadding(
                UiKit.dp(this@RoutinesActivity, 16),
                UiKit.dp(this@RoutinesActivity, 14),
                UiKit.dp(this@RoutinesActivity, 14),
                UiKit.dp(this@RoutinesActivity, 14),
            )
            setOnClickListener { startHandRecording() }
        }
        val recTextCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        recTextCol.addView(
            TextView(this).apply {
                text = getString(R.string.recorder_card_title)
                setTextColor(UiKit.TEXT)
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            },
        )
        recTextCol.addView(
            UiKit.caption(this, getString(R.string.recorder_card_sub)).apply {
                textSize = 12.5f
                setPadding(0, UiKit.dp(this@RoutinesActivity, 2), UiKit.dp(this@RoutinesActivity, 8), 0)
            },
        )
        recCard.addView(recTextCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        recCard.addView(UiKit.badge(this, getString(R.string.recorder_card_badge), 0x33ef4444, 0xfff87171.toInt()))
        content.addView(
            recCard,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@RoutinesActivity, 16)
            },
        )

        content.addView(
            UiKit.sectionTitle(this, getString(R.string.routines_starters_title)).apply {
                setPadding(0, 0, 0, UiKit.dp(this@RoutinesActivity, 6))
            },
        )
        val starterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, UiKit.dp(this@RoutinesActivity, 14))
        }
        val starterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        starters.forEach { starter ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiKit.roundedBg(this@RoutinesActivity, UiKit.SURFACE, 14, UiKit.BORDER)
                setPadding(
                    UiKit.dp(this@RoutinesActivity, 14),
                    UiKit.dp(this@RoutinesActivity, 12),
                    UiKit.dp(this@RoutinesActivity, 14),
                    UiKit.dp(this@RoutinesActivity, 12),
                )
                setOnClickListener {
                    db.upsert(starter.copy(id = java.util.UUID.randomUUID().toString(), createdAt = System.currentTimeMillis()))
                    Toast.makeText(this@RoutinesActivity, getString(R.string.routines_saved_toast, starter.name), Toast.LENGTH_SHORT).show()
                    refreshList()
                }
            }
            card.addView(
                TextView(this).apply {
                    text = "${starter.emoji} ${starter.name}"
                    setTextColor(UiKit.TEXT)
                    textSize = 14f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                },
            )
            card.addView(
                TextView(this).apply {
                    text = getString(R.string.routines_steps_badge, starter.steps.size)
                    setTextColor(UiKit.CYAN)
                    textSize = 12f
                    setPadding(0, UiKit.dp(this@RoutinesActivity, 4), 0, 0)
                },
            )
            starterRow.addView(
                card,
                LinearLayout.LayoutParams(UiKit.dp(this@RoutinesActivity, 170), WRAP_CONTENT).apply {
                    marginEnd = UiKit.dp(this@RoutinesActivity, 10)
                },
            )
        }
        starterScroll.addView(starterRow)
        content.addView(starterScroll)

        content.addView(
            UiKit.sectionTitle(this, getString(R.string.routines_list_title)).apply {
                setPadding(0, 0, 0, UiKit.dp(this@RoutinesActivity, 8))
            },
        )
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listContainer, MATCH_PARENT, WRAP_CONTENT)

        emptyView = UiKit.caption(this, getString(R.string.routines_empty)).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            background = UiKit.roundedBg(this@RoutinesActivity, UiKit.SURFACE, 16, UiKit.BORDER)
            setPadding(
                UiKit.dp(this@RoutinesActivity, 20),
                UiKit.dp(this@RoutinesActivity, 26),
                UiKit.dp(this@RoutinesActivity, 20),
                UiKit.dp(this@RoutinesActivity, 26),
            )
        }
        content.addView(emptyView, MATCH_PARENT, WRAP_CONTENT)

        setContentView(scroll)
        handleRecordedIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleRecordedIntent(intent)
    }

    private fun handleRecordedIntent(inIntent: Intent?) {
        val raw = inIntent?.getStringExtra(EXTRA_RECORDED_STEPS_JSON) ?: return
        inIntent.removeExtra(EXTRA_RECORDED_STEPS_JSON)
        val steps = RoutineStep.listFromJson(raw)
        if (steps.isEmpty()) {
            Toast.makeText(this, getString(R.string.recorder_empty_toast), Toast.LENGTH_SHORT).show()
            return
        }
        showReviewRecordedDialog(steps)
    }

    private fun startHandRecording() {
        val service = ControlAccessibilityService.instance
        if (service == null) {
            Toast.makeText(this, getString(R.string.recorder_needs_controls), Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            return
        }
        RoutineRecorder.start(service)
        Toast.makeText(this, getString(R.string.recorder_started_toast), Toast.LENGTH_SHORT).show()
        moveTaskToBack(true)
    }

    private fun showReviewRecordedDialog(initialSteps: List<RoutineStep>) {
        val working = initialSteps.toMutableList()
        val isAr = isArabicLocale()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.SURFACE)
            setPadding(
                UiKit.dp(this@RoutinesActivity, 20),
                UiKit.dp(this@RoutinesActivity, 16),
                UiKit.dp(this@RoutinesActivity, 20),
                UiKit.dp(this@RoutinesActivity, 8),
            )
        }
        val nameField = UiKit.field(this, getString(R.string.routines_field_name))
        val triggerField = UiKit.field(this, getString(R.string.routines_field_trigger))
        val stepsWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun renderSteps() {
            stepsWrap.removeAllViews()
            working.forEachIndexed { idx, step ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiKit.roundedBg(this@RoutinesActivity, UiKit.SURFACE_ALT, 12, UiKit.BORDER)
                    setPadding(
                        UiKit.dp(this@RoutinesActivity, 12),
                        UiKit.dp(this@RoutinesActivity, 8),
                        UiKit.dp(this@RoutinesActivity, 8),
                        UiKit.dp(this@RoutinesActivity, 8),
                    )
                }
                row.addView(
                    TextView(this).apply {
                        text = "${idx + 1}. ${step.describe(isAr)}"
                        setTextColor(UiKit.TEXT)
                        textSize = 13f
                    },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                )
                row.addView(
                    TextView(this).apply {
                        text = "×"
                        setTextColor(UiKit.DANGER)
                        textSize = 17f
                        gravity = Gravity.CENTER
                        setPadding(UiKit.dp(this@RoutinesActivity, 8), 0, UiKit.dp(this@RoutinesActivity, 8), 0)
                        setOnClickListener {
                            working.removeAt(idx)
                            renderSteps()
                        }
                    },
                )
                stepsWrap.addView(
                    row,
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        bottomMargin = UiKit.dp(this@RoutinesActivity, 6)
                    },
                )
            }
        }
        renderSteps()

        container.addView(nameField)
        container.addView(triggerField)
        container.addView(
            UiKit.caption(this, getString(R.string.recorder_review_sub)).apply {
                setPadding(0, UiKit.dp(this@RoutinesActivity, 8), 0, UiKit.dp(this@RoutinesActivity, 6))
            },
        )
        container.addView(stepsWrap)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.recorder_review_title, working.size))
            .setView(ScrollView(this).apply { addView(container) })
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                if (working.isEmpty()) {
                    Toast.makeText(this, getString(R.string.recorder_empty_toast), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val defaultName = if (isAr) "روتين مسجّل" else "Recorded Routine"
                val name = nameField.text?.toString().orEmpty().trim().ifEmpty { defaultName }
                val trigger = triggerField.text?.toString().orEmpty().trim()
                db.upsert(
                    SavedRoutine(
                        name = name,
                        emoji = "🎯",
                        triggerPhrases = if (trigger.isNotEmpty()) listOf(trigger) else emptyList(),
                        steps = working.toList(),
                    ),
                )
                Toast.makeText(this, getString(R.string.routines_saved_toast, name), Toast.LENGTH_SHORT).show()
                refreshList()
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        refreshList()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun isArabicLocale(): Boolean =
        resources.configuration.locales[0]?.language == "ar"

    private fun refreshList() {
        val items = db.listAll()
        listContainer.removeAllViews()
        emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val isAr = isArabicLocale()
        items.forEach { routine -> listContainer.addView(buildRoutineCard(routine, isAr)) }
    }

    private fun buildRoutineCard(routine: SavedRoutine, isAr: Boolean): View {
        val card = UiKit.card(this)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            TextView(this).apply {
                text = "${routine.emoji} ${routine.name}"
                setTextColor(UiKit.TEXT)
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        top.addView(UiKit.badge(this, getString(R.string.routines_zero_token_badge), 0x2622c55e, UiKit.GREEN))
        card.addView(top)

        val stepsLine = routine.steps.joinToString("  →  ") { it.describe(isAr) }
        card.addView(
            UiKit.caption(this, stepsLine).apply {
                setPadding(0, UiKit.dp(this@RoutinesActivity, 6), 0, UiKit.dp(this@RoutinesActivity, 4))
            },
        )
        if (routine.triggerPhrases.isNotEmpty() || routine.runCount > 0) {
            val meta = buildString {
                if (routine.triggerPhrases.isNotEmpty()) {
                    append(if (isAr) "الكلمة: " else "Say: ")
                    append(routine.triggerPhrases.joinToString(" · "))
                }
                if (routine.runCount > 0) {
                    if (isNotEmpty()) append(" · ")
                    append(if (isAr) "شُغّل ${routine.runCount}×" else "Run ${routine.runCount}×")
                }
            }
            card.addView(
                TextView(this).apply {
                    text = meta
                    setTextColor(UiKit.CYAN)
                    textSize = 12f
                    setPadding(0, 0, 0, UiKit.dp(this@RoutinesActivity, 10))
                },
            )
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val runBtn = UiKit.pillButton(
            this,
            getString(R.string.routines_run_btn),
            primary = false,
            fill = 0x2622c55e,
            ink = UiKit.GREEN,
            strokeColor = 0x4422c55e,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@RoutinesActivity, 36)
            setOnClickListener { runRoutine(routine) }
        }
        actions.addView(
            runBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = UiKit.dp(this@RoutinesActivity, 6)
            },
        )
        val schedBtn = UiKit.pillButton(
            this,
            getString(R.string.routines_schedule_btn),
            primary = false,
            fill = 0x2622d3ee,
            ink = UiKit.CYAN,
            strokeColor = 0x4422d3ee,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@RoutinesActivity, 36)
            setOnClickListener { scheduleRoutineDaily(routine) }
        }
        actions.addView(
            schedBtn,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = UiKit.dp(this@RoutinesActivity, 6)
            },
        )
        val delBtn = UiKit.pillButton(
            this,
            getString(R.string.sched_delete_btn),
            primary = false,
            fill = UiKit.SURFACE_ALT,
            ink = UiKit.DANGER,
            strokeColor = 0x33ef4444,
        ).apply {
            textSize = 12.5f
            minHeight = UiKit.dp(this@RoutinesActivity, 36)
            setOnClickListener {
                db.delete(routine.id)
                refreshList()
            }
        }
        actions.addView(delBtn)
        card.addView(actions)
        return card
    }

    private fun runRoutine(routine: SavedRoutine) {
        uiScope.launch {
            val report = withContext(Dispatchers.IO) { RoutineExecutor.executeSync(applicationContext, routine) }
            Toast.makeText(this@RoutinesActivity, report.summary, Toast.LENGTH_SHORT).show()
            refreshList()
        }
    }

    private fun scheduleRoutineDaily(routine: SavedRoutine) {
        val taskDb = ScheduledTaskDatabase(this)
        val base = ScheduledTask(
            title = "${routine.emoji} ${routine.name}",
            prompt = "routine:${routine.name}",
            scheduleType = ScheduleType.DAILY,
            hourOfDay = 8,
            minuteOfHour = 0,
            lockPolicy = LockPolicy.RUN_ON_UNLOCK,
        )
        val saved = base.copy(triggerAtMs = ScheduleCalculator.computeNextTriggerMs(base, System.currentTimeMillis()))
        taskDb.upsert(saved)
        TaskScheduler.scheduleTask(this, saved)
        Toast.makeText(this, getString(R.string.routines_scheduled_toast, routine.name), Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, ScheduledTasksActivity::class.java))
    }

    private fun showCreateDialog() {
        var step1Type = RoutineStepType.OPEN_APP
        var step2Type = RoutineStepType.OPEN_SETTINGS

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.SURFACE)
            setPadding(
                UiKit.dp(this@RoutinesActivity, 20),
                UiKit.dp(this@RoutinesActivity, 16),
                UiKit.dp(this@RoutinesActivity, 20),
                UiKit.dp(this@RoutinesActivity, 8),
            )
        }
        val nameField = UiKit.field(this, getString(R.string.routines_field_name))
        val triggerField = UiKit.field(this, getString(R.string.routines_field_trigger))
        val step1Arg = UiKit.field(this, getString(R.string.routines_field_step1))
        val step2Arg = UiKit.field(this, getString(R.string.routines_field_step2))

        fun stepLabel(t: RoutineStepType): String = when (t) {
            RoutineStepType.OPEN_APP -> getString(R.string.routines_step_open_app)
            RoutineStepType.OPEN_SETTINGS -> getString(R.string.routines_step_settings)
            RoutineStepType.WEB_SEARCH -> getString(R.string.routines_step_search)
            RoutineStepType.DEVICE_SHORTCUT -> getString(R.string.routines_step_shortcut)
            else -> t.id
        }

        val stepOptions = listOf(
            DarkSheets.SheetOption("open_app", getString(R.string.routines_step_open_app), ""),
            DarkSheets.SheetOption("open_settings", getString(R.string.routines_step_settings), ""),
            DarkSheets.SheetOption("web_search", getString(R.string.routines_step_search), ""),
            DarkSheets.SheetOption("device_shortcut", getString(R.string.routines_step_shortcut), "e.g. media_control / set_timer"),
        )

        lateinit var step1Row: LinearLayout
        step1Row = UiKit.selectorRow(this, "1 · ${stepLabel(step1Type)}") {
            DarkSheets.showPickerSheet(this, getString(R.string.routines_pick_step), "", stepOptions, step1Type.id, false) {
                step1Type = RoutineStepType.fromId(it.id)
                step1Row.findViewWithTag<TextView>("value")?.text = "1 · ${stepLabel(step1Type)}"
            }
        }
        lateinit var step2Row: LinearLayout
        step2Row = UiKit.selectorRow(this, "2 · ${stepLabel(step2Type)}") {
            DarkSheets.showPickerSheet(this, getString(R.string.routines_pick_step), "", stepOptions, step2Type.id, false) {
                step2Type = RoutineStepType.fromId(it.id)
                step2Row.findViewWithTag<TextView>("value")?.text = "2 · ${stepLabel(step2Type)}"
            }
        }

        container.addView(nameField)
        container.addView(triggerField)
        container.addView(step1Row)
        container.addView(step1Arg)
        container.addView(step2Row)
        container.addView(step2Arg)

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.routines_title))
            .setView(ScrollView(this).apply { addView(container) })
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val name = nameField.text?.toString().orEmpty().trim()
                val arg1 = step1Arg.text?.toString().orEmpty().trim()
                val arg2 = step2Arg.text?.toString().orEmpty().trim()
                if (name.isEmpty() || arg1.isEmpty()) {
                    Toast.makeText(this, getString(R.string.routines_required), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val steps = buildList {
                    add(RoutineStep(step1Type, arg1, if (step1Type == RoutineStepType.DEVICE_SHORTCUT) "mute" else "", 300L))
                    if (arg2.isNotEmpty()) {
                        add(RoutineStep(step2Type, arg2, if (step2Type == RoutineStepType.DEVICE_SHORTCUT) "play_pause" else "", 200L))
                    }
                }
                val trigger = triggerField.text?.toString().orEmpty().trim()
                db.upsert(
                    SavedRoutine(
                        name = name,
                        triggerPhrases = if (trigger.isNotEmpty()) listOf(trigger) else emptyList(),
                        steps = steps,
                    ),
                )
                Toast.makeText(this, getString(R.string.routines_saved_toast, name), Toast.LENGTH_SHORT).show()
                refreshList()
            }
            .show()
    }
}
