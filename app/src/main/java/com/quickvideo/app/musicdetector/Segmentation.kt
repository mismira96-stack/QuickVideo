package com.quickvideo.app.musicdetector

import kotlin.math.min

internal const val HOP_MS = 480L

/**
 * Hysteresis music segmenter over 480ms YAMNet frame scores.
 * Requires 2 consecutive onset frames >= musicStartScore, bridges short dips <= bridgeGapMs
 * while scores stay >= musicContinueScore, and drops music spans shorter than minMusicMs.
 */
internal fun segment(
    frames: List<FrameScores>,
    durationMs: Long,
    options: DetectorOptions
): List<AudioSegment> {
    val count = min(frames.size, ((durationMs + HOP_MS - 1L) / HOP_MS).toInt()).coerceAtLeast(0)
    val isMusic = BooleanArray(count)

    var i = 0
    while (i + 1 < count) {
        if (frames[i].music >= options.musicStartScore &&
            frames[i + 1].music >= options.musicStartScore
        ) {
            var j = i + 2
            var musicDurationMs = min(durationMs, j.toLong() * HOP_MS) - i.toLong() * HOP_MS
            var lastMusic = i + 1
            while (j < count && (j - lastMusic - 1).toLong() * HOP_MS <= options.bridgeGapMs) {
                if (frames[j].music >= options.musicContinueScore) {
                    musicDurationMs += min(HOP_MS, durationMs - j.toLong() * HOP_MS)
                    lastMusic = j
                }
                j++
            }
            if (musicDurationMs >= options.minMusicMs) {
                isMusic.fill(true, i, lastMusic + 1)
                i = j
                continue
            }
        }
        i++
    }

    val segments = ArrayList<AudioSegment>()
    var k = 0
    while (k < count) {
        val kind = frames[k].label(isMusic[k])
        val startMs = k.toLong() * HOP_MS
        var weightedConf = 0.0
        var endMs: Long
        var next = k
        while (true) {
            val frameEndMs = min(durationMs, (next + 1).toLong() * HOP_MS)
            val frameDurMs = min(HOP_MS, frameEndMs - next.toLong() * HOP_MS)
            weightedConf += (frames[next].confidence(kind) * frameDurMs.toFloat()).toDouble()
            endMs = frameEndMs
            next++
            if (next >= count || frames[next].label(isMusic[next]) != kind) {
                break
            }
        }
        val spanMs = (endMs - startMs).coerceAtLeast(1L)
        segments.add(
            AudioSegment(
                startMs = startMs,
                endMs = endMs,
                kind = kind,
                confidence = (weightedConf / spanMs.toDouble()).toFloat()
            )
        )
        k = next
    }
    return segments
}
