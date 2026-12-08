package com.quickvideo.app

import org.junit.Assert.*
import org.junit.Test

class VideoRepositoryTest {
    @Test fun resolveDisplayTimestampUsesNewerOfModifiedOrAdded() {
        // Newly recorded or downloaded video where DATE_ADDED is newer than legacy DATE_MODIFIED
        assertEquals(1_765_200_000L, VideoRepository.resolveDisplayTimestampSec(1_700_000_000L, 1_765_200_000L))
        // Edited video where DATE_MODIFIED is newer than DATE_ADDED
        assertEquals(1_765_200_500L, VideoRepository.resolveDisplayTimestampSec(1_765_200_500L, 1_765_200_000L))
        // Missing/zero modified date falls back to added date
        assertEquals(1_765_200_000L, VideoRepository.resolveDisplayTimestampSec(0L, 1_765_200_000L))
    }

    @Test fun groupByDatePlacesNewestTodayVideoFirst() {
        val nowMs = 1_765_200_000_000L
        val todaySec = nowMs / 1000L - 10L
        val yesterdaySec = todaySec - 86_400L
        val videos = listOf(
            GalleryVideoItem(2L, null, "new.mp4", 5_000L, todaySec, 1080, 1920, 1_000_000L),
            GalleryVideoItem(1L, null, "old.mp4", 5_000L, yesterdaySec, 1080, 1920, 1_000_000L)
        )
        val grouped = VideoRepository.groupByDate(videos, nowMs)
        assertEquals(4, grouped.size)
        val firstHeader = grouped[0] as GalleryListItem.DateHeader
        assertEquals("오늘", firstHeader.dateLabel)
        assertEquals(1, firstHeader.count)
        assertEquals("new.mp4", (grouped[1] as GalleryListItem.VideoEntry).video.displayName)
        assertEquals("어제", (grouped[2] as GalleryListItem.DateHeader).dateLabel)
    }
}
