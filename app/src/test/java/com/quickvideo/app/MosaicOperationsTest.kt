package com.quickvideo.app

import org.junit.Assert.*
import org.junit.Test

class MosaicOperationsTest {
    private fun clip() = VideoClip(uri = null, title = "fixture", sourceDurationMs = 12_000)
    @Test fun separateIntervalsLeaveGapsAndEndIsExclusive() {
        var clips = listOf(clip())
        clips = MosaicOperations.update(clips, 0, MosaicRegion(startMs = 1000, endMs = 2000))
        clips = MosaicOperations.update(clips, 0, MosaicRegion(startMs = 4000, endMs = 5000))
        assertEquals(1, MosaicOperations.active(clips[0], 1000).size)
        assertTrue(MosaicOperations.active(clips[0], 2000).isEmpty())
        assertTrue(MosaicOperations.active(clips[0], 3000).isEmpty())
        assertEquals(1, MosaicOperations.active(clips[0], 4999).size)
    }
    @Test fun splitTrimAndSpeedPreserveSourceIntervals() {
        val r = MosaicRegion(startMs = 2000, endMs = 8000)
        val clips = listOf(clip().copy(trimStartMs = 1000, trimEndMs = 11000, speed = 2f, mosaics = listOf(r)))
        val split = TimelineOperations.splitAt(clips, 2500)!!.first
        assertEquals(listOf(r), split[0].mosaics)
        assertEquals(listOf(r), split[1].mosaics)
        val p = MosaicOperations.placements(split)
        assertEquals(listOf(500L, 2500L), p.map { it.startMs })
        assertEquals(listOf(2500L, 3500L), p.map { it.endMs })
        assertTrue(MosaicOperations.placements(listOf(clip().copy(trimStartMs=9000, mosaics=listOf(r)))).isEmpty())
    }
    @Test fun updateAndDeleteAreImmutableForUndo() {
        val before = listOf(clip())
        val r = MosaicRegion(startMs=1000,endMs=2000)
        val added = MosaicOperations.update(before,0,r)
        val moved = MosaicOperations.update(added,0,r.copy(left=.1f))
        assertTrue(before[0].mosaics.isEmpty())
        assertEquals(.3f,added[0].mosaics.single().left)
        assertEquals(.1f,moved[0].mosaics.single().left)
        assertTrue(MosaicOperations.delete(moved,0,r.id)[0].mosaics.isEmpty())
    }
    @Test fun rejectsInvalidGeometryAndTooManyOverlapsButAllowsUnlimitedSeparateRanges() {
        var clips = listOf(clip())
        repeat(8) { clips=MosaicOperations.update(clips,0,MosaicRegion(startMs=0,endMs=1000)) }
        assertThrows(IllegalArgumentException::class.java) { MosaicOperations.update(clips,0,MosaicRegion(startMs=0,endMs=1000)) }
        repeat(30) { val start=1000L+it*200; clips=MosaicOperations.update(clips,0,MosaicRegion(startMs=start,endMs=start+100)) }
        assertEquals(38,clips[0].mosaics.size)
        for(r in listOf(
            MosaicRegion(startMs=0,endMs=99),
            MosaicRegion(startMs=0,endMs=1000,left=Float.NaN),
            MosaicRegion(startMs=0,endMs=1000,right=1.1f),
            MosaicRegion(startMs=0,endMs=1000,strength=0f),
            MosaicRegion(startMs=0,endMs=1000,strength=1.1f),
            MosaicRegion(startMs=0,endMs=1000,strength=Float.NaN)
        )) {
            assertThrows(IllegalArgumentException::class.java) { MosaicOperations.update(listOf(clip()),0,r) }
        }
    }

    @Test fun blurTypeAndStrengthSurviveSplitAndUpdate() {
        val blur = MosaicRegion(startMs = 1000, endMs = 6000, type = DistortionType.BLUR, strength = 0.75f)
        val added = MosaicOperations.update(listOf(clip()), 0, blur)
        assertEquals(DistortionType.BLUR, added[0].mosaics.single().type)
        assertEquals(0.75f, added[0].mosaics.single().strength, 0.001f)
        val split = TimelineOperations.splitAt(added, 3000)!!.first
        assertEquals(DistortionType.BLUR, split[0].mosaics.single().type)
        assertEquals(0.75f, split[1].mosaics.single().strength, 0.001f)
    }
}
