// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * Lightweight MediaProjection -> ImageReader -> JPEG screen capturer.
 * Works across all Android ABIs without WebRTC or native H.264 encoders.
 */
class ScreenCapturer(
    private val context: Context,
    private val projectionData: Intent,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val densityDpi: Int,
    private val maxEdge: Int = DEFAULT_MAX_EDGE,
    private val jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    private val onStopped: () -> Unit,
) : AutoCloseable {

    data class CapturedFrame(
        val jpeg: ByteArray,
        val width: Int,
        val height: Int,
        val timestampMs: Long,
    )

    companion object {
        const val DEFAULT_MAX_EDGE = 1080
        const val DEFAULT_JPEG_QUALITY = 72

        fun scaledDimensions(width: Int, height: Int, maxEdge: Int = DEFAULT_MAX_EDGE): Pair<Int, Int> {
            val longest = maxOf(width, height).coerceAtLeast(1)
            if (longest <= maxEdge) return width to height
            val scale = maxEdge.toFloat() / longest.toFloat()
            val w = (width * scale).toInt().coerceAtLeast(2) and 0x7FFFFFFE
            val h = (height * scale).toInt().coerceAtLeast(2) and 0x7FFFFFFE
            return w to h
        }
    }

    private val thread = HandlerThread("AirPilot-ScreenCapture").apply { start() }
    private val handler = Handler(thread.looper)
    private val latest = AtomicReference<CapturedFrame?>(null)
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    @Volatile private var closed = false
    @Volatile private var lastEncodeAtMs = 0L

    val captureWidth: Int
    val captureHeight: Int

    init {
        val (cw, ch) = scaledDimensions(screenWidth, screenHeight, maxEdge)
        captureWidth = cw
        captureHeight = ch
    }

    fun start(minIntervalMs: Long = 350L) {
        val mgr = context.getSystemService(MediaProjectionManager::class.java)
            ?: error("MediaProjectionManager unavailable")
        val mp = mgr.getMediaProjection(android.app.Activity.RESULT_OK, projectionData)
            ?: error("MediaProjection grant rejected")
        projection = mp
        mp.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    if (!closed) onStopped()
                }
            },
            handler,
        )

        val imgReader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        reader = imgReader
        imgReader.setOnImageAvailableListener(
            { r ->
                if (closed) return@setOnImageAvailableListener
                val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastEncodeAtMs < minIntervalMs && latest.get() != null) return@setOnImageAvailableListener
                    lastEncodeAtMs = now
                    encodeToJpeg(image)?.let { jpeg ->
                        latest.set(CapturedFrame(jpeg, captureWidth, captureHeight, now))
                    }
                } catch (e: Exception) {
                    Log.w("AirPilot", "Frame encode error", e)
                } finally {
                    image.close()
                }
            },
            handler,
        )

        virtualDisplay = mp.createVirtualDisplay(
            "AirPilot-Screen",
            captureWidth,
            captureHeight,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imgReader.surface,
            null,
            handler,
        )
    }

    fun latestFrame(): CapturedFrame? = latest.get()

    private fun encodeToJpeg(image: Image): ByteArray? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer ?: return null
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val raw = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(buffer)
        val cropped = if (paddedWidth != image.width) {
            Bitmap.createBitmap(raw, 0, 0, image.width, image.height).also { raw.recycle() }
        } else {
            raw
        }
        return try {
            val out = ByteArrayOutputStream(32 * 1024)
            cropped.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
            out.toByteArray()
        } finally {
            cropped.recycle()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { virtualDisplay?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        virtualDisplay = null
        reader = null
        projection = null
        thread.quitSafely()
    }
}
