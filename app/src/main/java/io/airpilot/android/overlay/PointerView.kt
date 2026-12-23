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
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import io.airpilot.android.R
import kotlin.math.sin

/**
 * AirPilot's floating cyan glider cursor with expanding ripple feedback on taps,
 * smooth drag glide on swipes, and automatic bottom-right idle parking so it never
 * blocks the middle of the user's screen.
 */
internal class PointerView(context: Context) : FrameLayout(context) {
    companion object {
        internal const val IDLE_PARK_DELAY_MS = 900L

        internal fun computeDockPosition(
            screenWidth: Int,
            screenHeight: Int,
            density: Float,
        ): Pair<Float, Float> {
            val x = (screenWidth - 56f * density).coerceAtLeast(16f * density)
            val y = (screenHeight - 118f * density).coerceAtLeast(96f * density)
            return x to y
        }
    }

    private val density = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cursorCanvas = GliderCanvas(context)
    private val greetingChip = BannerView(context, displayDurationMs = 4500L, compact = true)

    private var anchorX = 0f
    private var anchorY = 0f
    private var active = false
    private var parked = false
    private var floatPhase = 0f

    private val parkRunnable = Runnable {
        if (active) parkAtDock(animate = true)
    }

    private val floatAnim = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
        duration = 3200L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            floatPhase = it.animatedValue as Float
            if (active && parked) {
                cursorCanvas.translationY = sin(floatPhase.toDouble()).toFloat() * 3f * density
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
        parkAtDock(animate = false)
        cursorCanvas.visibility = View.VISIBLE
        cursorCanvas.alpha = 0.72f
    }

    fun finishConnecting() {
        cursorCanvas.alpha = if (parked) 0.75f else 1f
    }

    fun greet() {
        finishConnecting()
        parkAtDock(animate = false)
        val screenW = if (width > 0) width else resources.displayMetrics.widthPixels
        val chipW = (180f * density).coerceAtMost((screenW - 32f * density).coerceAtLeast(100f))
        greetingChip.x = (anchorX - chipW - 10f * density).coerceAtLeast(16f * density)
        greetingChip.y = (anchorY - 6f * density).coerceAtLeast(64f * density)
        greetingChip.show(context.getString(R.string.voice_greeting))
    }

    fun dismissGreeting() {
        greetingChip.dismiss()
    }

    fun targetChanged(available: Boolean) {
        active = available
        if (!available) {
            mainHandler.removeCallbacks(parkRunnable)
            floatAnim.cancel()
            cursorCanvas.animate().cancel()
            cursorCanvas.visibility = View.INVISIBLE
            greetingChip.dismiss()
        } else {
            cursorCanvas.visibility = View.VISIBLE
            if (parked && ValueAnimator.areAnimatorsEnabled() && !floatAnim.isRunning) {
                floatAnim.start()
            }
        }
    }

    fun point(x: Float, y: Float, press: Boolean, travelMs: Long = 110L) {
        dismissGreeting()
        mainHandler.removeCallbacks(parkRunnable)
        floatAnim.cancel()
        cursorCanvas.animate().cancel()
        cursorCanvas.translationY = 0f

        active = true
        parked = false
        anchorX = x - 12f * density
        anchorY = y - 12f * density
        cursorCanvas.visibility = View.VISIBLE
        cursorCanvas.alpha = 1f
        cursorCanvas.animate()
            .x(anchorX)
            .y(anchorY)
            .alpha(1f)
            .setDuration(travelMs.coerceIn(60L, 600L))
            .setInterpolator(DecelerateInterpolator())
            .start()
        if (press) cursorCanvas.triggerRipple()
        scheduleIdlePark(travelMs.coerceIn(60L, 600L) + IDLE_PARK_DELAY_MS)
    }

    fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float, durationMs: Long = 200L) {
        dismissGreeting()
        mainHandler.removeCallbacks(parkRunnable)
        floatAnim.cancel()
        cursorCanvas.animate().cancel()
        cursorCanvas.translationY = 0f

        active = true
        parked = false
        val sx = fromX - 12f * density
        val sy = fromY - 12f * density
        val ex = toX - 12f * density
        val ey = toY - 12f * density
        val dragDur = durationMs.coerceIn(80L, 1200L)
        anchorX = ex
        anchorY = ey
        cursorCanvas.visibility = View.VISIBLE
        cursorCanvas.alpha = 1f
        cursorCanvas.animate()
            .x(sx)
            .y(sy)
            .alpha(1f)
            .setDuration(70L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (!active) return@withEndAction
                cursorCanvas.triggerRipple()
                cursorCanvas.animate()
                    .x(ex)
                    .y(ey)
                    .setDuration(dragDur)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            .start()
        scheduleIdlePark(70L + dragDur + IDLE_PARK_DELAY_MS)
    }

    private fun scheduleIdlePark(delayMs: Long) {
        mainHandler.removeCallbacks(parkRunnable)
        mainHandler.postDelayed(parkRunnable, delayMs)
    }

    private fun parkAtDock(animate: Boolean) {
        val sw = if (width > 0) width else resources.displayMetrics.widthPixels
        val sh = if (height > 0) height else resources.displayMetrics.heightPixels
        val (dx, dy) = computeDockPosition(sw, sh, density)
        anchorX = dx - 12f * density
        anchorY = dy - 12f * density
        parked = true
        cursorCanvas.animate().cancel()
        cursorCanvas.translationY = 0f
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            cursorCanvas.animate()
                .x(anchorX)
                .y(anchorY)
                .alpha(0.75f)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    if (active && parked && !floatAnim.isRunning) floatAnim.start()
                }
                .start()
        } else {
            cursorCanvas.x = anchorX
            cursorCanvas.y = anchorY
            cursorCanvas.alpha = 0.75f
            if (active && ValueAnimator.areAnimatorsEnabled() && !floatAnim.isRunning) {
                floatAnim.start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(parkRunnable)
        floatAnim.cancel()
        cursorCanvas.animate().cancel()
        cursorCanvas.cancelRipple()
        super.onDetachedFromWindow()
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
