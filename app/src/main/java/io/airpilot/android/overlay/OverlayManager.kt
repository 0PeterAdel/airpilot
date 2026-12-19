package io.airpilot.android.overlay

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
import android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
import android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
import android.widget.FrameLayout
import android.widget.TextView
import io.airpilot.android.R
import io.airpilot.android.service.ControlAccessibilityService
import kotlin.math.roundToInt

/**
 * Coordinates AirPilot's Accessibility overlay windows:
 * floating HUD pill (touchable Stop button), cyan glider cursor, highlight ink rings,
 * transient reply capsule, and confirmation card.
 */
class OverlayManager(
    private val service: ControlAccessibilityService,
    announcementMs: Long = 3500L,
    private val onStopRequested: () -> Unit = {},
) : AutoCloseable {
    private val windowMgr = service.getSystemService(WindowManager::class.java)!!
    private val density = service.resources.displayMetrics.density
    private fun px(dp: Int): Int = (dp * density).roundToInt()

    private val safeTop = windowMgr.maximumWindowMetrics.windowInsets
        .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
        .top

    private val inkCanvas = InkView(service)
    private val cursorOverlay = PointerView(service)
    private val statusBanner = BannerView(service, displayDurationMs = announcementMs)
    private val floatingPill = FloatingHudPill(service, onStopRequested)
    val confirm = ConfirmOverlay(service)

    private val passthroughRoot = FrameLayout(service).apply {
        clipChildren = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(inkCanvas, MATCH_PARENT, MATCH_PARENT)
        addView(cursorOverlay, MATCH_PARENT, MATCH_PARENT)
        addView(
            statusBanner,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(px(16), safeTop + px(58), px(16), px(48))
            },
        )
    }

    init {
        cursorOverlay.connecting()
        windowMgr.addView(passthroughRoot, makeParams(MATCH_PARENT, MATCH_PARENT, FLAG_NOT_TOUCHABLE or FLAG_KEEP_SCREEN_ON))
        windowMgr.addView(
            floatingPill,
            makeParams(WRAP_CONTENT, WRAP_CONTENT, 0).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = safeTop + px(8)
            },
        )
    }

    fun setPillState(label: String, accentColor: Int = 0xff22d3ee.toInt()) {
        floatingPill.setState(label, accentColor)
    }

    fun connected(voice: Boolean) {
        if (voice) cursorOverlay.greet() else cursorOverlay.finishConnecting()
    }

    fun announce(message: String): Boolean =
        statusBanner.show(message).also { shown ->
            if (shown) cursorOverlay.dismissGreeting()
        }

    fun highlight(x: Float, y: Float, radius: Float = 36f, label: String = "", colorHex: String = "#22D3EE"): Boolean {
        if (!passthroughRoot.isAttachedToWindow) return false
        return inkCanvas.addHighlight(x, y, radius, label, colorHex).also { shown ->
            if (shown) cursorOverlay.dismissGreeting()
        }
    }

    fun clearInk() {
        inkCanvas.clear()
        statusBanner.dismiss()
    }

    fun point(x: Float, y: Float, press: Boolean, travelMs: Long = 110L) {
        cursorOverlay.point(x, y, press, travelMs)
    }

    fun targetChanged(available: Boolean) {
        inkCanvas.clear()
        statusBanner.dismiss()
        cursorOverlay.targetChanged(available)
    }

    fun showEndPill(message: String): Boolean {
        if (ControlAccessibilityService.instance !== service || passthroughRoot.parent == null) return false
        close()
        val glider = service.getDrawable(R.drawable.ic_cursor)?.apply { setBounds(0, 0, px(18), px(18)) }
        val pill = TextView(service).apply {
            text = message
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0xe60c1017.toInt())
                cornerRadius = px(999).toFloat()
                setStroke(maxOf(1, px(1)), 0x33ffffff)
            }
            if (glider != null) setCompoundDrawables(glider, null, null, null)
            compoundDrawablePadding = px(8)
            setPadding(px(16), px(9), px(16), px(9))
        }
        windowMgr.addView(
            pill,
            makeParams(WRAP_CONTENT, WRAP_CONTENT, FLAG_NOT_TOUCHABLE).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = safeTop + px(8)
            },
        )
        service.keepEndPill(pill, 4200L)
        return true
    }

    override fun close() {
        confirm.dismiss()
        VoiceLevels.reset()
        targetChanged(false)
        if (floatingPill.parent != null) {
            runCatching { windowMgr.removeViewImmediate(floatingPill) }
        }
        if (passthroughRoot.parent != null) {
            runCatching { windowMgr.removeViewImmediate(passthroughRoot) }
        }
    }

    private fun makeParams(w: Int, h: Int, extraFlags: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            w,
            h,
            TYPE_ACCESSIBILITY_OVERLAY,
            FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN or extraFlags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
}
