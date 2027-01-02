// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.service

import io.airpilot.android.capture.FrameCapturer
import io.airpilot.android.capture.ScreenCapturer.CapturedFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

/** Per Live session. Only screen work uses this queue, never audio or socket reads. */
internal class LiveScreenSession {
    private val actions = Mutex()
    private val captureBudgetMs = 450L
    @Volatile private var generation = 0L
    private var earliestFrameMs = 0L
    private var refreshing = false

    // The command panel finishes its exit animation after forwarding the request.
    // Never inspect or save that panel, and do not wait indefinitely on a blocked window.
    suspend fun awaitPanelDismissal(covered: () -> Boolean): Boolean {
        repeat(12) {
            if (!covered()) return true
            delay(40L)
        }
        return !covered()
    }

    // Register in callback order (including multiple calls in one message), then
    // dispatch off the socket thread before running any Android or capture work.
    fun submit(scope: CoroutineScope, action: suspend (screenChangedWhileQueued: Boolean) -> Unit) {
        val requested = generation
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            actions.withLock {
                yield()
                try {
                    action(requested != generation)
                } finally {
                    if (refreshing) generation++
                    refreshing = false
                }
            }
        }
    }

    /** Called inside submit. A timeout or a rejected send invalidates the previous image too. */
    suspend fun refresh(
        cap: FrameCapturer,
        settledAtMs: Long,
        observationOnly: Boolean = false,
        send: (CapturedFrame) -> Boolean,
    ): Long? {
        // A speech-onset capture doesn't move controls or invalidate a queued shortcut.
        if (!observationOnly) refreshing = true
        earliestFrameMs = maxOf(earliestFrameMs, settledAtMs)
        val frame = withTimeoutOrNull(captureBudgetMs) {
            val first = cap.captureFreshFrame(afterMs = earliestFrameMs, timeoutMs = captureBudgetMs)
            // An older request already in flight may complete our waiter. Use only
            // the remaining budget for one retry, respecting the capturer's own limits.
            if (first != null && first.timestampMs < earliestFrameMs) {
                cap.captureFreshFrame(afterMs = earliestFrameMs, timeoutMs = captureBudgetMs)
            } else first
        }
        // Both capture backends can return a cached frame on timeout or failure.
        if (frame == null || frame.timestampMs < earliestFrameMs || !send(frame)) return null
        earliestFrameMs = frame.timestampMs
        return frame.visualHash
    }

    fun sendIdle(cap: FrameCapturer, send: (CapturedFrame) -> Unit) {
        if (!actions.tryLock()) return
        try {
            cap.latestFrame()?.takeIf { it.timestampMs >= earliestFrameMs }?.let(send)
        } finally {
            actions.unlock()
        }
    }
}
