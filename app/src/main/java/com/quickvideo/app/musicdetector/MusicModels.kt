package com.quickvideo.app.musicdetector

import org.json.JSONArray
import org.json.JSONObject

enum class AudioKind {
    MUSIC,
    SPEECH,
    SILENCE,
    BACKGROUND_NOISE
}

data class AudioSegment(
    val startMs: Long,
    val endMs: Long,
    val kind: AudioKind,
    val confidence: Float
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

data class AnalysisProgress(
    val positionMs: Long,
    val durationMs: Long?
) {
    val fraction: Float?
        get() = durationMs?.takeIf { it > 0L }?.let { (positionMs.toFloat() / it.toFloat()).coerceIn(0f, 1f) }
}

data class AudioAnalysis(
    val durationMs: Long,
    val analysisTimeMs: Long,
    val timeline: List<AudioSegment>,
    val hasAudioTrack: Boolean
) {
    val musicSegments: List<AudioSegment>
        get() = timeline.filter { it.kind == AudioKind.MUSIC }

    val cutPointsMs: List<Long>
        get() = musicSegments
            .flatMap { listOf(it.startMs, it.endMs) }
            .filter { it in 1L until durationMs }
            .distinct()
            .sorted()

    fun durationByKindMs(): Map<AudioKind, Long> {
        val totals = mutableMapOf<AudioKind, Long>()
        for (kind in AudioKind.entries) totals[kind] = 0L
        for (seg in timeline) {
            totals[seg.kind] = (totals[seg.kind] ?: 0L) + seg.durationMs
        }
        return totals
    }

    fun toJson(): String {
        val root = JSONObject()
        root.put("durationMs", durationMs)
        root.put("analysisTimeMs", analysisTimeMs)
        root.put("hasAudioTrack", hasAudioTrack)
        root.put("cutPointsMs", JSONArray(cutPointsMs))
        root.put("musicSegments", toJsonArray(musicSegments))
        root.put("timeline", toJsonArray(timeline))
        return root.toString(2)
    }

    private fun toJsonArray(segments: List<AudioSegment>): JSONArray {
        val arr = JSONArray()
        for (seg in segments) {
            arr.put(
                JSONObject()
                    .put("startMs", seg.startMs)
                    .put("endMs", seg.endMs)
                    .put("kind", seg.kind.name)
                    .put("confidence", seg.confidence.toDouble())
            )
        }
        return arr
    }
}

data class DetectorOptions(
    val musicStartScore: Float = 0.36f,
    val musicContinueScore: Float = 0.20f,
    val minMusicMs: Long = 1200L,
    val bridgeGapMs: Long = 1500L,
    val silenceRms: Float = 0.0025f
) {
    init {
        require(0f <= musicContinueScore && musicContinueScore <= musicStartScore && musicStartScore <= 1f)
        require(minMusicMs > 0L && bridgeGapMs >= 0L && silenceRms in 0f..1f)
    }
}

internal data class FrameScores(
    val music: Float,
    val speech: Float,
    val silence: Float,
    val noise: Float
) {
    private val ordinaryKind: AudioKind
        get() = when {
            silence >= 0.65f && silence > speech && silence > noise -> AudioKind.SILENCE
            speech >= 0.25f && speech >= noise * 0.75f -> AudioKind.SPEECH
            else -> AudioKind.BACKGROUND_NOISE
        }

    fun label(isMusic: Boolean): AudioKind = if (isMusic) AudioKind.MUSIC else ordinaryKind

    fun confidence(kind: AudioKind): Float = when (kind) {
        AudioKind.MUSIC -> music
        AudioKind.SPEECH -> speech
        AudioKind.SILENCE -> silence
        AudioKind.BACKGROUND_NOISE -> noise
    }
}
