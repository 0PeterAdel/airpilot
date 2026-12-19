package io.airpilot.android.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal object UiKit {
    const val BG = 0xff0b0f17.toInt()
    const val SURFACE = 0xff141b29.toInt()
    const val SURFACE_ALT = 0xff1c2638.toInt()
    const val BORDER = 0xff263248.toInt()
    const val ACCENT = 0xff38bdf8.toInt()
    const val GREEN = 0xff22c55e.toInt()
    const val AMBER = 0xfff59e0b.toInt()
    const val DANGER = 0xffef4444.toInt()
    const val TEXT = 0xfff8fafc.toInt()
    const val MUTED = 0xff94a3b8.toInt()

    fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density).roundToInt()

    fun applySystemBarPadding(scrollView: android.view.View, content: android.view.View, basePadDp: Int = 18) {
        val base = dp(scrollView.context, basePadDp)
        scrollView.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout() or
                    android.view.WindowInsets.Type.ime(),
            )
            content.setPadding(
                base + bars.left,
                base + bars.top,
                base + bars.right,
                base * 2 + bars.bottom,
            )
            insets
        }
    }

    fun roundedBg(ctx: Context, fill: Int, radiusDp: Int = 14, strokeColor: Int = BORDER): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (strokeColor != 0) setStroke(maxOf(1, dp(ctx, 1)), strokeColor)
        }

    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(ctx, SURFACE, 16)
        setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 12)
        }
    }

    fun sectionTitle(ctx: Context, label: String): TextView = TextView(ctx).apply {
        text = label
        setTextColor(TEXT)
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(0, 0, 0, dp(ctx, 6))
    }

    fun caption(ctx: Context, label: String): TextView = TextView(ctx).apply {
        text = label
        setTextColor(MUTED)
        textSize = 13f
    }

    fun field(ctx: Context, hintText: String, password: Boolean = false): EditText = EditText(ctx).apply {
        hint = hintText
        setHintTextColor(0xff64748b.toInt())
        setTextColor(TEXT)
        textSize = 14f
        background = roundedBg(ctx, SURFACE_ALT, 10)
        setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        isSingleLine = true
        if (password) {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(ctx, 4)
            bottomMargin = dp(ctx, 10)
        }
    }

    fun actionButton(ctx: Context, label: String, fill: Int, textColor: Int = Color.BLACK): Button =
        Button(ctx).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(textColor)
            background = roundedBg(ctx, fill, 12, strokeColor = 0)
            setPadding(dp(ctx, 16), dp(ctx, 11), dp(ctx, 16), dp(ctx, 11))
        }
}
