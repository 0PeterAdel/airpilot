package io.airpilot.android.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Transparent annotation canvas for highlighting targets, arrows, or labels on screen. */
/**
 * Renders animated highlight rings and short on-screen captions over target elements.
 * Adapted from Joyride `kernel/service` (MIT License; see THIRD_PARTY_NOTICES.md).
 */
internal class InkView(
    context: Context,
    supersededMs: Long = InkMarks.DEFAULT_SUPERSEDED_MS,
    private val clock: () -> Long = SystemClock::uptimeMillis,
) : View(context) {
    private val marks = InkMarks<(Canvas) -> Unit>(supersededMs)
    private val d = resources.displayMetrics.density
    private val safeTop = 40 * d
    private val expiry = Runnable { prune() }

    fun clear() {
        removeCallbacks(expiry)
        if (!marks.clear()) return
        invalidate()
    }

    private fun prune() {
        val removed = marks.prune(clock())
        scheduleExpiry()
        if (removed) invalidate()
    }

    private fun scheduleExpiry() {
        removeCallbacks(expiry)
        val next = marks.nextExpiry() ?: return
        postDelayed(expiry, (next - clock()).coerceAtLeast(1L))
    }

    fun addHighlight(x: Float, y: Float, radius: Float = 36f, label: String = "", colorHex: String = "#38BDF8"): Boolean {
        if (width <= 0 || height <= safeTop) return false
        val tint = runCatching { Color.parseColor(colorHex) }.getOrDefault(0xff38bdf8.toInt())
        val cx = x.coerceIn(0f, width.toFloat())
        val cy = y.coerceIn(safeTop, height.toFloat())
        val r = (radius * d).coerceIn(16 * d, 140 * d)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f * d
            color = tint
        }
        val path = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        val now = clock()
        marks.addStroke({ canvas -> canvas.drawPath(path, paint) }, now)
        if (label.isNotBlank()) {
            val (box, drawCaption) = caption(label.take(120), cx, cy - r - 8 * d, Color.WHITE)
            marks.addCaption(drawCaption, box, now)
        }
        scheduleExpiry()
        invalidate()
        return true
    }

    private fun caption(text: String, x: Float, y: Float, tint: Int): Pair<InkMarks.Box, (Canvas) -> Unit> {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 15 * d
            typeface = BubbleDrawable.typeface
            color = tint
        }
        val bubble = BubbleDrawable(d, paint)
        val margin = (8 * d).roundToInt()
        val maxWidth = (width - 2 * (bubble.side + margin)).coerceAtLeast(1)
        val wrap = ceil(Layout.getDesiredWidth(text, paint)).toInt().coerceIn(1, maxWidth)
        val lines = StaticLayout.Builder.obtain(text, 0, text.length, paint, wrap)
            .setIncludePad(false)
            .setLineSpacing(bubble.lineGap.toFloat(), 1f)
            .setMaxLines(4)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        val w = wrap + 2 * bubble.side
        val h = lines.height + bubble.top + bubble.bottom
        val left = (x.roundToInt() - w / 2).coerceIn(margin, (width - w - margin).coerceAtLeast(margin))
        val top = (y.roundToInt() - h).coerceIn(ceil(safeTop).toInt(), (height - h - margin).coerceAtLeast(margin))
        bubble.fit(lines.lineCount, h)
        bubble.setBounds(left, top, left + w, top + h)
        return InkMarks.Box(left, top, left + w, top + h) to { canvas ->
            bubble.draw(canvas)
            canvas.save()
            canvas.translate((left + bubble.side).toFloat(), (top + bubble.top).toFloat())
            lines.draw(canvas)
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.clipRect(0f, safeTop, width.toFloat(), height.toFloat())
        marks.forEach { it(canvas) }
    }
}
