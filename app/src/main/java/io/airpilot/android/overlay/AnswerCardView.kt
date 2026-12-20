// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.airpilot.android.R
import kotlin.math.roundToInt

/**
 * Opt-in draggable Dark OLED Answer Card overlay.
 * Allows users to read multi-line answers/translations, drag the card vertically
 * out of the way, copy the text with one tap, or dismiss it immediately.
 */
internal class AnswerCardView(
    context: Context,
    private val onDragDeltaY: (Int) -> Unit,
    private val onDismissRequested: () -> Unit,
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun px(dp: Int): Int = (dp * density).roundToInt()

    private val titleView = TextView(context).apply {
        setTextColor(0xff22d3ee.toInt())
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        maxLines = 1
    }

    private val bodyView = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 14.5f
        setLineSpacing(px(3).toFloat(), 1f)
    }

    private var currentBody: String = ""
    private var lastTouchRawY = 0f

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(0xee0c1017.toInt())
            cornerRadius = px(20).toFloat()
            setStroke(maxOf(1, px(1)), 0x5522d3ee)
        }
        setPadding(px(16), px(10), px(16), px(14))

        // Drag handle bar (touch & drag vertically)
        val handleWrap = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            setPadding(0, px(2), 0, px(10))
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastTouchRawY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = (event.rawY - lastTouchRawY).roundToInt()
                        if (dy != 0) {
                            lastTouchRawY = event.rawY
                            onDragDeltaY(dy)
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        handleWrap.addView(
            View(context).apply {
                background = GradientDrawable().apply {
                    setColor(0x55ffffff)
                    cornerRadius = px(99).toFloat()
                }
            },
            LayoutParams(px(38), px(4)),
        )
        addView(handleWrap, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Header row: icon + title + Copy + Close
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_cursor)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LayoutParams(px(16), px(16)).apply { marginEnd = px(8) },
        )
        header.addView(titleView, LayoutParams(0, WRAP_CONTENT, 1f))

        val copyBtn = TextView(context).apply {
            text = context.getString(R.string.answer_card_copy)
            setTextColor(0xff22d3ee.toInt())
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(0x2222d3ee)
                cornerRadius = px(999).toFloat()
            }
            setPadding(px(10), px(4), px(10), px(4))
            setOnClickListener { copyCurrentText() }
        }
        header.addView(copyBtn, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(8) })

        val closeBtn = TextView(context).apply {
            text = "×"
            setTextColor(0xb3ffffff.toInt())
            textSize = 18f
            gravity = Gravity.CENTER
            contentDescription = context.getString(R.string.answer_card_close)
            background = GradientDrawable().apply {
                setColor(0x1affffff)
                cornerRadius = px(999).toFloat()
            }
            setOnClickListener { onDismissRequested() }
        }
        header.addView(closeBtn, LayoutParams(px(28), px(28)))
        addView(header, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Scrollable answer body (capped height so screen stays usable)
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(
                bodyView,
                LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = px(8)
                },
            )
        }
        addView(scroll, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun setContent(title: String, body: String) {
        currentBody = body.trim()
        titleView.text = title.trim().ifEmpty { context.getString(R.string.app_name) }
        bodyView.text = currentBody
        bodyView.maxLines = 8
    }

    private fun copyCurrentText() {
        if (currentBody.isEmpty()) return
        runCatching {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("AirPilot Answer", currentBody))
            Toast.makeText(context, context.getString(R.string.answer_card_copied), Toast.LENGTH_SHORT).show()
        }
    }
}
