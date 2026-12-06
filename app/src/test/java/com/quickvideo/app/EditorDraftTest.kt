package com.quickvideo.app

import org.junit.Assert.*
import org.junit.Test

class EditorDraftTest {
    @Test fun draftRoundTripPreservesAllFieldsIncluding4xScaleAndBlurs() {
        val clip1 = VideoClip(
            id = "clip-a",
            uri = null,
            title = "class_1 \"morning\".mp4",
            sourceDurationMs = 10_000L,
            trimStartMs = 1_000L,
            trimEndMs = 7_000L,
            speed = 2.0f,
            isMuted = true,
            rotationDegrees = -45.5f,
            scaleFactor = 4.0f,
            isMirrored = true,
            positionX = 0.45f,
            positionY = -0.75f,
            width = 1080,
            height = 1920,
            mosaics = listOf(
                MosaicRegion(
                    id = "m-1",
                    startMs = 1_500L,
                    endMs = 3_500L,
                    left = 0.1f,
                    top = 0.2f,
                    right = 0.8f,
                    bottom = 0.9f,
                    type = DistortionType.BLUR,
                    strength = 0.65f
                )
            )
        )
        val clip2 = VideoClip(
            id = "clip-b",
            uri = null,
            title = "class_2.mp4",
            sourceDurationMs = 8_000L,
            trimStartMs = 500L,
            trimEndMs = 4_500L,
            speed = 1.0f,
            scaleFactor = 3.5f,
            mosaics = listOf(
                MosaicRegion(id = "m-2", startMs = 500L, endMs = 2_000L, type = DistortionType.MOSAIC, strength = 0.7f)
            )
        )
        val draft = EditorDraft(
            savedAtMs = 1_700_000_000_000L,
            aspectRatio = AspectRatioOption.SHORTS_9_16,
            selectedClipIndex = 1,
            playheadMs = 4_500L,
            clips = listOf(clip1, clip2),
            selectedClipId = "clip-b"
        )

        val json = EditorDraftStore.serialize(draft) { "content://media/external/video/media/42" }
        val restored = EditorDraftStore.deserialize(json) { null }
        assertNotNull(restored)
        restored!!

        assertEquals(draft.savedAtMs, restored.savedAtMs)
        assertEquals(AspectRatioOption.SHORTS_9_16, restored.aspectRatio)
        assertEquals(1, restored.selectedClipIndex)
        assertEquals("clip-b", restored.selectedClipId)
        assertEquals(4_500L, restored.playheadMs)
        assertEquals(7_000L, restored.totalDurationMs)
        assertEquals(2, restored.distortionCount)

        val r1 = restored.clips[0]
        assertEquals("clip-a", r1.id)
        assertEquals("class_1 \"morning\".mp4", r1.title)
        assertEquals(1_000L, r1.trimStartMs)
        assertEquals(7_000L, r1.trimEndMs)
        assertEquals(2.0f, r1.speed, 0.001f)
        assertTrue(r1.isMuted)
        assertTrue(r1.isMirrored)
        assertEquals(-45.5f, r1.rotationDegrees, 0.001f)
        assertEquals(4.0f, r1.scaleFactor, 0.001f)
        assertEquals(0.45f, r1.positionX, 0.001f)
        assertEquals(-0.75f, r1.positionY, 0.001f)
        assertEquals(1, r1.mosaics.size)
        assertEquals(DistortionType.BLUR, r1.mosaics[0].type)
        assertEquals(0.65f, r1.mosaics[0].strength, 0.001f)

        val r2 = restored.clips[1]
        assertEquals(3.5f, r2.scaleFactor, 0.001f)
        assertEquals(DistortionType.MOSAIC, r2.mosaics[0].type)
    }

    @Test fun resolveAccessiblePreservesSelectedClipIdAndClipLocalPlayheadWhenLeadingClipMissing() {
        val clipA = VideoClip(id = "A", uri = null, title = "A", sourceDurationMs = 10_000L)
        val clipB = VideoClip(id = "B", uri = null, title = "B", sourceDurationMs = 10_000L)
        val clipC = VideoClip(id = "C", uri = null, title = "C", sourceDurationMs = 10_000L)
        // Viewing B at +5s => global playhead 15_000ms, selected index 1 ("B")
        val draft = EditorDraft(
            savedAtMs = 1234L,
            aspectRatio = AspectRatioOption.AUTO,
            selectedClipIndex = 1,
            playheadMs = 15_000L,
            clips = listOf(clipA, clipB, clipC),
            selectedClipId = "B"
        )

        val resolution = EditorDraftStore.resolveAccessible(draft) { it.id != "A" }
        assertTrue(resolution.hasMissing)
        assertEquals(1, resolution.missingCount)
        assertEquals(3, resolution.totalCount)
        val remapped = resolution.accessibleDraft!!
        assertEquals(listOf("B", "C"), remapped.clips.map { it.id })
        // Must stay on B (new index 0) at B+5s = 5_000ms, NOT C at 15_000ms!
        assertEquals(0, remapped.selectedClipIndex)
        assertEquals("B", remapped.selectedClipId)
        assertEquals(5_000L, remapped.playheadMs)
    }

    @Test fun resolveAccessibleReturnsNullDraftWhenAllClipsMissingWithoutDroppingCounts() {
        val clipA = VideoClip(id = "A", uri = null, title = "A", sourceDurationMs = 5_000L)
        val draft = EditorDraft(1L, AspectRatioOption.AUTO, 0, 1_000L, listOf(clipA))
        val resolution = EditorDraftStore.resolveAccessible(draft) { false }
        assertNull(resolution.accessibleDraft)
        assertEquals(1, resolution.missingCount)
        assertEquals(1, resolution.totalCount)
    }

    @Test fun deserializeHandlesBlankOrCorruptPayloadGracefully() {
        assertNull(EditorDraftStore.deserialize(""))
        assertNull(EditorDraftStore.deserialize("   "))
        assertNull(EditorDraftStore.deserialize("{corrupt-json"))
    }

    @Test fun staleGenerationTaskCannotOverwriteNewerSyncSaveOrClear() {
        // Simulate async task A queued at gen=1, then newer sync save B at gen=2 completes first
        assertTrue(EditorDraftStore.shouldCommitGeneration(taskGen = 2L, currentGen = 2L))
        assertFalse(EditorDraftStore.shouldCommitGeneration(taskGen = 1L, currentGen = 2L))

        // Simulate clear at gen=3 superseding both queued gen=1 and gen=2 writes
        assertTrue(EditorDraftStore.shouldCommitGeneration(taskGen = 3L, currentGen = 3L))
        assertFalse(EditorDraftStore.shouldCommitGeneration(taskGen = 2L, currentGen = 3L))
    }
}
