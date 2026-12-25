package com.quickvideo.app

import com.quickvideo.app.musicdetector.AudioAnalysis
import com.quickvideo.app.musicdetector.AudioKind
import com.quickvideo.app.musicdetector.AudioSegment
import java.util.UUID
import kotlin.math.roundToLong

/**
 * A detected music segment clipped to the active clip's trim range, paired with its
 * immutable original source span ([sourceStartMs], [sourceEndMs]) so UI selection state
 * remains stable across clip trims and Undo.
 */
data class VisibleMusicSpan(
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val segment: AudioSegment
) {
    val key: Pair<Long, Long>
        get() = sourceStartMs to sourceEndMs
}

/**
 * Pure timeline operations for applying detected music segments to a selected clip:
 * either splitting at music boundaries or keeping only the chosen music segments.
 */
object MusicCuts {

    /**
     * Returns detected music segments clipped to the selected clip's active trim range,
     * preserving each segment's original source-time key.
     */
    fun visibleMusicSpans(clip: VideoClip, analysis: AudioAnalysis): List<VisibleMusicSpan> {
        return analysis.musicSegments.mapNotNull { seg ->
            val start = maxOf(seg.startMs, clip.trimStartMs)
            val end = minOf(seg.endMs, clip.trimEndMs)
            if (end - start >= VideoClip.MIN_CLIP_SOURCE_MS) {
                VisibleMusicSpan(
                    sourceStartMs = seg.startMs,
                    sourceEndMs = seg.endMs,
                    segment = seg.copy(startMs = start, endMs = end)
                )
            } else {
                null
            }
        }
    }

    /**
     * Returns detected music segments clipped to the selected clip's active trim range.
     */
    fun visibleMusicSegments(clip: VideoClip, analysis: AudioAnalysis): List<AudioSegment> =
        visibleMusicSpans(clip, analysis).map { it.segment }

    /**
     * Computes timeline-duration totals per [AudioKind] scoped to [clip]'s active trim range and speed.
     */
    fun clipDurationByKindMs(clip: VideoClip, analysis: AudioAnalysis): Map<AudioKind, Long> {
        val totals = mutableMapOf<AudioKind, Long>()
        for (kind in AudioKind.entries) totals[kind] = 0L
        val speed = clip.speed.coerceIn(0.25f, 2.0f).toDouble()
        for (seg in analysis.timeline) {
            val start = maxOf(seg.startMs, clip.trimStartMs)
            val end = minOf(seg.endMs, clip.trimEndMs)
            if (end > start) {
                val tlMs = ((end - start).toDouble() / speed).roundToLong()
                totals[seg.kind] = (totals[seg.kind] ?: 0L) + tlMs
            }
        }
        return totals
    }

    /**
     * Computes valid source-time split boundaries inside [clip] for the given music [segments].
     * Guarantees every resulting piece is at least [VideoClip.MIN_CLIP_SOURCE_MS] long.
     */
    fun boundaries(clip: VideoClip, segments: List<AudioSegment>): List<Long> {
        val rawPoints = segments
            .flatMap { listOf(it.startMs, it.endMs) }
            .distinct()
            .sorted()
        var previous = clip.trimStartMs
        val valid = ArrayList<Long>()
        for (point in rawPoints) {
            if (point - previous >= VideoClip.MIN_CLIP_SOURCE_MS &&
                clip.trimEndMs - point >= VideoClip.MIN_CLIP_SOURCE_MS
            ) {
                valid.add(point)
                previous = point
            }
        }
        return valid
    }

    fun boundaries(clip: VideoClip, analysis: AudioAnalysis): List<Long> =
        boundaries(clip, visibleMusicSegments(clip, analysis))

    /**
     * Splits [clips] at [clipIndex] along all sorted source-time [boundaries].
     */
    fun split(clips: List<VideoClip>, clipIndex: Int, boundaries: List<Long>): List<VideoClip> {
        var currentClips = clips
        var currentIndex = clipIndex
        for (boundaryMs in boundaries) {
            val res = TimelineOperations.splitAtSource(currentClips, currentIndex, boundaryMs) ?: continue
            currentClips = res.first
            currentIndex = res.second
        }
        return currentClips
    }

    /**
     * Replaces [clips]`[clipIndex]` with contiguous trimmed clips for each chosen music segment,
     * removing non-music gaps (speech/silence/waiting) in one step.
     */
    fun keepOnlySegments(
        clips: List<VideoClip>,
        clipIndex: Int,
        segments: List<AudioSegment>
    ): List<VideoClip>? {
        val clip = clips.getOrNull(clipIndex) ?: return null
        val normalized = segments
            .sortedBy { it.startMs }
            .mapNotNull { seg ->
                val start = maxOf(seg.startMs, clip.trimStartMs)
                val end = minOf(seg.endMs, clip.trimEndMs)
                if (end - start >= VideoClip.MIN_CLIP_SOURCE_MS) start to end else null
            }
        if (normalized.isEmpty()) return null

        // Merge any touching/overlapping ranges just in case
        val merged = ArrayList<Pair<Long, Long>>()
        for ((s, e) in normalized) {
            val last = merged.lastOrNull()
            if (last != null && s <= last.second) {
                merged[merged.lastIndex] = last.first to maxOf(last.second, e)
            } else {
                merged.add(s to e)
            }
        }
        if (merged.size == 1 &&
            merged[0].first == clip.trimStartMs &&
            merged[0].second == clip.trimEndMs
        ) {
            return null
        }

        val replacement = merged.map { (startMs, endMs) ->
            clip.copy(
                id = UUID.randomUUID().toString(),
                trimStartMs = startMs,
                trimEndMs = endMs
            )
        }
        val mutable = clips.toMutableList()
        mutable.removeAt(clipIndex)
        mutable.addAll(clipIndex, replacement)
        return mutable
    }
}

/**
 * Pure validation helper ensuring async audio analysis results and cut actions
 * are never applied to a different source video after clip deletion or selection changes.
 */
internal object MusicCutTargetResolver {

    /**
     * Returns the clip index to bind [analyzedUri]'s result to, prioritizing the currently
     * selected clip when it belongs to [analyzedUri], or -1 if the user is now on a different
     * video (or the analyzed clip was deleted leaving only unrelated videos).
     */
    fun resolveCompletionTarget(
        clips: List<VideoClip>,
        analyzedUri: String,
        selectedIndex: Int,
        uriOf: (VideoClip) -> String? = { it.uri?.toString() }
    ): Int {
        val selected = clips.getOrNull(selectedIndex)
        if (selected != null && uriOf(selected) == analyzedUri) {
            return selectedIndex
        }
        return -1
    }

    /**
     * Validates that the currently selected clip at [selectedIndex] matches the panel's
     * bound clip ID and source URI right before applying a split or keep-only mutation.
     */
    fun resolveActionTarget(
        clips: List<VideoClip>,
        selectedIndex: Int,
        boundClipId: String?,
        boundUri: String?,
        uriOf: (VideoClip) -> String? = { it.uri?.toString() }
    ): Int {
        if (boundClipId == null || boundUri == null) return -1
        val selected = clips.getOrNull(selectedIndex) ?: return -1
        return if (selected.id == boundClipId && uriOf(selected) == boundUri) {
            selectedIndex
        } else {
            -1
        }
    }
}
