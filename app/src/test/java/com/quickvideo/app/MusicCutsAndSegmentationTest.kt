package com.quickvideo.app

import com.quickvideo.app.musicdetector.AudioAnalysis
import com.quickvideo.app.musicdetector.AudioKind
import com.quickvideo.app.musicdetector.AudioSegment
import com.quickvideo.app.musicdetector.DetectorOptions
import com.quickvideo.app.musicdetector.FrameScores
import com.quickvideo.app.musicdetector.HOP_MS
import com.quickvideo.app.musicdetector.segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MusicCutsAndSegmentationTest {

    private fun clip(
        durationMs: Long = 30_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = durationMs,
        speed: Float = 1.0f,
        rotationDegrees: Float = 0f
    ) = VideoClip(
        uri = null,
        title = "lesson.mp4",
        sourceDurationMs = durationMs,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        rotationDegrees = rotationDegrees
    )

    @Test
    fun segmentationDetectsMusicBridgesShortGapAndRejectsSingleSpike() {
        val speech = FrameScores(music = 0.05f, speech = 0.85f, silence = 0.05f, noise = 0.05f)
        val strongMusic = FrameScores(music = 0.72f, speech = 0.05f, silence = 0.02f, noise = 0.05f)
        val softMusic = FrameScores(music = 0.25f, speech = 0.20f, silence = 0.05f, noise = 0.05f)
        val briefDip = FrameScores(music = 0.10f, speech = 0.60f, silence = 0.05f, noise = 0.05f)

        // Frame timeline (each frame = 480ms):
        // 0..1: speech
        // 2: single spike (should NOT become music)
        // 3..4: speech
        // 5..6: onset strongMusic (2 consecutive >= 0.36)
        // 7..8: briefDip (2 frames = 960ms <= 1500ms bridgeGapMs)
        // 9..11: softMusic (>= 0.20 continueScore) -> total music duration = 5*480 = 2400ms >= 1200ms
        // 12..14: speech
        val frames = listOf(
            speech, speech,
            strongMusic,
            speech, speech,
            strongMusic, strongMusic,
            briefDip, briefDip,
            softMusic, softMusic, softMusic,
            speech, speech, speech
        )
        val durationMs = frames.size * HOP_MS
        val segments = segment(frames, durationMs, DetectorOptions())
        val music = segments.filter { it.kind == AudioKind.MUSIC }

        assertEquals(1, music.size)
        assertEquals(5 * HOP_MS, music[0].startMs)
        assertEquals(12 * HOP_MS, music[0].endMs)
    }

    @Test
    fun boundariesAndSplitCutSelectedClipAtMusicEdges() {
        val analysis = AudioAnalysis(
            durationMs = 30_000L,
            analysisTimeMs = 420L,
            timeline = listOf(
                AudioSegment(0L, 4_000L, AudioKind.SPEECH, 0.8f),
                AudioSegment(4_000L, 12_000L, AudioKind.MUSIC, 0.9f),
                AudioSegment(12_000L, 18_000L, AudioKind.SPEECH, 0.7f),
                AudioSegment(18_000L, 26_000L, AudioKind.MUSIC, 0.85f),
                AudioSegment(26_000L, 30_000L, AudioKind.SILENCE, 0.95f)
            ),
            hasAudioTrack = true
        )
        val initial = listOf(clip(30_000L))
        val visible = MusicCuts.visibleMusicSegments(initial[0], analysis)
        assertEquals(2, visible.size)

        val boundaries = MusicCuts.boundaries(initial[0], visible)
        assertEquals(listOf(4_000L, 12_000L, 18_000L, 26_000L), boundaries)

        val splitClips = MusicCuts.split(initial, 0, boundaries)
        assertEquals(5, splitClips.size)
        assertEquals(0L to 4_000L, splitClips[0].trimStartMs to splitClips[0].trimEndMs)
        assertEquals(4_000L to 12_000L, splitClips[1].trimStartMs to splitClips[1].trimEndMs)
        assertEquals(12_000L to 18_000L, splitClips[2].trimStartMs to splitClips[2].trimEndMs)
        assertEquals(18_000L to 26_000L, splitClips[3].trimStartMs to splitClips[3].trimEndMs)
        assertEquals(26_000L to 30_000L, splitClips[4].trimStartMs to splitClips[4].trimEndMs)
    }

    @Test
    fun keepOnlySegmentsReplacesClipWithChosenMusicSpansPreservingTransform() {
        val initial = listOf(
            clip(durationMs = 30_000L, trimStartMs = 2_000L, trimEndMs = 28_000L, speed = 1.25f, rotationDegrees = 90f)
        )
        val chosen = listOf(
            AudioSegment(4_000L, 12_000L, AudioKind.MUSIC, 0.9f),
            AudioSegment(18_000L, 26_000L, AudioKind.MUSIC, 0.85f)
        )

        val kept = MusicCuts.keepOnlySegments(initial, 0, chosen)
        assertNotNull(kept)
        assertEquals(2, kept!!.size)
        assertEquals(4_000L to 12_000L, kept[0].trimStartMs to kept[0].trimEndMs)
        assertEquals(18_000L to 26_000L, kept[1].trimStartMs to kept[1].trimEndMs)
        assertEquals(1.25f, kept[0].speed, 0.001f)
        assertEquals(90f, kept[1].rotationDegrees, 0.01f)

        // Single segment covering the entire clip is a no-op -> returns null
        val noop = MusicCuts.keepOnlySegments(
            initial,
            0,
            listOf(AudioSegment(0L, 30_000L, AudioKind.MUSIC, 0.9f))
        )
        assertNull(noop)
    }

    @Test
    fun targetResolverNeverBindsDeletedVideoAnalysisToAnotherVideo() {
        val uriA = "content://media/video/101"
        val uriB = "content://media/video/202"
        val clipA = clip(30_000L).copy(id = "clip-a", title = uriA)
        val clipB = clip(25_000L).copy(id = "clip-b", title = uriB)
        val clipASplit = clip(30_000L, trimStartMs = 10_000L).copy(id = "clip-a-2", title = uriA)
        val uriOf: (VideoClip) -> String = { it.title }

        // Scenario 1: Clip A deleted while analyzing, only Clip B remains selected -> MUST return -1
        assertEquals(
            -1,
            MusicCutTargetResolver.resolveCompletionTarget(
                clips = listOf(clipB),
                analyzedUri = uriA,
                selectedIndex = 0,
                uriOf = uriOf
            )
        )

        // Scenario 2: User switched selection to Clip B while A was analyzing -> MUST return -1
        assertEquals(
            -1,
            MusicCutTargetResolver.resolveCompletionTarget(
                clips = listOf(clipA, clipB),
                analyzedUri = uriA,
                selectedIndex = 1,
                uriOf = uriOf
            )
        )

        // Scenario 3: Clip A was split and user is on a split clip from the SAME source URI -> binds cleanly
        assertEquals(
            1,
            MusicCutTargetResolver.resolveCompletionTarget(
                clips = listOf(clipB, clipASplit),
                analyzedUri = uriA,
                selectedIndex = 1,
                uriOf = uriOf
            )
        )

        // Scenario 4: Action validation rejects stale/deleted clip ID, mismatched URI, OR unselected clip (auto-play transition)
        assertEquals(
            -1,
            MusicCutTargetResolver.resolveActionTarget(
                clips = listOf(clipB),
                selectedIndex = 0,
                boundClipId = "clip-a",
                boundUri = uriA,
                uriOf = uriOf
            )
        )
        assertEquals(
            -1,
            MusicCutTargetResolver.resolveActionTarget(
                clips = listOf(clipA, clipB),
                selectedIndex = 1, // playback auto-transitioned to clipB while panel still bound to clipA
                boundClipId = "clip-a",
                boundUri = uriA,
                uriOf = uriOf
            )
        )
        assertEquals(
            0,
            MusicCutTargetResolver.resolveActionTarget(
                clips = listOf(clipA, clipB),
                selectedIndex = 0,
                boundClipId = "clip-a",
                boundUri = uriA,
                uriOf = uriOf
            )
        )
    }

    @Test
    fun trimPreservesStableMusicSpanKeysAndScopesClipSummaryDurations() {
        val analysis = AudioAnalysis(
            durationMs = 40_000L,
            analysisTimeMs = 200L,
            timeline = listOf(
                AudioSegment(0L, 10_000L, AudioKind.MUSIC, 0.9f),
                AudioSegment(10_000L, 20_000L, AudioKind.SPEECH, 0.8f),
                AudioSegment(20_000L, 30_000L, AudioKind.MUSIC, 0.85f),
                AudioSegment(30_000L, 40_000L, AudioKind.SILENCE, 0.95f)
            ),
            hasAudioTrack = true
        )

        // Initially both music spans A (0..10s) and B (20..30s) are visible; user keeps ONLY A checked
        val fullClip = clip(40_000L)
        val initialSpans = MusicCuts.visibleMusicSpans(fullClip, analysis)
        assertEquals(2, initialSpans.size)
        val selectedKeys = linkedSetOf(initialSpans[0].key) // only A checked; B explicitly unchecked

        // User trims left edge to 15_000ms -> A disappears, B becomes index 0
        val trimmedClip = fullClip.copy(trimStartMs = 15_000L, trimEndMs = 35_000L, speed = 2.0f)
        val afterTrimSpans = MusicCuts.visibleMusicSpans(trimmedClip, analysis)
        assertEquals(1, afterTrimSpans.size)
        assertEquals(20_000L to 30_000L, afterTrimSpans[0].key)
        // B must remain UNCHECKED even though it shifted to index 0!
        assertEquals(emptyList<AudioSegment>(), afterTrimSpans.filter { it.key in selectedKeys }.map { it.segment })

        // Clip-scoped summary durations reflect [15s..35s] at 2.0x speed:
        // speech: 15..20s = 5s / 2x = 2.5s; music: 20..30s = 10s / 2x = 5.0s; silence: 30..35s = 5s / 2x = 2.5s
        val totals = MusicCuts.clipDurationByKindMs(trimmedClip, analysis)
        assertEquals(5_000L, totals[AudioKind.MUSIC])
        assertEquals(2_500L, totals[AudioKind.SPEECH])
        assertEquals(2_500L, totals[AudioKind.SILENCE])
    }
}
