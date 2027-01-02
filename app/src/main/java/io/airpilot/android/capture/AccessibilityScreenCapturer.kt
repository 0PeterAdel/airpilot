// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Display
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Zero-prompt screen capturer built on Android 11+ (`minSdk 30`)
 * [AccessibilityService.takeScreenshot].
 *
 * Benefits over MediaProjection:
 * - Eliminates the "Start recording or casting with AirPilot?" system popup
 * - Does not conflict with Android's built-in screen recorder
 * - Unlocks hands-free wake-word & scheduled background sessions
 * - Automatically respects Android 14+ secure window / sensitive content flags
 */
class AccessibilityScreenCapturer(
    private val service: AccessibilityService,
    private val maxEdge: Int = ScreenCapturer.DEFAULT_MAX_EDGE,
    private val jpegQuality: Int = ScreenCapturer.DEFAULT_JPEG_QUALITY,
    private val onNoAccess: (() -> Unit)? = null,
) : FrameCapturer {

    companion object {
        // Android throttles AccessibilityService.takeScreenshot() to ~333ms; keep headroom.
        const val MIN_SYSTEM_INTERVAL_MS = 380L
        const val DEFAULT_POLL_INTERVAL_MS = 950L
        const val ERROR_BACKOFF_MS = 550L

        internal fun nextAllowedCaptureDelayMs(
            nowMs: Long,
            lastAttemptAtMs: Long,
            backoffUntilMs: Long,
            minSpacingMs: Long = MIN_SYSTEM_INTERVAL_MS,
        ): Long {
            val spacingReadyAt = if (lastAttemptAtMs > 0L) lastAttemptAtMs + minSpacingMs else nowMs
            val earliest = maxOf(nowMs, spacingReadyAt, backoffUntilMs)
            return (earliest - nowMs).coerceAtLeast(0L)
        }

        internal fun shouldBackoffError(errorCode: Int): Boolean =
            errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR ||
                errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ||
                errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ||
                errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW

        internal fun isNoAccessibilityAccessError(errorCode: Int): Boolean =
            errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS

        private fun sampleLumaFromBitmap(bitmap: Bitmap): IntArray {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return IntArray(0)
            val grid = ScreenCapturer.LUMA_GRID
            val out = IntArray(grid * grid)
            var idx = 0
            for (gy in 0 until grid) {
                val y = (((gy + 0.5) / grid) * h).toInt().coerceIn(0, h - 1)
                for (gx in 0 until grid) {
                    val x = (((gx + 0.5) / grid) * w).toInt().coerceIn(0, w - 1)
                    val px = bitmap.getPixel(x, y)
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    out[idx++] = (r * 3 + g * 6 + b) / 10
                }
            }
            return out
        }
    }

    private class Photo(val afterMs: Long, val result: CompletableDeferred<ByteArray?>)
    private val photo = AtomicReference<Photo?>(null)

    // Use the same throttled system capture, before scaling it for Live video.
    internal suspend fun takePhoto(): ByteArray? {
        val request = Photo(System.currentTimeMillis(), CompletableDeferred())
        if (closed || !photo.compareAndSet(null, request)) return null
        return try {
            handler.post { requestCapture(forced = true) }
            withTimeoutOrNull(2_000L) { request.result.await() }
        } finally {
            photo.compareAndSet(request, null)
        }
    }

    private val thread = HandlerThread("AirPilot-AxCapture").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { command -> handler.post(command) }
    private val encodeLock = Any()
    private val latest = AtomicReference<ScreenCapturer.CapturedFrame?>(null)
    private val pendingFresh = AtomicReference<CompletableDeferred<ScreenCapturer.CapturedFrame?>?>(null)
    private val inFlight = AtomicBoolean(false)
    private val noAccessReported = AtomicBoolean(false)
    private val forcedRetryScheduled = AtomicBoolean(false)

    private var reusableScaled: Bitmap? = null
    private var reusableDetail: Bitmap? = null
    private var reusableCanvas: Canvas? = null
    private val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val reusableBaos = ByteArrayOutputStream(24 * 1024)
    private var lastLumaSamples: IntArray? = null

    override val captureKind: String = "accessibility"
    @Volatile override var lastCaptureError: String? = null
        private set

    @Volatile private var closed = false
    @Volatile private var loggedFirstValidFrame = false
    @Volatile private var lowBandwidth = false
    @Volatile private var pollIntervalMs = DEFAULT_POLL_INTERVAL_MS
    @Volatile private var lastAttemptAtMs = 0L
    @Volatile private var backoffUntilMs = 0L

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (closed) return
            requestCapture(forced = false)
            handler.postDelayed(this, pollIntervalMs)
        }
    }

    override fun setLowBandwidth(enabled: Boolean) {
        lowBandwidth = enabled
    }

    override fun start(minIntervalMs: Long) {
        if (closed) return
        pollIntervalMs = maxOf(minIntervalMs, DEFAULT_POLL_INTERVAL_MS)
        handler.removeCallbacks(pollRunnable)
        handler.post {
            if (!closed) {
                requestCapture(forced = true)
                handler.postDelayed(pollRunnable, pollIntervalMs)
            }
        }
    }

    override fun latestFrame(): ScreenCapturer.CapturedFrame? = latest.get()

    override suspend fun captureFreshFrame(
        afterMs: Long,
        timeoutMs: Long,
    ): ScreenCapturer.CapturedFrame? {
        if (closed) return latest.get()
        latest.get()?.let { existing ->
            if (existing.timestampMs >= afterMs) return existing
        }
        val deferred = CompletableDeferred<ScreenCapturer.CapturedFrame?>()
        pendingFresh.getAndSet(deferred)?.complete(null)
        handler.post { requestCapture(forced = true) }
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: latest.get()
        } finally {
            pendingFresh.compareAndSet(deferred, null)
        }
    }

    private fun requestCapture(forced: Boolean) {
        if (closed) return
        val now = System.currentTimeMillis()
        val delayMs = nextAllowedCaptureDelayMs(
            nowMs = now,
            lastAttemptAtMs = lastAttemptAtMs,
            backoffUntilMs = backoffUntilMs,
        )
        if (delayMs > 0L) {
            if (forced && forcedRetryScheduled.compareAndSet(false, true)) {
                handler.postDelayed(
                    {
                        forcedRetryScheduled.set(false)
                        if (!closed) requestCapture(forced = true)
                    },
                    delayMs,
                )
            }
            return
        }
        if (!inFlight.compareAndSet(false, true)) return
        lastAttemptAtMs = now

        val invoked = runCatching {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        try {
                            handleScreenshotSuccess(screenshot, forced, requestedAtMs = now)
                        } finally {
                            inFlight.set(false)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        try {
                            handleScreenshotFailure(errorCode)
                        } finally {
                            inFlight.set(false)
                        }
                    }
                },
            )
            true
        }.getOrElse { err ->
            Log.w("AirPilot", "Accessibility takeScreenshot call failed", err)
            inFlight.set(false)
            backoffUntilMs = System.currentTimeMillis() + ERROR_BACKOFF_MS
            pendingFresh.getAndSet(null)?.complete(latest.get())
            false
        }
        if (!invoked && pendingFresh.get() != null) {
            pendingFresh.getAndSet(null)?.complete(latest.get())
        }
    }

    private fun handleScreenshotSuccess(
        screenshot: AccessibilityService.ScreenshotResult,
        forced: Boolean,
        requestedAtMs: Long,
    ) {
        val hwBuffer = screenshot.hardwareBuffer
        var hwBitmap: Bitmap? = null
        var swBitmap: Bitmap? = null
        try {
            if (closed) return
            hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                ?: Bitmap.wrapHardwareBuffer(hwBuffer, null)
                ?: return
            swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return

            synchronized(encodeLock) {
                if (closed) return
                var activeSw = swBitmap!!
                var samples = sampleLumaFromBitmap(activeSw)
                if (ScreenCapturer.isBlankBlackSamples(samples) && screenshot.colorSpace != null) {
                    var fbHw: Bitmap? = null
                    var fbSw: Bitmap? = null
                    try {
                        fbHw = Bitmap.wrapHardwareBuffer(hwBuffer, null)
                        fbSw = fbHw?.copy(Bitmap.Config.ARGB_8888, false)
                        if (fbSw != null) {
                            val fbSamples = sampleLumaFromBitmap(fbSw)
                            if (!ScreenCapturer.isBlankBlackSamples(fbSamples)) {
                                runCatching { if (!activeSw.isRecycled) activeSw.recycle() }
                                runCatching { hwBitmap?.let { if (!it.isRecycled) it.recycle() } }
                                hwBitmap = fbHw
                                swBitmap = fbSw
                                activeSw = fbSw
                                samples = fbSamples
                                fbHw = null
                                fbSw = null
                                Log.i("AirPilotCapture", "Accessibility fallback ColorSpace(null) recovered non-black frame")
                            }
                        }
                    } finally {
                        runCatching { fbSw?.let { if (!it.isRecycled) it.recycle() } }
                        runCatching { fbHw?.let { if (!it.isRecycled) it.recycle() } }
                    }
                }
                val blank = ScreenCapturer.isBlankBlackSamples(samples)
                lastCaptureError = null
                if (blank) {
                    Log.w(
                        "AirPilotCapture",
                        "Accessibility takeScreenshot returned blank black frame (${activeSw.width}x${activeSw.height}, meanLuma=${ScreenCapturer.meanLuma(samples)}, colorSpace=${screenshot.colorSpace?.name})",
                    )
                } else if (!loggedFirstValidFrame) {
                    loggedFirstValidFrame = true
                    Log.i(
                        "AirPilotCapture",
                        "Accessibility first valid frame ${activeSw.width}x${activeSw.height}, meanLuma=${ScreenCapturer.meanLuma(samples)}",
                    )
                }
                val pending = photo.get()
                if (pending != null && requestedAtMs >= pending.afterMs) {
                    val bytes = ByteArrayOutputStream()
                    val encoded = activeSw.compress(Bitmap.CompressFormat.JPEG, 96, bytes)
                    pending.result.complete(if (encoded) bytes.toByteArray() else null)
                }
                val diff = ScreenCapturer.lumaDiffRatio(lastLumaSamples, samples)
                val shouldForce = forced || pendingFresh.get() != null
                if (!shouldForce && blank && latest.get()?.isBlankBlack == false) {
                    return
                }
                if (!shouldForce && latest.get() != null && diff < ScreenCapturer.CHANGE_DIFF_THRESHOLD) {
                    return
                }
                lastLumaSamples = samples

                val useLow = lowBandwidth
                val (targetEdge, quality) = ScreenCapturer.encoding(
                    maxEdge, jpegQuality, useLow, pendingFresh.get() != null,
                )
                val (tw, th) = ScreenCapturer.scaledDimensions(activeSw.width, activeSw.height, targetEdge)
                val target: Bitmap = if (tw < activeSw.width || th < activeSw.height) {
                    val scaled = if (targetEdge > ScreenCapturer.DEFAULT_MAX_EDGE) {
                        ensureBitmap(reusableDetail, tw, th).also { reusableDetail = it }
                    } else {
                        ensureBitmap(reusableScaled, tw, th).also { reusableScaled = it }
                    }
                    val canvas = ensureCanvas(scaled)
                    canvas.drawBitmap(
                        activeSw,
                        Rect(0, 0, activeSw.width, activeSw.height),
                        Rect(0, 0, tw, th),
                        filterPaint,
                    )
                    scaled
                } else {
                    activeSw
                }

                reusableBaos.reset()
                if (target.compress(Bitmap.CompressFormat.JPEG, quality, reusableBaos)) {
                    val frame = ScreenCapturer.CapturedFrame(
                        jpeg = reusableBaos.toByteArray(),
                        width = target.width,
                        height = target.height,
                        // A request already in flight at UI settle belongs to the old screen.
                        timestampMs = requestedAtMs,
                        visualHash = ScreenCapturer.lumaSignatureHash(samples),
                        lowBandwidth = useLow,
                        isBlankBlack = blank,
                    )
                    latest.set(frame)
                    pendingFresh.getAndSet(null)?.complete(frame)
                }
            }
        } catch (e: Exception) {
            Log.w("AirPilot", "Accessibility screenshot encode error", e)
            pendingFresh.getAndSet(null)?.complete(latest.get())
        } finally {
            runCatching { swBitmap?.let { if (!it.isRecycled) it.recycle() } }
            runCatching { hwBitmap?.let { if (!it.isRecycled) it.recycle() } }
            runCatching { hwBuffer.close() }
        }
    }

    private fun handleScreenshotFailure(errorCode: Int) {
        lastCaptureError = "takeScreenshot_error_$errorCode"
        if (shouldBackoffError(errorCode)) {
            backoffUntilMs = System.currentTimeMillis() + ERROR_BACKOFF_MS
        }
        if (isNoAccessibilityAccessError(errorCode) && noAccessReported.compareAndSet(false, true)) {
            onNoAccess?.invoke()
        }
        Log.w("AirPilotCapture", "Accessibility takeScreenshot failed with code=$errorCode")
        pendingFresh.getAndSet(null)?.complete(latest.get())
    }

    private fun ensureBitmap(current: Bitmap?, width: Int, height: Int): Bitmap {
        if (current != null && !current.isRecycled && current.width == width && current.height == height) {
            return current
        }
        current?.let { if (!it.isRecycled) it.recycle() }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    private fun ensureCanvas(target: Bitmap): Canvas {
        val existing = reusableCanvas
        return if (existing != null) {
            existing.setBitmap(target)
            existing
        } else {
            Canvas(target).also { reusableCanvas = it }
        }
    }

    override fun close() {
        synchronized(encodeLock) {
            if (closed) return
            closed = true
            photo.getAndSet(null)?.result?.complete(null)
            handler.removeCallbacksAndMessages(null)
            pendingFresh.getAndSet(null)?.complete(null)
            reusableCanvas = null
            reusableScaled?.let { if (!it.isRecycled) it.recycle() }
            reusableScaled = null
            reusableDetail?.recycle()
            reusableDetail = null
            lastLumaSamples = null
        }
        thread.quitSafely()
    }
}
