// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.capture

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Full-duplex PCM16LE audio streamer for Gemini Live Mode:
 * - Captures 16 kHz mono microphone PCM chunks
 * - Plays back 24 kHz mono assistant PCM audio with instant barge-in flush
 */
class AudioStreamer(
    private val scope: CoroutineScope,
    private val audioManager: AudioManager?,
    private val onMicChunk: (ByteArray) -> Unit,
) : AutoCloseable {
    companion object {
        const val IN_SAMPLE_RATE = 16_000
        const val OUT_SAMPLE_RATE = 24_000
        internal const val CHUNK_BYTES = 1280 // 40 ms of 16 kHz 16-bit mono PCM
    }

    private var recorder: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var player: AudioTrack? = null
    private var routingJob: Job? = null
    private var captureJob: Job? = null
    @Volatile private var closed = false
    @Volatile var muted = false

    @SuppressLint("MissingPermission")
    fun start() {
        if (closed) return
        startPlayback()
        val minBuf = AudioRecord.getMinBufferSize(
            IN_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(CHUNK_BYTES * 4)

        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            IN_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf,
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            error("AudioRecord failed to initialize")
        }
        recorder = rec
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull()
        }
        rec.startRecording()
        audioManager?.let { manager ->
            routingJob = scope.launch(Dispatchers.Main.immediate) { monitorOutputs(manager) }
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(CHUNK_BYTES)
            while (isActive && !closed) {
                val read = rec.read(buf, 0, buf.size)
                if (read > 0 && !muted) {
                    onMicChunk(buf.copyOf(read))
                }
            }
        }
    }

    // Keep the communication signal path for echo cancellation. Only this track gets a
    // preference, so Android remains in charge of headset selection and system volume.
    private suspend fun monitorOutputs(manager: AudioManager) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = refresh()
            override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = refresh()

            fun refresh() {
                if (closed) return
                val track = player ?: return
                val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                val speaker = outputs.getOrNull(liveSpeakerIndex(outputs.map { it.type }))
                if (track.preferredDevice?.id != speaker?.id && !track.setPreferredDevice(speaker)) {
                    Log.w("AirPilot", "Live audio output preference rejected")
                }
            }
        }
        // Registration delivers the initial device list and subsequent changes on main.
        manager.registerAudioDeviceCallback(callback, null)
        try {
            awaitCancellation()
        } finally {
            manager.unregisterAudioDeviceCallback(callback)
        }
    }

    private fun startPlayback() {
        val minOut = AudioTrack.getMinBufferSize(
            OUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(9600)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(OUT_SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minOut * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        player = track
    }

    fun playPcm24k(pcm: ByteArray) {
        if (closed || pcm.isEmpty()) return
        runCatching {
            player?.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
        }.onFailure { Log.w("AirPilot", "Audio playback write failed", it) }
    }

    /** Immediately drops queued assistant audio when the user interrupts (barge-in). */
    fun flushPlayback() {
        runCatching {
            player?.pause()
            player?.flush()
            player?.play()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        routingJob?.cancel()
        captureJob?.cancel()
        runCatching { aec?.release() }
        runCatching {
            recorder?.stop()
            recorder?.release()
        }
        runCatching {
            player?.pause()
            player?.flush()
            player?.stop()
            player?.release()
        }
        aec = null
        recorder = null
        player = null
    }
}

/** Return -1 to leave routing to Android whenever a potentially external output exists. */
internal fun liveSpeakerIndex(outputTypes: List<Int>): Int {
    for (type in outputTypes) {
        when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
            AudioDeviceInfo.TYPE_TELEPHONY -> continue
            else -> return -1
        }
    }
    return outputTypes.indexOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
}
