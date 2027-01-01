// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.app.Activity
import android.content.Intent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import io.airpilot.android.R

// Keep the existing editors, deep links and stores. Replace the current tab so Back exits the hub.
internal fun Activity.switchAutomationTab(target: Class<out Activity>) {
    startActivity(Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
    finish()
}

internal fun Activity.automationTabs(): LinearLayout {
    val tabs = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = UiKit.roundedBg(context, UiKit.SURFACE, 24, UiKit.BORDER)
        val inset = UiKit.dp(context, 4)
        setPadding(inset, inset, inset, inset)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = UiKit.dp(context, 12)
        }
    }
    fun tab(label: Int, target: Class<out Activity>) {
        val active = this::class.java == target
        val button = UiKit.pillButton(
            this, getString(label), primary = false,
            fill = if (active) 0x2622d3ee else 0,
            ink = if (active) UiKit.CYAN else UiKit.MUTED,
            strokeColor = 0,
        ).apply {
            minHeight = UiKit.dp(context, 48)
            val pad = UiKit.dp(context, 6)
            setPadding(pad, pad, pad, pad)
            isSelected = active
            if (!active) setOnClickListener { switchAutomationTab(target) }
        }
        tabs.addView(button, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }
    tab(R.string.menu_routines, RoutinesActivity::class.java)
    tab(R.string.menu_scheduled_tasks, ScheduledTasksActivity::class.java)
    return tabs
}
