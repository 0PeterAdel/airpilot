// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import io.airpilot.android.R
import kotlin.math.sin

/**
 * AirPilot's original floating cyan glider cursor with expanding ripple feedback on taps.
 */
internal class PointerView(context: Context) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val cursorCanvas = GliderCanvas(context)
    private val greetingChip = BannerView(context, displayDurationMs = 4500L, compact = true)

    private var anchorX = 0f
    private var anchorY = 0f
    private var active = false
    private var positioned = false
    private var floatPhase = 0f

    private val floatAnim = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
        duration = 3200L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            floatPhase = it.animatedValue as Float
            if (active && positioned) {
                cursorCanvas.translationY = anchorY + sin(floatPhase.toDouble()).toFloat() * 4f * density
            }
        }
    }

    init {
        clipChildren = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(cursorCanvas, LayoutParams((72 * density).toInt(), (72 * density).toInt()))
        addView(greetingChip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        cursorCanvas.visibility = View.INVISIBLE
    }

    fun connecting() {
        active = true
        centerInParent()
        cursorCanvas.visibility = View.VISIBLE
        cursorCanvas.alpha = 0.85f
        if (ValueAnimator.areAnimatorsEnabled() && !floatAnim.isRunning) floatAnim.start()
    }

    fun finishConnecting() {
        cursorCanvas.alpha = 1f
    }

    fun greet() {
        finishConnecting()
        centerInParent()
        greetingChip.x = (anchorX + 34f * density).coerceAtMost((width - 200 * density).coerceAtLeast(16f))
        greetingChip.y = (anchorY - 6f * density).coerceAtLeast(24f * density)
        greetingChip.show(context.getString(R.string.voice_greeting))
    }

    fun dismissGreeting() {
        greetingChip.dismiss()
    }

    fun targetChanged(available: Boolean) {
        active = available
        if (!available) {
            floatAnim.cancel()
            cursorCanvas.visibility = View.INVISIBLE
            greetingChip.dismiss()
        } else {
            cursorCanvas.visibility = View.VISIBLE
            if (ValueAnimator.areAnimatorsEnabled() && !floatAnim.isRunning) floatAnim.start()
        }
    }

    fun point(x: Float, y: Float, press: Boolean, travelMs: Long = 110L) {
        dismissGreeting()
        active = true
        positioned = true
        anchorX = x - 12f * density
        anchorY = y - 12f * density
        cursorCanvas.visibility = View.VISIBLE
        cursorCanvas.animate()
            .x(anchorX)
            .y(anchorY)
            .setDuration(travelMs.coerceIn(60L, 600L))
            .setInterpolator(DecelerateInterpolator())
            .start()
        if (press) cursorCanvas.triggerRipple()
    }

    override fun onDetachedFromWindow() {
        floatAnim.cancel()
        cursorCanvas.cancelRipple()
        super.onDetachedFromWindow()
    }

    private fun centerInParent() {
        val cx = if (width > 0) width / 2f else resources.displayMetrics.widthPixels / 2f
        val cy = if (height > 0) height * 0.42f else resources.displayMetrics.heightPixels * 0.42f
        anchorX = cx - 12f * density
        anchorY = cy - 12f * density
        positioned = true
        cursorCanvas.x = anchorX
        cursorCanvas.y = anchorY
    }

    private inner class GliderCanvas(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private var rippleProgress = 1f
        private var rippleAnim: ValueAnimator? = null

        fun triggerRipple() {
            rippleAnim?.cancel()
            if (!ValueAnimator.areAnimatorsEnabled()) return
            rippleAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    rippleProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun cancelRipple() {
            rippleAnim?.cancel()
        }

        override fun onDraw(canvas: Canvas) {
            val tipX = 12f * density
            val tipY = 12f * density

            if (rippleProgress < 1f) {
                val radius = (6f + rippleProgress * 28f) * density
                val alpha = ((1f - rippleProgress) * 200).toInt().coerceIn(0, 255)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.2f * density
                paint.color = Color.argb(alpha, 34, 211, 238)
                canvas.drawCircle(tipX, tipY, radius, paint)
            }

            val s = 22f * density
            path.reset()
            path.moveTo(tipX, tipY)
            path.lineTo(tipX + s * 0.96f, tipY + s * 0.42f)
            path.lineTo(tipX + s * 0.48f, tipY + s * 0.56f)
            path.lineTo(tipX + s * 0.34f, tipY + s * 1.0f)
            path.close()

            paint.style = Paint.Style.FILL
            paint.color = 0xff22d3ee.toInt()
            canvas.drawPath(path, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.6f * density
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = Color.WHITE
            canvas.drawPath(path, paint)
        }
    }
}
