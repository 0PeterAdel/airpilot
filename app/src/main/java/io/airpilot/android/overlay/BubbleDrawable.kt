package io.airpilot.android.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.graphics.drawable.shapes.Shape
import kotlin.math.roundToInt

/** Rounded pill/card background shared by overlay banners and ink captions. Adapted from Joyride (MIT). */
internal class BubbleDrawable(density: Float, text: Paint) : ShapeDrawable(RectShape()) {
    companion object {
        const val TEXT_SIZE = 16f
        val typeface: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val unit = maxOf(density, text.textSize / TEXT_SIZE)
    val side = (12 * unit).roundToInt()
    val lineGap = (text.textSize * 19 / TEXT_SIZE).roundToInt() - text.getFontMetricsInt(null)
    private val vertical = (8 * unit).roundToInt()
    val top = vertical + Math.floorDiv(lineGap, 2)
    val bottom = 2 * vertical + lineGap - top
    var cornerRadius = 0f
        private set

    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x33ffffff
    }

    init {
        paint.color = 0xf20f172a.toInt()
        paint.setShadowLayer(8 * density, 0f, 4 * density, 0x44000000)
        setPadding(side, top, side, bottom)
    }

    fun fit(lines: Int, height: Int) {
        cornerRadius = if (lines == 1) height / 2f else minOf(22 * unit, height / 3f)
    }

    override fun onDraw(shape: Shape, canvas: Canvas, paint: Paint) {
        canvas.drawRoundRect(0f, 0f, shape.width, shape.height, cornerRadius, cornerRadius, paint)
        val r = cornerRadius + 0.5f
        canvas.drawRoundRect(-0.5f, -0.5f, shape.width + 0.5f, shape.height + 0.5f, r, r, outline)
    }
}
