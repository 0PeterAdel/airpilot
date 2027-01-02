// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.capture.FrameCapturer
import io.airpilot.android.capture.ScreenCapturer
import io.airpilot.android.capture.ScreenCapturer.CapturedFrame
import io.airpilot.android.service.LiveScreenSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveScreenSessionTest {
    @Test
    fun activeFramesImproveSmallTextWithoutRaisingIdleOrSaverQuality() {
        val edge = ScreenCapturer.DETAIL_MAX_EDGE
        assertEquals(720 to 58, ScreenCapturer.encoding(edge, 58, low = false, requested = false))
        assertEquals(512 to 42, ScreenCapturer.encoding(edge, 58, low = true, requested = true))
        assertEquals(720 to 58, ScreenCapturer.encoding(720, 58, low = false, requested = true))
        val detail = ScreenCapturer.encoding(edge, 58, low = false, requested = true)
        assertEquals(1080 to 68, detail)
        assertTrue(ScreenCapturer.scaledDimensions(920, 2048, detail.first).first > 480)
    }

    @Test
    fun videoPacingAndCaptureShareOneDeadline() = runTest {
        val session = LiveScreenSession()
        assertEquals(42L, session.refresh(Camera(110L, 40L), 100L) { delay(140L); true })
        assertEquals(180L, currentTime)
        assertNull(LiveScreenSession().refresh(Camera(110L, 400L), 100L) { delay(100L); true })
        assertEquals(630L, currentTime)
    }

    private class Camera(var timestamp: Long, val latency: Long = 0L) : FrameCapturer {
        override fun setLowBandwidth(enabled: Boolean) = Unit
        override fun start(minIntervalMs: Long) = Unit
        override fun close() = Unit
        override fun latestFrame() = CapturedFrame(byteArrayOf(1), 1, 1, timestamp, visualHash = 42L)

        override suspend fun captureFreshFrame(afterMs: Long, timeoutMs: Long): CapturedFrame {
            assertEquals(100L, afterMs)
            assertEquals(450L, timeoutMs)
            delay(latency)
            return latestFrame()
        }
    }

    @Test
    fun panelMustLeaveBeforeTypedCommandsAndCannotBlockForever() = runTest {
        val session = LiveScreenSession()
        assertTrue(session.awaitPanelDismissal { false })
        assertEquals(0L, currentTime)
        assertTrue(session.awaitPanelDismissal { currentTime < 150L })
        assertEquals(160L, currentTime)
        assertFalse(session.awaitPanelDismissal { true })
        assertEquals(640L, currentTime)
    }

    @Test
    fun framePrecedesResponseWithoutHoldingUpIndependentWork() = runTest {
        val session = LiveScreenSession()
        val camera = Camera(110L, latency = 35L)
        val events = mutableListOf<String>()
        session.submit(this) { changed ->
            assertFalse(changed)
            val hash = session.refresh(camera, 100L) { events.add("image") }
            assertEquals(42L, hash)
            events.add("response")
        }
        session.submit(this) { changed ->
            assertTrue(changed)
            events.add("recheck")
        }
        launch {
            delay(10L)
            events.add("audio")
            session.sendIdle(camera) { events.add("idle") }
        }
        advanceUntilIdle()
        assertEquals(listOf("audio", "image", "response", "recheck"), events)
        assertEquals(35L, currentTime)
    }

    @Test
    fun requestSnapshotDoesNotInvalidateAQueuedShortcut() = runTest {
        val session = LiveScreenSession()
        val camera = Camera(105L, latency = 15L)
        val events = mutableListOf<String>()
        session.submit(this) {
            session.refresh(camera, 100L, observationOnly = true) { events.add("fresh") }
        }
        session.submit(this) { changed ->
            assertFalse(changed)
            events.add("shortcut")
        }
        advanceUntilIdle()
        assertEquals(listOf("fresh", "shortcut"), events)
    }

    @Test
    fun cachedFallbackCannotEscapeThroughForcedOrIdleSend() = runTest {
        val session = LiveScreenSession()
        val camera = Camera(99L)
        val sent = mutableListOf<Long>()
        session.submit(this) {
            assertNull(session.refresh(camera, 100L) { sent.add(it.timestampMs) })
        }
        advanceUntilIdle()
        session.sendIdle(camera) { sent.add(it.timestampMs) }
        camera.timestamp = 101L
        session.sendIdle(camera) { sent.add(it.timestampMs) }
        assertEquals(listOf(101L), sent)
    }

    @Test
    fun oldInFlightRequestCanBeReplacedWithinTheSameBudget() = runTest {
        val camera = Camera(99L, latency = 40L)
        val session = LiveScreenSession()
        session.submit(this) {
            assertEquals(42L, session.refresh(camera, 100L) { it.timestampMs == 110L })
        }
        launch {
            delay(60L)
            camera.timestamp = 110L
        }
        advanceUntilIdle()
        assertEquals(80L, currentTime)
    }

    @Test
    fun delayedProjectionBufferKeepsItsOriginalCaptureTime() {
        assertEquals(970L, ScreenCapturer.imageTimeMs(1_000L, 120_000_000L, 90_000_000L))
        assertEquals(1_000L, ScreenCapturer.imageTimeMs(1_000L, 120_000_000L, 0L))
    }

    @Test
    fun stalledCaptureIsBoundedAndReleasesNextAction() = runTest {
        val session = LiveScreenSession()
        val camera = Camera(110L, latency = 5000L)
        var rechecked = false
        session.submit(this) {
            assertNull(session.refresh(camera, 100L) { error("late frame") })
        }
        session.submit(this) { changed -> rechecked = changed }
        advanceUntilIdle()
        assertTrue(rechecked)
        assertEquals(450L, currentTime)
    }

    @Test
    fun rejectedSendDoesNotClaimAnImageOrDelayForARetry() = runTest {
        val session = LiveScreenSession()
        session.submit(this) {
            assertNull(session.refresh(Camera(101L), 100L) { false })
        }
        advanceUntilIdle()
        assertEquals(0L, currentTime)
    }
}
