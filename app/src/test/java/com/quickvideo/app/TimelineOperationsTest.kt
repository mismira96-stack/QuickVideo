package com.quickvideo.app

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineOperationsTest {

    private val dummyUri: Uri? = null

    private fun sampleClip(
        durationMs: Long = 10_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = durationMs,
        speed: Float = 1.0f
    ): VideoClip = VideoClip(
        uri = dummyUri,
        title = "sample.mp4",
        sourceDurationMs = durationMs,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed
    )

    @Test
    fun splitAtDividesClipIntoTwoContiguousClips() {
        val initial = listOf(sampleClip(10_000L))
        val split = TimelineOperations.splitAt(initial, 4_000L)
        assertNotNull(split)
        val (clips, selectedIdx) = split!!
        assertEquals(2, clips.size)
        assertEquals(1, selectedIdx)
        assertEquals(0L, clips[0].trimStartMs)
        assertEquals(4_000L, clips[0].trimEndMs)
        assertEquals(4_000L, clips[1].trimStartMs)
        assertEquals(10_000L, clips[1].trimEndMs)
        assertEquals(10_000L, TimelineOperations.totalDurationMs(clips))
    }

    @Test
    fun splitNearClipEdgesIsRejected() {
        val initial = listOf(sampleClip(5_000L))
        assertNull(TimelineOperations.splitAt(initial, 100L))
        assertNull(TimelineOperations.splitAt(initial, 4_900L))
    }

    @Test
    fun trimFromHereCutsBeforePlayheadAndUpdatesPlayhead() {
        val initial = listOf(
            sampleClip(6_000L),
            sampleClip(8_000L)
        )
        // At 8_500ms => 2_500ms inside second clip
        val res = TimelineOperations.trimFromHere(initial, 8_500L)
        assertNotNull(res)
        val (updated, newPlayhead) = res!!
        assertEquals(2_500L, updated[1].trimStartMs)
        assertEquals(8_000L, updated[1].trimEndMs)
        assertEquals(6_000L, newPlayhead)
        assertEquals(11_500L, TimelineOperations.totalDurationMs(updated))
    }

    @Test
    fun trimToHereCutsAfterPlayheadAndMovesPlayheadToClipEnd() {
        val initial = listOf(sampleClip(10_000L))
        val res = TimelineOperations.trimToHere(initial, 6_200L)
        assertNotNull(res)
        val (updated, newPlayhead) = res!!
        assertEquals(0L, updated[0].trimStartMs)
        assertEquals(6_200L, updated[0].trimEndMs)
        assertEquals(6_200L, newPlayhead)
    }

    @Test
    fun speedAdjustmentScalesTimelineDurationUpTo2x() {
        val initial = listOf(sampleClip(10_000L))
        val at2x = TimelineOperations.updateClipSpeed(initial, 0, 2.0f)
        assertEquals(2.0f, at2x[0].speed, 0.001f)
        assertEquals(5_000L, TimelineOperations.totalDurationMs(at2x))

        // Splitting a 2.0x clip at timeline 2_000ms should split source at 4_000ms
        val split = TimelineOperations.splitAt(at2x, 2_000L)
        assertNotNull(split)
        val (parts, _) = split!!
        assertEquals(4_000L, parts[0].trimEndMs)
        assertEquals(4_000L, parts[1].trimStartMs)
    }

    @Test
    fun dateGroupingCreatesHeadersAndVideoEntriesInOrder() {
        val now = 1_760_000_000_000L
        val videos = listOf(
            GalleryVideoItem(1L, dummyUri, "a.mp4", 3000L, now / 1000L, 1080, 1920, 100L),
            GalleryVideoItem(2L, dummyUri, "b.mp4", 5000L, (now - 86_400_000L) / 1000L, 1080, 1920, 100L)
        )
        val grouped = VideoRepository.groupByDate(videos, now)
        assertEquals(4, grouped.size)
        assertTrue(grouped[0] is GalleryListItem.DateHeader)
        assertEquals("오늘", (grouped[0] as GalleryListItem.DateHeader).dateLabel)
        assertTrue(grouped[2] is GalleryListItem.DateHeader)
        assertEquals("어제", (grouped[2] as GalleryListItem.DateHeader).dateLabel)
    }

    @Test
    fun muteAndRotateClipOperationsUpdateStateAndPortraitDimensions() {
        val initial = listOf(sampleClip(5_000L))
        val muted = TimelineOperations.toggleClipMute(initial, 0)
        assertTrue(muted[0].isMuted)

        val rotated90 = TimelineOperations.rotateClip90(muted, 0)
        assertEquals(90f, rotated90[0].rotationDegrees, 0.01f)
        assertEquals(1920, rotated90[0].effectiveWidth)
        assertEquals(1080, rotated90[0].effectiveHeight)

        // Free-angle drag rotate, pinch scale, and horizontal mirror flip
        val transformed = TimelineOperations.updateClipTransform(rotated90, 0, rotationDegrees = -32.5f, scaleFactor = 1.45f)
        assertEquals(-32.5f, transformed[0].rotationDegrees, 0.01f)
        assertEquals(1.45f, transformed[0].scaleFactor, 0.01f)

        val mirrored = TimelineOperations.toggleClipMirror(transformed, 0)
        assertTrue(mirrored[0].isMirrored)

        val reset = TimelineOperations.resetClipTransform(mirrored, 0)
        assertEquals(0f, reset[0].rotationDegrees, 0.01f)
        assertEquals(1.0f, reset[0].scaleFactor, 0.01f)
        assertEquals(false, reset[0].isMirrored)

        // Trim restore to very start (처음부터 moves playhead to 0L start) and very end (끝까지 keeps playhead at seam)
        val trimmed = listOf(sampleClip(10_000L, trimStartMs = 2_000L, trimEndMs = 7_000L))
        val restoredStart = TimelineOperations.trimToVeryStart(trimmed, 0L)
        assertNotNull(restoredStart)
        assertEquals(0L, restoredStart!!.first[0].trimStartMs)
        assertEquals(0L, restoredStart.second) // playhead moves to the restored 00:00 start
        val restoredEnd = TimelineOperations.trimToVeryEnd(restoredStart.first, restoredStart.second)
        assertNotNull(restoredEnd)
        assertEquals(10_000L, restoredEnd!!.first[0].trimEndMs)
        assertEquals(7_000L, restoredEnd.second) // playhead stays at the 7_000ms seam

        // Sequential workflow: 여기까지 (at 4s) -> (export) -> 끝까지 (re-attach 4s..10s, playhead at 4s) -> 여기부터 (cut 0s..4s)
        val fullClip = listOf(sampleClip(10_000L))
        val (firstCut, playheadAfterToHere) = TimelineOperations.trimToHere(fullClip, 4_000L)!!
        assertEquals(4_000L, firstCut[0].trimEndMs)
        assertEquals(4_000L, playheadAfterToHere)

        val (reattached, playheadAfterToVeryEnd, modified) = TimelineOperations.trimToVeryEnd(firstCut, playheadAfterToHere)!!
        assertTrue(modified)
        assertEquals(10_000L, reattached[0].trimEndMs)
        assertEquals(4_000L, playheadAfterToVeryEnd)

        val (nextSegment, playheadAfterFromHere) = TimelineOperations.trimFromHere(reattached, playheadAfterToVeryEnd)!!
        assertEquals(4_000L, nextSegment[0].trimStartMs)
        assertEquals(10_000L, nextSegment[0].trimEndMs)
        assertEquals(0L, playheadAfterFromHere)

        // Portrait 1080x1920 export at 1080p preserves 1080x1920
        val (portW, portH) = VideoExporter.computeOutputDimensions(
            initial[0],
            ExportResolution.FHD_1080P,
            AspectRatioOption.AUTO
        )
        assertEquals(1080, portW)
        assertEquals(1920, portH)

        // AUTO keeps the first source clip's canvas (1080x1920) even when rotated inside the canvas;
        // explicit YOUTUBE_16_9 outputs 1920x1080.
        val (autoRotW, autoRotH) = VideoExporter.computeOutputDimensions(
            rotated90[0],
            ExportResolution.FHD_1080P,
            AspectRatioOption.AUTO
        )
        assertEquals(1080, autoRotW)
        assertEquals(1920, autoRotH)

        val (landW, landH) = VideoExporter.computeOutputDimensions(
            rotated90[0],
            ExportResolution.FHD_1080P,
            AspectRatioOption.YOUTUBE_16_9
        )
        assertEquals(1920, landW)
        assertEquals(1080, landH)
    }

    @Test
    fun leftTrimHandleAnchorsRightEdgeAndUpdatesTrimStartCorrectly() {
        val initial = listOf(sampleClip(10_000L))

        // Dragging left handle right by 2.5s trims start to 2_500ms and shrinks timeline end from 10_000 to 7_500ms
        val trimmedIn = TimelineOperations.updateClipTrim(initial, 0, 2_500L, 10_000L)
        assertEquals(2_500L, trimmedIn[0].trimStartMs)
        assertEquals(10_000L, trimmedIn[0].trimEndMs)
        assertEquals(7_500L, TimelineOperations.totalDurationMs(trimmedIn))

        // Viewport center shifts by -2_500ms so right edge stays fixed on screen and left handle moves +2_500ms under finger
        val shiftedViewportIn = VlloTimelineView.computeLeftTrimViewportCenterMs(
            initialViewportMs = 0L,
            initialClipEndTimelineMs = 10_000L,
            newClipEndTimelineMs = 7_500L
        )
        assertEquals(-2_500L, shiftedViewportIn)
        assertEquals(10_000L, 7_500L - shiftedViewportIn) // right edge offset unchanged
        assertEquals(2_500L, 0L - shiftedViewportIn) // left handle moved +2_500ms right

        // Extending left handle back out by 1s (from 2_500ms -> 1_500ms) shifts viewport center forward by +1_000ms
        val extendedOut = TimelineOperations.updateClipTrim(trimmedIn, 0, 1_500L, 10_000L)
        assertEquals(1_500L, extendedOut[0].trimStartMs)
        assertEquals(8_500L, TimelineOperations.totalDurationMs(extendedOut))
        val shiftedViewportOut = VlloTimelineView.computeLeftTrimViewportCenterMs(
            initialViewportMs = 0L,
            initialClipEndTimelineMs = 7_500L,
            newClipEndTimelineMs = 8_500L
        )
        assertEquals(1_000L, shiftedViewportOut)
        assertEquals(7_500L, 8_500L - shiftedViewportOut) // right edge stays fixed
        assertEquals(-1_000L, 0L - shiftedViewportOut) // left handle moved -1_000ms left

        // Clamping respects 0L lower bound and MIN_CLIP_SOURCE_MS minimum clip length
        val clampedLow = TimelineOperations.updateClipTrim(trimmedIn, 0, -500L, 10_000L)
        assertEquals(0L, clampedLow[0].trimStartMs)
        val clampedHigh = TimelineOperations.updateClipTrim(trimmedIn, 0, 9_950L, 10_000L)
        assertEquals(10_000L - VideoClip.MIN_CLIP_SOURCE_MS, clampedHigh[0].trimStartMs)
    }
}
