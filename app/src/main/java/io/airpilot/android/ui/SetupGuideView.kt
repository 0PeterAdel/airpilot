// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator
import io.airpilot.android.R

/** Two-frame illustrations only. The user changes each setting in Android. */
internal class SetupGuideView(context: Context, private val stage: SetupStage) : View(context) {
    constructor(context: Context) : this(context, SetupStage.ACCESS)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val metrics = Paint.FontMetrics()
    private val clipPath = Path()

    private val appName = context.getString(R.string.app_name)
    private val controls = context.getString(R.string.controls_name)
    private val infoLabel = context.getString(R.string.guide_app_info)
    private val allowLabel = context.getString(R.string.guide_allow_restricted)
    private val accessLabel = context.getString(R.string.guide_accessibility)
    private val installedLabel = context.getString(R.string.guide_installed_apps)
    private val offLabel = context.getString(R.string.guide_off)
    private val onLabel = context.getString(R.string.guide_on)
    private val batteryTitle = context.getString(R.string.guide_battery_title)
    private val saverLabel = context.getString(R.string.guide_battery_saver)
    private val unrestrictedLabel = context.getString(R.string.guide_battery_unrestricted)
    private val caption = context.getString(
        when (stage) {
            SetupStage.APP_INFO -> R.string.guide_step_info
            SetupStage.KEEP_ALIVE -> R.string.guide_step_battery
            else -> R.string.guide_step_access
        },
    )
    private val appIcon = context.getDrawable(R.drawable.ic_cursor)

    private var progress = 1.75f
    private val animator = ValueAnimator.ofFloat(0f, 2f).apply {
        duration = 4_000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            progress = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && ValueAnimator.areAnimatorsEnabled()) {
            if (!animator.isRunning) animator.start()
        } else {
            animator.cancel()
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val scale = minOf(w / 340f, h / 236f)
        val step = progress.toInt().coerceIn(0, 1)
        val phase = progress - step

        canvas.save()
        canvas.translate((w - 340f * scale) / 2f, (h - 236f * scale) / 2f)
        canvas.scale(scale, scale)

        clipPath.reset()
        clipPath.addRoundRect(0f, 0f, 340f, 204f, 22f, 22f, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawColor(0xff111318.toInt())

        when {
            stage == SetupStage.KEEP_ALIVE -> drawBattery(canvas, unrestricted = step == 1, phase = phase)
            stage == SetupStage.APP_INFO -> drawAppInfo(canvas, showMenu = step == 1, phase = phase)
            step == 0 -> drawAccessibilityList(canvas, phase = phase)
            else -> drawToggleRow(canvas, phase = phase)
        }
        canvas.restore()

        // Outer hairline border
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.color = 0x26ffffff
        canvas.drawRoundRect(0f, 0f, 340f, 204f, 22f, 22f, paint)
        paint.style = Paint.Style.FILL

        // Bottom caption + step dots
        drawLabel(canvas, caption, 16f, 224f, 12.5f, 0xffa1a8b3.toInt(), bold = false)
        for (i in 0 until 2) {
            paint.color = if (i == step) 0xff22d3ee.toInt() else 0x55a1a8b3
            canvas.drawCircle(302f + i * 14f, 224f, 3.2f, paint)
        }

        canvas.restore()
    }

    private fun drawAppInfo(c: Canvas, showMenu: Boolean, phase: Float) {
        drawHeader(c, infoLabel, showOverflow = true)
        appIcon?.setBounds(24, 62, 54, 92)
        appIcon?.draw(c)
        drawLabel(c, appName, 68f, 71f, 16f, Color.WHITE, bold = true)
        drawLabel(c, infoLabel, 68f, 90f, 12f, 0xffa1a8b3.toInt(), false)

        if (!showMenu) {
            drawPulse(c, 310f, 28f, phase)
        } else {
            paint.color = 0xff1f2430.toInt()
            c.drawRoundRect(126f, 14f, 326f, 56f, 14f, 14f, paint)
            drawLabel(c, allowLabel, 142f, 35f, 12.5f, Color.WHITE, false)
            drawPulse(c, 304f, 35f, phase)
        }
    }

    private fun drawBattery(c: Canvas, unrestricted: Boolean, phase: Float) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val blue = 0xff60a5fa.toInt()
        val checkX = if (rtl) 43f else 297f
        val checkY = if (unrestricted) 120f else 169f
        paint.color = 0xff242424.toInt()
        c.drawRoundRect(14f, 48f, 326f, 87f, 13f, 13f, paint)
        c.drawRoundRect(14f, 96f, 326f, 193f, 16f, 16f, paint)
        val iconX = if (rtl) 284 else 26
        appIcon?.setBounds(iconX, 54, iconX + 27, 81)
        appIcon?.draw(c)

        paint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        val labelX = if (rtl) 310f else 30f
        drawLabel(c, batteryTitle, labelX, 25f, 17f, Color.WHITE, true)
        drawLabel(c, appName, if (rtl) 274f else 66f, 68f, 14f, Color.WHITE, true)
        drawLabel(c, unrestrictedLabel, labelX, 120f, 14f, if (unrestricted) blue else Color.WHITE, true)
        drawLabel(c, saverLabel, labelX, 169f, 14f, if (unrestricted) Color.WHITE else blue, true)
        paint.textAlign = Paint.Align.LEFT

        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 3.2f
        paint.color = blue
        c.drawLine(checkX - 7f, checkY, checkX - 2f, checkY + 5f, paint)
        c.drawLine(checkX - 2f, checkY + 5f, checkX + 8f, checkY - 6f, paint)
        drawPulse(c, checkX, 120f, phase)
    }

    private fun drawAccessibilityList(c: Canvas, phase: Float) {
        drawHeader(c, accessLabel, showOverflow = false)
        paint.color = 0xff181c24.toInt()
        c.drawRoundRect(16f, 64f, 324f, 126f, 16f, 16f, paint)
        drawLabel(c, installedLabel, 32f, 87f, 14.5f, Color.WHITE, bold = true)
        drawLabel(c, controls, 32f, 108f, 12.5f, 0xff22d3ee.toInt(), false)
        drawPulse(c, 294f, 95f, phase)
    }

    private fun drawToggleRow(c: Canvas, phase: Float) {
        drawHeader(c, controls, showOverflow = false)
        paint.color = 0xff181c24.toInt()
        c.drawRoundRect(16f, 68f, 324f, 128f, 18f, 18f, paint)
        val slide = (phase * 1.4f).coerceIn(0f, 1f)
        drawLabel(c, if (slide > 0.5f) onLabel else offLabel, 32f, 98f, 15f, Color.WHITE, bold = false)
        val trackColor = if (slide > 0.5f) 0xff3b82f6.toInt() else 0xff4b5563.toInt()
        paint.color = trackColor
        c.drawRoundRect(268f, 86f, 308f, 110f, 12f, 12f, paint)
        paint.color = Color.WHITE
        c.drawCircle(280f + slide * 16f, 98f, 8.5f, paint)
        drawPulse(c, 288f, 98f, phase)
    }

    private fun drawHeader(c: Canvas, title: String, showOverflow: Boolean) {
        paint.color = Color.WHITE
        paint.strokeWidth = 2f
        paint.strokeCap = Paint.Cap.ROUND
        c.drawLine(30f, 20f, 22f, 28f, paint)
        c.drawLine(22f, 28f, 30f, 36f, paint)
        drawLabel(c, title, 46f, 28f, 16f, Color.WHITE, bold = true)
        if (showOverflow) {
            for (i in -1..1) c.drawCircle(310f, 28f + i * 6f, 1.8f, paint)
        }
    }

    private fun drawPulse(c: Canvas, cx: Float, cy: Float, phase: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = 0xff22d3ee.toInt()
        paint.alpha = ((1f - phase) * 230).toInt().coerceIn(0, 255)
        c.drawCircle(cx, cy, 8f + phase * 18f, paint)
        paint.style = Paint.Style.FILL
        paint.alpha = ((1f - phase) * 70).toInt().coerceIn(0, 255)
        c.drawCircle(cx, cy, 8f + phase * 18f, paint)
        paint.alpha = 255
    }

    private fun drawLabel(c: Canvas, text: String, x: Float, cy: Float, size: Float, color: Int, bold: Boolean) {
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = size
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.getFontMetrics(metrics)
        c.drawText(text, x, cy - (metrics.ascent + metrics.descent) / 2f, paint)
    }
}
