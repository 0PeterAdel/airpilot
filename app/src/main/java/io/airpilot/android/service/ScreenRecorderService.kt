// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.WindowManager
import io.airpilot.android.R
import io.airpilot.android.capture.ScreenCapturer
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Local, video-only recording. The Live microphone and network video pipeline stay separate. */
class ScreenRecorderService : Service() {
    companion object {
        internal const val REQUEST_ID = "recording_request"
        internal const val GRANT = "projection_result"
        private const val CHANNEL = "airpilot_recording"
        private const val STOP = "io.airpilot.android.STOP_RECORDING"
        private const val NOTIFICATION_ID = 4217

        // Activity results, service lifecycle, and the request/stop transitions run on main.
        private var instance: ScreenRecorderService? = null
        private var waiting: String? = null
        private var response: CompletableDeferred<Pair<Boolean, String>>? = null

        internal fun isPending(id: String?): Boolean = id != null && waiting == id &&
            response?.isActive == true && AgentForegroundService.active != null

        internal fun decline(id: String?) {
            if (waiting == id) response?.complete(false to "Recording was not authorized or could not start.")
        }

        internal suspend fun request(access: ControlAccessibilityService): Pair<Boolean, String> =
            withContext(Dispatchers.Main.immediate) {
                if (instance != null || waiting != null || AgentForegroundService.active == null) {
                    return@withContext false to "Cannot start another recording."
                }
                val id = UUID.randomUUID().toString()
                val result = CompletableDeferred<Pair<Boolean, String>>()
                waiting = id
                response = result
                try {
                    access.startActivity(Intent(access, RecordingConsentActivity::class.java)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(REQUEST_ID, id))
                    withTimeoutOrNull(45_000L) { result.await() } ?: (false to "No recording approval received.")
                } catch (e: RuntimeException) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    false to "Recording dialog unavailable."
                } finally {
                    if (waiting == id) {
                        response = null
                        waiting = null
                    }
                }
            }

        internal suspend fun finishRecording(): Pair<Boolean, String> = withContext(Dispatchers.Main.immediate) {
            decline(waiting)
            instance?.finishVideo() ?: (false to "No AirPilot recording is running.")
        }

        internal fun endSession() {
            decline(waiting)
            instance?.finishVideo()
        }
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var encoder: MediaRecorder? = null
    private var output: Uri? = null
    private var descriptor: ParcelFileDescriptor? = null
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            finishVideo()
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra(REQUEST_ID)
        val grant = intent?.getParcelableExtra<Intent>(GRANT)
        if (instance != null) return START_NOT_STICKY
        if (!isPending(id) || grant == null) {
            decline(id)
            stopSelf()
            return START_NOT_STICKY
        }
        instance = this
        try {
            val manager = getSystemService(NotificationManager::class.java) ?: error("Missing notifications")
            val title = getString(R.string.screen_recording_title)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
            val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
            val note = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(title).setContentText(getString(R.string.stop_screen_recording))
                .setContentIntent(stop).setOngoing(true)
                .addAction(Notification.Action.Builder(null, getString(R.string.stop_screen_recording), stop).build())
                .build()
            startForeground(NOTIFICATION_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            startVideo(grant)
            response?.complete(true to "Local silent screen recording started. Ends on stop, lock, or session end.")
        } catch (_: Exception) {
            response?.complete(false to "Screen recording could not start.")
            finishVideo()
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun startVideo(grant: Intent) {
        val manager = getSystemService(MediaProjectionManager::class.java) ?: error("Missing projection")
        val capture = manager.getMediaProjection(Activity.RESULT_OK, grant) ?: error("Invalid consent")
        projection = capture
        capture.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection === capture) finishVideo()
            }
        }, Handler(Looper.getMainLooper()))
        val bounds = getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (w, h) = ScreenCapturer.scaledDimensions(bounds.width(), bounds.height(), 1280)
        val width = (w / 16).coerceAtLeast(1) * 16
        val height = (h / 16).coerceAtLeast(1) * 16
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "AirPilot-${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/AirPilot")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("No output")
        output = uri
        val fd = contentResolver.openFileDescriptor(uri, "w") ?: error("No descriptor")
        descriptor = fd
        val recorder = MediaRecorder()
        encoder = recorder
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        recorder.setVideoSize(width, height)
        recorder.setVideoFrameRate(30)
        recorder.setVideoEncodingBitRate(4_000_000)
        recorder.setOutputFile(fd.fileDescriptor)
        recorder.setOnErrorListener { _, _, _ -> if (encoder === recorder) finishVideo() }
        recorder.prepare()
        display = capture.createVirtualDisplay("AirPilot recording", width, height,
            resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            recorder.surface, null, null) ?: error("No display")
        recorder.start()
        started = true
    }

    private fun finishVideo(): Pair<Boolean, String> {
        val capture = projection
        projection = null
        val recorder = encoder
        encoder = null
        val stopped = started && recorder != null && runCatching { recorder.stop() }.isSuccess
        started = false
        runCatching { display?.release() }
        display = null
        runCatching { recorder?.release() }
        runCatching { descriptor?.close() }
        descriptor = null
        runCatching { capture?.stop() }
        val uri = output
        output = null
        val published = uri != null && stopped && runCatching {
            val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            contentResolver.update(uri, values, null, null) == 1
        }.getOrDefault(false)
        if (!published && uri != null) runCatching { contentResolver.delete(uri, null, null) }
        if (instance === this) instance = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return if (published) true to "Saved MP4 in Movies/AirPilot." else false to "No recording saved."
    }

    override fun onDestroy() {
        if (instance === this) finishVideo()
        super.onDestroy()
    }
}
