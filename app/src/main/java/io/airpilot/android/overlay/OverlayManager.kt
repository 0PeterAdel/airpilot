package io.airpilot.android.overlay

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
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
 * Manages all visual overlays (cursor, ink, floating HUD pill, status banner, confirmation card).
 * Low-level overlay layer pattern adapted from Joyride `kernel/service` (MIT License; see THIRD_PARTY_NOTICES.md).
 */
class OverlayManager(
    private val service: ControlAccessibilityService,
    announcementMs: Long = 3500L,
    private val onStopRequested: () -> Unit = {},
) : AutoCloseable {
    private val wm = service.getSystemService(WindowManager::class.java)!!
    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).roundToInt()

    private fun layoutParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w,
        h,
        TYPE_ACCESSIBILITY_OVERLAY,
        FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN or flags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private val topInset = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
        android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout(),
    ).top

    private val banner = BannerView(service, announcementMs)
    private val ink = InkView(service)
    private val pointer = PointerView(service)
    private val hudPill = FloatingHudPill(service, onStopRequested)
    val confirm = ConfirmOverlay(service)

    private val layer = FrameLayout(service).apply {
        clipChildren = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(ink, MATCH_PARENT, MATCH_PARENT)
        addView(pointer, MATCH_PARENT, MATCH_PARENT)
        addView(
            banner,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(dp(16), topInset + dp(56), dp(16), dp(48))
            },
        )
    }

    init {
        pointer.connecting()
        wm.addView(layer, layoutParams(MATCH_PARENT, MATCH_PARENT, FLAG_NOT_TOUCHABLE or FLAG_KEEP_SCREEN_ON))
        // Interactive floating pill stays touchable so the red Stop button always works over any app.
        wm.addView(
            hudPill,
            layoutParams(WRAP_CONTENT, WRAP_CONTENT, 0).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topInset + dp(8)
            },
        )
    }

    fun setPillState(label: String, accentColor: Int = 0xff22d3ee.toInt()) {
        hudPill.setState(label, accentColor)
    }

    fun connected(voice: Boolean) {
        if (voice) pointer.greet() else pointer.finishConnecting()
    }

    fun announce(message: String): Boolean =
        banner.show(message).also { if (it) pointer.dismissGreeting() }

    fun highlight(x: Float, y: Float, radius: Float = 36f, label: String = "", colorHex: String = "#38BDF8"): Boolean {
        if (!layer.isAttachedToWindow) return false
        return ink.addHighlight(x, y, radius, label, colorHex).also { if (it) pointer.dismissGreeting() }
    }

    fun clearInk() {
        ink.clear()
        banner.dismiss()
    }

    fun point(x: Float, y: Float, press: Boolean, travelMs: Long = 100L) {
        pointer.point(x, y, press, travelMs)
    }

    fun targetChanged(available: Boolean) {
        ink.clear()
        pointer.targetChanged(available)
        banner.dismiss()
    }

    fun showEndPill(message: String): Boolean {
        if (ControlAccessibilityService.instance !== service || layer.parent == null) return false
        close()
        val icon = service.getDrawable(R.drawable.ic_cursor)?.apply { setBounds(0, 0, dp(18), dp(18)) }
        val notice = TextView(service).apply {
            background = GradientDrawable().apply {
                setColor(0xff0f172a.toInt())
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), 0x44ffffff)
            }
            text = message
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            if (icon != null) setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(7)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        wm.addView(
            notice,
            layoutParams(WRAP_CONTENT, WRAP_CONTENT, FLAG_NOT_TOUCHABLE).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topInset + dp(8)
            },
        )
        service.keepEndPill(notice, 4500L)
        return true
    }

    override fun close() {
        confirm.dismiss()
        VoiceLevels.reset()
        targetChanged(false)
        if (hudPill.parent != null) {
            runCatching { wm.removeViewImmediate(hudPill) }
        }
        if (layer.parent != null) {
            runCatching { wm.removeViewImmediate(layer) }
        }
    }
}
