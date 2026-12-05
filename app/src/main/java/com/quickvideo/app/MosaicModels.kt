package com.quickvideo.app

import java.util.UUID
import kotlin.math.roundToLong

enum class DistortionType(val label: String) { MOSAIC("모자이크"), BLUR("블러") }

/** Source timestamps and source-image normalized coordinates survive trims, splits and speed edits. */
data class MosaicRegion(
    val id: String = UUID.randomUUID().toString(),
    val startMs: Long,
    val endMs: Long,
    val left: Float = 0.3f,
    val top: Float = 0.25f,
    val right: Float = 0.7f,
    val bottom: Float = 0.55f,
    val type: DistortionType = DistortionType.MOSAIC,
    val strength: Float = 0.5f
) {
    fun activeAt(sourceMs: Long) = sourceMs >= startMs && sourceMs < endMs
}

data class MosaicPlacement(val clipIndex: Int, val region: MosaicRegion, val startMs: Long, val endMs: Long)

object MosaicOperations {
    const val MIN_DURATION_MS = 100L
    const val MAX_SIMULTANEOUS = 8
    fun active(clip: VideoClip, sourceMs: Long) = clip.mosaics.filter { it.activeAt(sourceMs) }
    fun placements(clips: List<VideoClip>): List<MosaicPlacement> = TimelineOperations.placements(clips).flatMap { p ->
        p.clip.mosaics.mapNotNull { r ->
            val start = maxOf(r.startMs, p.clip.trimStartMs)
            val end = minOf(r.endMs, p.clip.trimEndMs)
            if (end <= start) null else MosaicPlacement(p.index, r,
                p.timelineStartMs + ((start - p.clip.trimStartMs) / p.clip.speed).roundToLong(),
                p.timelineStartMs + ((end - p.clip.trimStartMs) / p.clip.speed).roundToLong())
        }
    }
    fun update(clips: List<VideoClip>, index: Int, region: MosaicRegion): List<VideoClip> {
        require(index in clips.indices)
        val clip = clips[index]
        require(region.startMs >= 0 && region.endMs <= clip.sourceDurationMs && region.endMs - region.startMs >= MIN_DURATION_MS)
        require(listOf(region.left, region.top, region.right, region.bottom).all { it.isFinite() && it in 0f..1f })
        require(region.right - region.left >= 0.03f && region.bottom - region.top >= 0.03f)
        require(region.strength.isFinite() && region.strength in 0.01f..1f)
        val regions = clip.mosaics.filterNot { it.id == region.id } + region
        // End-exclusive intervals: ending and beginning at the same time do not overlap.
        val events = regions.flatMap { listOf(it.startMs to 1, it.endMs to -1) }.sortedWith(compareBy({ it.first }, { it.second }))
        var count = 0
        for ((_, delta) in events) { count += delta; require(count <= MAX_SIMULTANEOUS) { "한 장면에 겹치는 효과는 최대 8개예요." } }
        return clips.mapIndexed { i, c -> if (i == index) c.copy(mosaics = regions.sortedBy { it.startMs }) else c }
    }
    fun delete(clips: List<VideoClip>, index: Int, id: String) = clips.mapIndexed { i, c ->
        if (i == index) c.copy(mosaics = c.mosaics.filterNot { it.id == id }) else c
    }
}
