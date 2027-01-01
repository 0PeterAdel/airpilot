// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import android.media.AudioDeviceInfo
import io.airpilot.android.capture.liveSpeakerIndex
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveSpeakerRoutingTest {
    private val handset = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)

    @Test
    fun handsetPrefersLoudspeakerOverEarpieceRegardlessOfOrder() {
        assertEquals(1, liveSpeakerIndex(handset))
        assertEquals(0, liveSpeakerIndex(handset.reversed()))
        val internal = handset + AudioDeviceInfo.TYPE_TELEPHONY + AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE
        assertEquals(1, liveSpeakerIndex(internal))
    }

    @Test
    fun bluetoothAndHearingAidsKeepSystemRouting() {
        for (type in listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )) {
            assertEquals("output type $type", -1, liveSpeakerIndex(handset + type))
        }
    }

    @Test
    fun wiredUsbAndUnknownOutputsKeepSystemRouting() {
        for (type in listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_UNKNOWN,
        )) {
            assertEquals("output type $type", -1, liveSpeakerIndex(listOf(type) + handset))
        }
    }

    @Test
    fun speakerReturnsOnlyAfterLastExternalOutputDisconnects() {
        val wireless = handset + AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        val snapshots = listOf(handset, wireless, wireless + AudioDeviceInfo.TYPE_USB_HEADSET, wireless, handset)
        assertEquals(listOf(1, -1, -1, -1, 1), snapshots.map(::liveSpeakerIndex))
    }

    @Test
    fun missingSpeakerLeavesAndroidInControl() {
        assertEquals(-1, liveSpeakerIndex(emptyList()))
        assertEquals(-1, liveSpeakerIndex(listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)))
    }
}
