// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.PathInterpolator
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import io.airpilot.android.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dynamic-Island-style floating control pill anchored below the status bar cutout.
 * Houses a circular left dock socket for the floating glider cursor, live 5-band FFT
 * [VoiceBarsView], a concise status label, and a crisp red 1-tap Stop square that
 * works over any app.
 */
internal class FloatingHudPill(
    context: Context,
    private val onStop: () -> Unit,
) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    var onDockSlotMoved: ((Float, Float) -> Unit)? = null

    private var currentAccentColor: Int = 0xff22d3ee.toInt()
    private var targetAccentColor: Int = currentAccentColor
    private var gliderDocked: Boolean = true
    private var slotColorAnim: ValueAnimator? = null
    private val colorEase = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val screenLoc = IntArray(2)
    private var lastReportedCx = -1f
    private var lastReportedCy = -1f

    private val bars = VoiceBarsView(context)
    private val slotDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
    }
    private val gliderSlot = View(context).apply {
        background = slotDrawable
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

    private val dockLayoutListener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        post { reportDockSlot() }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            setColor(0xe6090b10.toInt())
            cornerRadius = dp(999).toFloat()
            setStroke(maxOf(1, dp(1)), 0x33ffffff)
        }
        setPadding(dp(8), dp(6), dp(8), dp(6))
        applySlotDrawable(currentAccentColor, gliderDocked)

        addView(gliderSlot, LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
        addView(bars, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) })
        addView(statusLabel, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10) })
        addView(divider, LayoutParams(dp(1), dp(18)).apply { marginEnd = dp(8) })
        addView(stopButton, LayoutParams(dp(30), dp(30)))

        addOnLayoutChangeListener(dockLayoutListener)
        gliderSlot.addOnLayoutChangeListener(dockLayoutListener)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { reportDockSlot() }
    }

    override fun onDetachedFromWindow() {
        slotColorAnim?.cancel()
        slotColorAnim = null
        super.onDetachedFromWindow()
    }

    fun setState(label: String, accentColor: Int = 0xff22d3ee.toInt()) {
        statusLabel.text = label
        bars.setAccentColor(accentColor)
        animateSlotColor(accentColor)
        post { reportDockSlot() }
    }

    fun setGliderDocked(docked: Boolean) {
        if (gliderDocked == docked) return
        gliderDocked = docked
        applySlotDrawable(currentAccentColor, gliderDocked)
    }

    fun getGliderSlotCenterOnScreen(): Pair<Float, Float>? {
        if (!gliderSlot.isAttachedToWindow || gliderSlot.width == 0 || gliderSlot.height == 0) {
            return null
        }
        gliderSlot.getLocationOnScreen(screenLoc)
        val cx = screenLoc[0] + gliderSlot.width / 2f
        val cy = screenLoc[1] + gliderSlot.height / 2f
        return cx to cy
    }

    private fun reportDockSlot() {
        val cb = onDockSlotMoved ?: return
        val (cx, cy) = getGliderSlotCenterOnScreen() ?: return
        if (abs(cx - lastReportedCx) > 0.5f || abs(cy - lastReportedCy) > 0.5f) {
            lastReportedCx = cx
            lastReportedCy = cy
            cb(cx, cy)
        }
    }

    private fun animateSlotColor(newColor: Int) {
        if (newColor == targetAccentColor) return
        targetAccentColor = newColor
        slotColorAnim?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            currentAccentColor = newColor
            applySlotDrawable(currentAccentColor, gliderDocked)
            return
        }
        slotColorAnim = ValueAnimator.ofArgb(currentAccentColor, newColor).apply {
            duration = 220L
            interpolator = colorEase
            addUpdateListener {
                currentAccentColor = it.animatedValue as Int
                applySlotDrawable(currentAccentColor, gliderDocked)
            }
            start()
        }
    }

    private fun applySlotDrawable(color: Int, docked: Boolean) {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val fillAlpha = if (docked) 0x1A else 0x0A
        val strokeAlpha = if (docked) 0x58 else 0x38
        slotDrawable.setColor(Color.argb(fillAlpha, r, g, b))
        slotDrawable.setStroke(maxOf(1, dp(1)), Color.argb(strokeAlpha, r, g, b))
    }
}
