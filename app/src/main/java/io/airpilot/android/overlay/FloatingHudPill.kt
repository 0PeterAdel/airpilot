// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import io.airpilot.android.R
import kotlin.math.roundToInt

/**
 * Dynamic-Island-style floating control pill anchored below the status bar cutout.
 * Displays live 5-band FFT [VoiceBarsView], a concise status label, and a crisp red
 * 1-tap Stop square that works over any app.
 */
internal class FloatingHudPill(
    context: Context,
    private val onStop: () -> Unit,
) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private val bars = VoiceBarsView(context)
    private val dot = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xff22d3ee.toInt())
        }
    }
    private val statusLabel = TextView(context).apply {
        text = context.getString(R.string.connecting)
        setTextColor(Color.WHITE)
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        maxWidth = dp(164)
        includeFontPadding = false
    }
    private val divider = View(context).apply {
        setBackgroundColor(0x33ffffff)
    }
    private val stopButton = ImageButton(context).apply {
        setImageResource(R.drawable.ic_stop)
        contentDescription = context.getString(R.string.stop)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xffef4444.toInt())
        }
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(6), dp(6), dp(6), dp(6))
        setOnClickListener { onStop() }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            setColor(0xe6090b10.toInt())
            cornerRadius = dp(999).toFloat()
            setStroke(maxOf(1, dp(1)), 0x33ffffff)
        }
        setPadding(dp(12), dp(6), dp(8), dp(6))

        addView(dot, LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
        addView(bars, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) })
        addView(statusLabel, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10) })
        addView(divider, LayoutParams(dp(1), dp(18)).apply { marginEnd = dp(8) })
        addView(stopButton, LayoutParams(dp(30), dp(30)))
    }

    fun setState(label: String, accentColor: Int = 0xff22d3ee.toInt()) {
        statusLabel.text = label
        bars.setAccentColor(accentColor)
        (dot.background as? GradientDrawable)?.setColor(accentColor)
    }
}
