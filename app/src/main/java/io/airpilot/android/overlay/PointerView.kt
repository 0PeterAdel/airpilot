package io.airpilot.android.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import io.airpilot.android.R
import kotlin.math.roundToInt

/** Animated floating cursor and tap-pulse visual overlay. Adapted from Joyride (MIT). */
internal class PointerView(context: Context) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val glide = PathInterpolator(0.2f, 0f, 0.15f, 1f)
    private var destination: PointF? = null
    private var available = false
    private var greeting: BannerView? = null
    private var greetingPending = false
    private var connecting = false

    private val cursor = ImageView(context).apply {
        setImageResource(R.drawable.ic_cursor)
        setLayerType(
            LAYER_TYPE_SOFTWARE,
            Paint().apply { setShadowLayer(2.5f * d, 0f, 1f * d, 0xaa0f172a.toInt()) },
        )
    }

    private val idle = CursorIdle()
    private val rocking = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = CursorIdle.PERIOD_MS
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { cursor.rotation = idle.angle(it.currentPlayTime) }
    }

    private val pulse = object : View(context) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        override fun onDraw(canvas: Canvas) {
            pen.color = 0xbb0f172a.toInt()
            pen.strokeWidth = 5 * d
            canvas.drawCircle(width / 2f, height / 2f, 24 * d, pen)
            pen.color = 0xff38bdf8.toInt()
            pen.strokeWidth = 3 * d
            canvas.drawCircle(width / 2f, height / 2f, 24 * d, pen)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        clipChildren = false
        layoutDirection = LAYOUT_DIRECTION_LTR
        addView(pulse, (56 * d).toInt(), (56 * d).toInt())
        addView(cursor, (38 * d).toInt(), (38 * d).toInt())
        cursor.pivotX = 4 * d
        cursor.pivotY = 4 * d
        targetChanged(false)
    }

    private fun prepareBubble() {
        if (greeting != null) return
        greeting = BannerView(context, GREETING_MS, besideCursor = true).apply {
            translationZ = -1f
        }
        addView(
            greeting,
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                rightMargin = (12 * d).roundToInt()
            },
        )
    }

    fun connecting() {
        prepareBubble()
        connecting = true
        greetingPending = true
        showIfReady()
    }

    fun greet() {
        prepareBubble()
        connecting = false
        greetingPending = true
        if (!available) targetChanged(false) else showIfReady()
    }

    fun finishConnecting() {
        connecting = false
        dismissGreeting()
        if (!available) targetChanged(false)
    }

    fun dismissGreeting() {
        greetingPending = false
        greeting?.fadeOut()
    }

    fun targetChanged(available: Boolean) {
        this.available = available
        pulse.animate().cancel()
        pulse.alpha = 0f
        if (available || connecting) {
            showIfReady()
        } else {
            greeting?.dismiss()
            cursor.animate().cancel()
            cursor.alpha = 0f
            stopIdle()
        }
    }

    private fun stopIdle() {
        rocking.cancel()
        cursor.rotation = 0f
        idle.reset()
    }

    override fun onDetachedFromWindow() {
        stopIdle()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw > 0 && oldh > 0) {
            cursor.animate().cancel()
            cursor.alpha = 0f
            destination = null
        }
        showIfReady()
    }

    private fun showIfReady() {
        if ((!available && !connecting) || width == 0 || height == 0) return
        if (cursor.alpha == 0f) {
            val startX = width * 0.38f
            val startY = height / 3f
            move(destination?.x ?: startX, destination?.y ?: startY, press = false, travelMs = 0L)
        }
        val bubble = greeting ?: return
        if (!isAttachedToWindow) return
        if (!rocking.isStarted && ValueAnimator.areAnimatorsEnabled()) rocking.start()
        if (!greetingPending) return
        if (isInLayout) {
            post { showIfReady() }
            return
        }
        val params = bubble.layoutParams as LayoutParams
        params.leftMargin = (cursor.x + cursor.width + 8 * d).roundToInt()
        params.topMargin = cursor.y.roundToInt()
        val text = if (connecting) R.string.connecting else R.string.voice_greeting
        greetingPending = !bubble.show(context.getString(text), persistent = connecting)
    }

    fun point(x: Float, y: Float, press: Boolean = false, travelMs: Long = 100L) {
        if (!available) return
        dismissGreeting()
        move(x, y, press, travelMs)
    }

    private fun move(x: Float, y: Float, press: Boolean, travelMs: Long) {
        val moved = destination?.equals(x, y) != true
        if (moved) destination = PointF(x, y)
        if (width == 0 || height == 0) return
        if (rocking.isStarted && (moved || press)) {
            idle.move(rocking.currentPlayTime, if (press) maxOf(travelMs, PRESS_MS) else travelMs)
        }
        val left = x - cursor.pivotX
        val top = y - cursor.pivotY
        val sx = if (x + 38 * d > width) -1f else 1f
        val sy = if (y + 38 * d > height) -1f else 1f
        if (moved || cursor.alpha == 0f) {
            cursor.animate().cancel()
            cursor.scaleX = sx
            cursor.scaleY = sy
            if (cursor.alpha == 0f) {
                cursor.translationX = left
                cursor.translationY = top
                cursor.alpha = 1f
            } else {
                cursor.animate().translationX(left).translationY(top)
                    .setDuration(travelMs).setInterpolator(glide).start()
            }
        }
        if (!press) return
        pulse.animate().cancel()
        pulse.translationX = x - 28 * d
        pulse.translationY = y - 28 * d
        pulse.alpha = 1f
        pulse.scaleX = 0.25f
        pulse.scaleY = 0.25f
        pulse.animate().scaleX(1f).scaleY(1f).alpha(0f).setDuration(300).start()
        cursor.scaleX = sx * 0.82f
        cursor.scaleY = sy * 0.74f
        cursor.animate().scaleX(sx).scaleY(sy).setDuration(PRESS_MS)
            .setInterpolator(OvershootInterpolator(2f)).start()
    }

    private companion object {
        const val GREETING_MS = 2800L
        const val PRESS_MS = 180L
    }
}
