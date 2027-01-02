// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.input

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.airpilot.android.overlay.OverlayManager
import io.airpilot.android.service.ControlAccessibilityService
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Dispatches rootless Android touch gestures (tap, long press, swipe, drag)
 * synchronized with AirPilot's floating cursor overlay.
 */
class GestureDispatcher(
    private val service: ControlAccessibilityService,
    private val screenBounds: Rect,
    private val overlay: OverlayManager,
) {
    private val main = Handler(Looper.getMainLooper())
    private val activeGestures = AtomicInteger(0)
    @Volatile private var lastGestureEndMs: Long = 0L

    fun isDispatching(): Boolean = activeGestures.get() > 0

    fun isDispatchingOrRecent(graceMs: Long = 220L): Boolean =
        activeGestures.get() > 0 || (android.os.SystemClock.elapsedRealtime() - lastGestureEndMs) <= graceMs

    suspend fun tap(x: Float, y: Float, longPress: Boolean = false): Boolean {
        val clampedX = x.coerceIn(1f, (screenBounds.width() - 2).coerceAtLeast(1).toFloat())
        val clampedY = y.coerceIn(1f, (screenBounds.height() - 2).coerceAtLeast(1).toFloat())
        val duration = if (longPress) android.view.ViewConfiguration.getLongPressTimeout().toLong() + 120L else 65L
        main.post { overlay.point(clampedX, clampedY, press = true, travelMs = 65L) }
        val stroke = StrokeDescription(pathAt(clampedX, clampedY), 0L, duration)
        return dispatchStroke(stroke, label = if (longPress) "long_press(${clampedX.toInt()},${clampedY.toInt()})" else "tap(${clampedX.toInt()},${clampedY.toInt()})")
    }

    suspend fun swipe(fromX: Float, fromY: Float, toX: Float, toY: Float, durationMs: Long = 200L, measured: Boolean = false): Boolean {
        val maxX = (screenBounds.width() - 2).coerceAtLeast(1).toFloat()
        val maxY = (screenBounds.height() - 2).coerceAtLeast(1).toFloat()
        val sx = fromX.coerceIn(1f, maxX)
        val sy = fromY.coerceIn(1f, maxY)
        val ex = toX.coerceIn(1f, maxX)
        val ey = toY.coerceIn(1f, maxY)
        val clampedDuration = durationMs.coerceIn(80L, 1200L)
        main.post { overlay.drag(sx, sy, ex, ey, clampedDuration) }
        val path = pathAt(sx, sy).apply { lineTo(ex, ey) }
        val desc = "swipe(${sx.toInt()},${sy.toInt()}->${ex.toInt()},${ey.toInt()})"
        if (!measured) return dispatchStroke(StrokeDescription(path, 0L, clampedDuration), label = desc)
        // Release at rest so Android's velocity tracker doesn't turn a short scroll into a fling.
        val move = StrokeDescription(path, 0L, clampedDuration, true)
        val hold = move.continueStroke(pathAt(ex, ey), 0L, 110L, false)
        return dispatchStroke(move, hold, label = desc)
    }

    fun moveCursorOnly(x: Float, y: Float) {
        val cx = x.coerceIn(1f, (screenBounds.width() - 2).coerceAtLeast(1).toFloat())
        val cy = y.coerceIn(1f, (screenBounds.height() - 2).coerceAtLeast(1).toFloat())
        main.post { overlay.point(cx, cy, press = false) }
    }

    private fun pathAt(x: Float, y: Float) = Path().apply { moveTo(x, y) }

    private suspend fun dispatchStroke(
        stroke: StrokeDescription,
        hold: StrokeDescription? = null,
        label: String = "gesture",
    ): Boolean =
        suspendCancellableCoroutine { cont ->
            main.post {
                val finished = AtomicBoolean(false)
                fun release() {
                    if (finished.compareAndSet(false, true)) {
                        lastGestureEndMs = android.os.SystemClock.elapsedRealtime()
                        activeGestures.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
                    }
                }
                val gesture = GestureDescription.Builder().addStroke(stroke).build()
                var remaining = hold
                val callback = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(description: GestureDescription) {
                        // Finish the touch even when the requesting coroutine has been cancelled.
                        val next = remaining
                        remaining = null
                        if (next != null) {
                            val end = GestureDescription.Builder().addStroke(next).build()
                            if (runCatching { service.dispatchGesture(end, this, main) }.getOrDefault(false)) return
                        }
                        release()
                        if (next == null) {
                            Log.i("AirPilot", "Gesture completed: $label")
                        } else {
                            Log.w("AirPilot", "Gesture follow-up rejected: $label")
                        }
                        if (cont.isActive) cont.resume(next == null)
                    }

                    override fun onCancelled(description: GestureDescription) {
                        release()
                        Log.w("AirPilot", "Gesture cancelled by system: $label")
                        if (cont.isActive) cont.resume(false)
                    }
                }
                activeGestures.incrementAndGet()
                val accepted = try {
                    service.dispatchGesture(gesture, callback, main)
                } catch (e: RuntimeException) {
                    Log.w("AirPilot", "Gesture dispatch failed: $label", e)
                    false
                }
                if (!accepted) {
                    release()
                    Log.w("AirPilot", "Gesture dispatch rejected (returned false): $label")
                    if (cont.isActive) cont.resume(false)
                } else {
                    Log.i("AirPilot", "Gesture dispatched: $label")
                }
            }
        }
}
