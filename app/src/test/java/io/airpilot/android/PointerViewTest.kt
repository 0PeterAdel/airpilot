// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.overlay.PointerView
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerViewTest {
    @Test
    fun `computeDockPosition parks cursor in bottom-right safe area away from center`() {
        val (x, y) = PointerView.computeDockPosition(screenWidth = 1080, screenHeight = 2400, density = 3f)
        assertTrue("Expected dock x near right edge, got $x", x > 1080f * 0.75f && x < 1080f)
        assertTrue("Expected dock y near bottom edge, got $y", y > 2400f * 0.75f && y < 2400f)
    }

    @Test
    fun `computeDockPosition stays safe on compact screens`() {
        val (x, y) = PointerView.computeDockPosition(screenWidth = 100, screenHeight = 120, density = 2f)
        assertTrue(x >= 32f)
        assertTrue(y >= 192f)
    }
}
