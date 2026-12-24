// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.wake

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin Wake Word & Speaker Voiceprint matcher.
 * Combines Sakoe-Chiba banded Cosine-DTW across enrolled temporal 96-D speech
 * embedding templates with speaker-centroid cosine verification ("Voice Match Lock").
 */
object VoiceprintMatcher {
    enum class WakeSensitivity(
        val id: String,
        val dtwMargin: Float,
        val speakerFloorOffset: Float,
    ) {
        STRICT("strict", dtwMargin = -0.04f, speakerFloorOffset = 0.05f),
        BALANCED("balanced", dtwMargin = 0.00f, speakerFloorOffset = 0.00f),
        SENSITIVE("sensitive", dtwMargin = 0.06f, speakerFloorOffset = -0.06f),
        ;

        companion object {
            fun fromId(id: String?): WakeSensitivity =
                entries.firstOrNull { it.id == id } ?: BALANCED
        }
    }

    data class EnrolledTemplate(
        val frames: List<FloatArray>,
        val speakerCentroid: FloatArray,
        val durationMs: Int,
    )

    data class CalibratedProfile(
        val phraseName: String,
        val templates: List<EnrolledTemplate>,
        val masterSpeakerCentroid: FloatArray,
        val dtwThreshold: Float,
        val speakerThreshold: Float,
        val consistencyScore: Float,
        val minFrames: Int,
        val maxFrames: Int,
    )

    data class MatchResult(
        val accepted: Boolean,
        val confidence: Float,
        val dtwDistance: Float,
        val speakerSimilarity: Float,
        val reason: String,
    )

    fun l2Normalize(vec: FloatArray): FloatArray {
        var normSq = 0.0
        for (v in vec) normSq += v * v
        val norm = sqrt(normSq).toFloat()
        if (norm < 1e-8f) return FloatArray(vec.size)
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        if (denom < 1e-8) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Sakoe-Chiba banded Cosine Dynamic Time Warping distance normalized by `(n + m)`.
     * Returns `0.0` for identical sequences, low values for speed variations, and up to `2.0`
     * for completely unrelated phrases.
     */
    fun bandedCosineDtw(
        seqA: List<FloatArray>,
        seqB: List<FloatArray>,
        bandRatio: Float = 0.35f,
    ): Float {
        val n = seqA.size
        val m = seqB.size
        if (n == 0 || m == 0) return 2f
        val band = max(abs(n - m), max(2, (max(n, m) * bandRatio).toInt()))
        val inf = 1e9f
        val prev = FloatArray(m + 1) { inf }
        val curr = FloatArray(m + 1) { inf }
        prev[0] = 0f

        for (i in 1..n) {
            curr.fill(inf)
            val jStart = max(1, i - band)
            val jEnd = min(m, i + band)
            val vecA = seqA[i - 1]
            for (j in jStart..jEnd) {
                val cost = (1f - cosineSimilarity(vecA, seqB[j - 1])).coerceIn(0f, 2f)
                val bestPrev = minOf(prev[j], curr[j - 1], prev[j - 1])
                if (bestPrev < inf * 0.5f) {
                    curr[j] = cost + bestPrev
                }
            }
            System.arraycopy(curr, 0, prev, 0, m + 1)
        }
        val total = prev[m]
        if (total >= inf * 0.5f) return 2f
        return (total / (n + m)).coerceIn(0f, 2f)
    }

    /**
     * Trims leading and trailing silence from 16 kHz mono PCM while keeping [padMs]
     * of onset/offset padding so leading/trailing consonants are preserved.
     */
    fun trimSilence(
        pcm: ShortArray,
        sampleRate: Int = 16_000,
        rmsThreshold: Float = 0.015f,
        padMs: Int = 120,
    ): ShortArray {
        if (pcm.isEmpty()) return pcm
        val frameSize = (sampleRate * 0.02f).toInt().coerceAtLeast(160) // 20ms windows
        var peakRms = 0f
        var scanOffset = 0
        while (scanOffset < pcm.size) {
            val end = min(pcm.size, scanOffset + frameSize)
            var sumSq = 0.0
            for (i in scanOffset until end) {
                val s = pcm[i] / 32768.0
                sumSq += s * s
            }
            val rms = sqrt(sumSq / (end - scanOffset)).toFloat()
            if (rms > peakRms) peakRms = rms
            scanOffset = end
        }
        if (peakRms < 0.003f) return ShortArray(0)
        // Adaptive floor preserves quiet microphones while keeping loud recordings sharp.
        val effectiveThreshold = minOf(rmsThreshold, maxOf(0.004f, peakRms * 0.18f))

        var firstVoice = -1
        var lastVoice = -1
        var offset = 0
        while (offset < pcm.size) {
            val end = min(pcm.size, offset + frameSize)
            var sumSq = 0.0
            for (i in offset until end) {
                val s = pcm[i] / 32768.0
                sumSq += s * s
            }
            val rms = sqrt(sumSq / (end - offset)).toFloat()
            if (rms >= effectiveThreshold) {
                if (firstVoice == -1) firstVoice = offset
                lastVoice = end
            }
            offset = end
        }
        if (firstVoice == -1 || lastVoice <= firstVoice) return ShortArray(0)
        val padSamples = (sampleRate * padMs) / 1000
        val startIdx = (firstVoice - padSamples).coerceAtLeast(0)
        val endIdx = (lastVoice + padSamples).coerceAtMost(pcm.size)
        return pcm.copyOfRange(startIdx, endIdx)
    }

    fun calibrate(phraseName: String, samples: List<EnrolledTemplate>): Result<CalibratedProfile> {
        if (samples.size < 3) {
            return Result.failure(IllegalArgumentException("Please record at least 3 voice samples."))
        }
        if (samples.any { it.frames.isEmpty() || it.speakerCentroid.isEmpty() }) {
            return Result.failure(IllegalArgumentException("One or more recordings were too quiet. Try again closer to the mic."))
        }

        val pairDtws = mutableListOf<Float>()
        val pairSpeakerSims = mutableListOf<Float>()
        for (i in samples.indices) {
            for (j in i + 1 until samples.size) {
                pairDtws += bandedCosineDtw(samples[i].frames, samples[j].frames)
                pairSpeakerSims += cosineSimilarity(samples[i].speakerCentroid, samples[j].speakerCentroid)
            }
        }
        val maxPairDtw = pairDtws.maxOrNull() ?: 1f
        val meanPairDtw = pairDtws.average().toFloat()
        val minSpeakerSim = pairSpeakerSims.minOrNull() ?: 0f

        if (maxPairDtw > 0.68f || minSpeakerSim < 0.45f) {
            return Result.failure(
                IllegalStateException(
                    "Your 3 samples sounded too different. Please say the exact same phrase clearly 3 times.",
                ),
            )
        }

        val dim = samples.first().speakerCentroid.size
        val master = FloatArray(dim)
        for (sample in samples) {
            for (d in 0 until dim) master[d] += sample.speakerCentroid[d]
        }
        val masterCentroid = l2Normalize(master)
        val dtwThreshold = (meanPairDtw + 0.11f).coerceIn(0.18f, 0.44f)
        val speakerThreshold = (minSpeakerSim - 0.08f).coerceIn(0.56f, 0.84f)
        val consistencyScore = ((1f - meanPairDtw) * 100f).coerceIn(0f, 100f)
        val minFrames = samples.minOf { it.frames.size }
        val maxFrames = samples.maxOf { it.frames.size }

        return Result.success(
            CalibratedProfile(
                phraseName = phraseName.trim().ifEmpty { "Hey AirPilot" },
                templates = samples,
                masterSpeakerCentroid = masterCentroid,
                dtwThreshold = dtwThreshold,
                speakerThreshold = speakerThreshold,
                consistencyScore = consistencyScore,
                minFrames = minFrames,
                maxFrames = maxFrames,
            ),
        )
    }

    fun evaluate(
        candidate: EnrolledTemplate,
        profile: CalibratedProfile,
        sensitivity: WakeSensitivity = WakeSensitivity.BALANCED,
        voiceMatchOnly: Boolean = true,
    ): MatchResult {
        if (candidate.frames.isEmpty() || profile.templates.isEmpty()) {
            return MatchResult(false, 0f, 2f, 0f, "Empty audio features")
        }
        val minAllowed = max(1, (profile.minFrames * 0.45f).toInt())
        val maxAllowed = max(profile.minFrames + 4, (profile.maxFrames * 2.4f).toInt())
        if (candidate.frames.size < minAllowed || candidate.frames.size > maxAllowed) {
            return MatchResult(false, 0f, 2f, 0f, "Duration mismatch")
        }

        val dtws = profile.templates.map { bandedCosineDtw(candidate.frames, it.frames) }.sorted()
        val best = dtws.first()
        val avgTop2 = if (dtws.size >= 2) (dtws[0] + dtws[1]) / 2f else best
        val scoreDtw = 0.65f * best + 0.35f * avgTop2
        val speakerSim = cosineSimilarity(candidate.speakerCentroid, profile.masterSpeakerCentroid)

        val effDtw = (profile.dtwThreshold + sensitivity.dtwMargin).coerceIn(0.14f, 0.50f)
        val effSpeaker = (profile.speakerThreshold + sensitivity.speakerFloorOffset).coerceIn(0.45f, 0.90f)

        val phraseOk = scoreDtw <= effDtw
        val speakerOk = !voiceMatchOnly || speakerSim >= effSpeaker
        val accepted = phraseOk && speakerOk

        val phraseConf = (1f - (scoreDtw / (effDtw * 1.4f))).coerceIn(0f, 1f)
        val confidence = if (voiceMatchOnly) {
            (0.60f * phraseConf + 0.40f * speakerSim.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        } else {
            phraseConf
        }
        val reason = when {
            accepted -> "Matched ${profile.phraseName}"
            !phraseOk -> "Phrase mismatch"
            else -> "Voiceprint did not match enrolled speaker"
        }
        return MatchResult(
            accepted = accepted,
            confidence = confidence,
            dtwDistance = scoreDtw,
            speakerSimilarity = speakerSim,
            reason = reason,
        )
    }
}
