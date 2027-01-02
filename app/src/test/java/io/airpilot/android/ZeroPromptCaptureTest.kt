// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import android.accessibilityservice.AccessibilityService
import android.content.pm.ServiceInfo
import android.os.Build
import io.airpilot.android.capture.AccessibilityScreenCapturer
import io.airpilot.android.service.AgentForegroundService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeroPromptCaptureTest {

    @Test
    fun `nextAllowedCaptureDelayMs enforces system rate limit and error backoff`() {
        // First capture is allowed immediately
        assertEquals(
            0L,
            AccessibilityScreenCapturer.nextAllowedCaptureDelayMs(
                nowMs = 1_000L,
                lastAttemptAtMs = 0L,
                backoffUntilMs = 0L,
            ),
        )
        // Call inside MIN_SYSTEM_INTERVAL_MS waits exact remaining slot
        assertEquals(
            230L,
            AccessibilityScreenCapturer.nextAllowedCaptureDelayMs(
                nowMs = 1_150L,
                lastAttemptAtMs = 1_000L,
                backoffUntilMs = 0L,
            ),
        )
        // Error backoff overrides spacing when further out
        assertEquals(
            500L,
            AccessibilityScreenCapturer.nextAllowedCaptureDelayMs(
                nowMs = 1_150L,
                lastAttemptAtMs = 1_000L,
                backoffUntilMs = 1_650L,
            ),
        )
        // Elapsed interval & backoff allows immediate capture
        assertEquals(
            0L,
            AccessibilityScreenCapturer.nextAllowedCaptureDelayMs(
                nowMs = 2_000L,
                lastAttemptAtMs = 1_000L,
                backoffUntilMs = 1_500L,
            ),
        )
    }

    @Test
    fun `classifies Accessibility takeScreenshot error codes accurately`() {
        assertTrue(AccessibilityScreenCapturer.shouldBackoffError(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR))
        assertTrue(AccessibilityScreenCapturer.shouldBackoffError(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT))
        assertTrue(AccessibilityScreenCapturer.shouldBackoffError(AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY))
        assertTrue(AccessibilityScreenCapturer.shouldBackoffError(AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW))
        assertFalse(AccessibilityScreenCapturer.shouldBackoffError(AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS))

        assertTrue(AccessibilityScreenCapturer.isNoAccessibilityAccessError(AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS))
        assertFalse(AccessibilityScreenCapturer.isNoAccessibilityAccessError(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR))
    }

    @Test
    fun `resolveForegroundServiceTypes omits MEDIA_PROJECTION for zero-prompt capture`() {
        // Zero-prompt + Gemini Live (API 34 & 30): microphone ONLY
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            AgentForegroundService.resolveForegroundServiceTypes(
                hasProjection = false,
                isLiveVoice = true,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            AgentForegroundService.resolveForegroundServiceTypes(
                hasProjection = false,
                isLiveVoice = true,
                sdkInt = Build.VERSION_CODES.R,
            ),
        )
        // Zero-prompt + Smart Vision: specialUse on API 34+, 0 on API 30
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            AgentForegroundService.resolveForegroundServiceTypes(
                hasProjection = false,
                isLiveVoice = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
        assertEquals(
            0,
            AgentForegroundService.resolveForegroundServiceTypes(
                hasProjection = false,
                isLiveVoice = false,
                sdkInt = Build.VERSION_CODES.R,
            ),
        )
        // MediaProjection fallback preserves MEDIA_PROJECTION flag
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            AgentForegroundService.resolveForegroundServiceTypes(
                hasProjection = true,
                isLiveVoice = true,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            AgentForegroundService.resolveForegroundServiceTypes(
                hasProjection = true,
                isLiveVoice = false,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )
    }

    @Test
    fun `both base and v33 accessibility XML configs declare canTakeScreenshot true`() {
        val candidates = listOf(
            java.io.File("src/main/res/xml/accessibility.xml"),
            java.io.File("src/main/res/xml-v33/accessibility.xml"),
        )
        for (file in candidates) {
            val resolved = if (file.exists()) file else java.io.File("app/${file.path}")
            assertTrue("Missing ${resolved.path}", resolved.exists())
            assertTrue(
                "Missing android:canTakeScreenshot=\"true\" in ${resolved.path}",
                resolved.readText().contains("android:canTakeScreenshot=\"true\""),
            )
        }
    }

    @Test
    fun `isBlankBlackSamples and meanLuma classify solid black vs dark UI accurately`() {
        assertFalse(io.airpilot.android.capture.ScreenCapturer.isBlankBlackSamples(IntArray(0)))
        assertEquals(0, io.airpilot.android.capture.ScreenCapturer.meanLuma(IntArray(0)))

        val allZero = IntArray(64) { 0 }
        val nearBlack = IntArray(64) { 3 }
        assertTrue(io.airpilot.android.capture.ScreenCapturer.isBlankBlackSamples(allZero))
        assertTrue(io.airpilot.android.capture.ScreenCapturer.isBlankBlackSamples(nearBlack))
        assertEquals(3, io.airpilot.android.capture.ScreenCapturer.meanLuma(nearBlack))

        val darkThemeWithWhiteText = IntArray(64) { if (it == 12) 220 else 2 }
        assertFalse(io.airpilot.android.capture.ScreenCapturer.isBlankBlackSamples(darkThemeWithWhiteText))
        assertTrue(io.airpilot.android.capture.ScreenCapturer.meanLuma(darkThemeWithWhiteText) > 3)
    }

    @Test
    fun `liveScreenSession with 1350ms budget accepts 550ms accessibility capture`() = kotlinx.coroutines.test.runTest {
        val slowCamera = object : io.airpilot.android.capture.FrameCapturer {
            override fun setLowBandwidth(enabled: Boolean) = Unit
            override fun start(minIntervalMs: Long) = Unit
            override fun close() = Unit
            override fun latestFrame() = io.airpilot.android.capture.ScreenCapturer.CapturedFrame(
                jpeg = byteArrayOf(1, 2, 3),
                width = 720,
                height = 1600,
                timestampMs = 150L,
                visualHash = 99L,
            )

            override suspend fun captureFreshFrame(
                afterMs: Long,
                timeoutMs: Long,
            ): io.airpilot.android.capture.ScreenCapturer.CapturedFrame {
                kotlinx.coroutines.delay(550L)
                return latestFrame()
            }
        }
        val defaultSession = io.airpilot.android.service.LiveScreenSession()
        assertEquals(null, defaultSession.refresh(slowCamera, 100L) { true })

        val axSession = io.airpilot.android.service.LiveScreenSession(captureBudgetMs = 1_350L)
        assertEquals(99L, axSession.refresh(slowCamera, 100L) { true })
    }

    @Test
    fun `shouldSendFrame allows forced 1080px JPEG in flight while blocking at queue cap`() {
        assertTrue(
            io.airpilot.android.providers.GeminiLiveTransport.shouldSendFrame(
                nowMs = 10_000L,
                lastFrameAtMs = 0L,
                force = true,
                queueSizeBytes = 96_000L,
                networkTier = io.airpilot.android.providers.NetworkTier.FAST,
                visualHash = 555L,
                lastSentVisualHash = 111L,
                uiFingerprint = "wa",
                lastSentUiFingerprint = "home",
            ),
        )
        assertFalse(
            io.airpilot.android.providers.GeminiLiveTransport.shouldSendFrame(
                nowMs = 10_000L,
                lastFrameAtMs = 0L,
                force = true,
                queueSizeBytes = io.airpilot.android.providers.GeminiLiveTransport.MAX_WS_QUEUE_BYTES_FOR_VIDEO,
                networkTier = io.airpilot.android.providers.NetworkTier.FAST,
                visualHash = 555L,
                lastSentVisualHash = 111L,
                uiFingerprint = "wa",
                lastSentUiFingerprint = "home",
            ),
        )
    }
}
