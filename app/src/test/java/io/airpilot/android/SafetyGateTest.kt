// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.safety.OnDeviceSafetyGate
import io.airpilot.android.safety.OnDeviceSafetyGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyGateTest {
    @Test
    fun deniesBlockedSystemSecurityPackages() {
        val verdict = OnDeviceSafetyGate.evaluate(
            actionType = "tap",
            targetPackage = "com.android.permissioncontroller",
            targetLabel = "Allow",
        )
        assertEquals(Decision.DENY, verdict.decision)
    }

    @Test
    fun xFeedCardOpensWithoutMistakingItForPublish() {
        val x = "com.twitter.android"
        for (tap in listOf("tap", "tap_element", "find_and_tap")) {
            for (card in listOf("timeline_post", "$x:id/timeline_post")) {
                assertEquals(Decision.ALLOW, OnDeviceSafetyGate.evaluate(tap, x, card).decision)
            }
            for (button in listOf("Post", "timeline_post_delete", "post_button", "انشر")) {
                assertEquals(Decision.CONFIRM, OnDeviceSafetyGate.evaluate(tap, x, button).decision)
            }
            assertEquals(Decision.CONFIRM, OnDeviceSafetyGate.evaluate(tap, "other", "timeline_post").decision)
        }
    }

    @Test
    fun confirmsEnglishAndArabicRiskyButtons() {
        val samples = listOf("Send", "Delete permanently", "Pay now", "Checkout", "إرسال", "حذف الحساب", "ادفع الآن", "شراء")
        for (label in samples) {
            val v = OnDeviceSafetyGate.evaluate("tap_element", "com.example.app", targetLabel = label)
            assertEquals("Expected CONFIRM for $label", Decision.CONFIRM, v.decision)
        }
    }

    @Test
    fun catchesZeroWidthObfuscatedRiskWords() {
        assertTrue(OnDeviceSafetyGate.isRiskyText("Se\u200Bnd"))
        assertTrue(OnDeviceSafetyGate.isRiskyText("ح\u200Cذف"))
    }

    @Test
    fun allowsCancelAndBackOutButtons() {
        assertFalse(OnDeviceSafetyGate.isRiskyText("Cancel"))
        assertFalse(OnDeviceSafetyGate.isRiskyText("إلغاء"))
        val v = OnDeviceSafetyGate.evaluate("tap_element", "com.example.app", targetLabel = "إلغاء")
        assertEquals(Decision.ALLOW, v.decision)
    }

    @Test
    fun confirmsMultilineTypedText() {
        val v = OnDeviceSafetyGate.evaluate("type_text", "com.example.chat", typedText = "Hello\n")
        assertEquals(Decision.CONFIRM, v.decision)
    }

    @Test
    fun allowsReadOnlyActionsWithoutConfirmation() {
        val v = OnDeviceSafetyGate.evaluate("press_back", "com.example.app", targetLabel = "Delete")
        assertEquals(Decision.ALLOW, v.decision)
    }
}
