package com.quickvideo.app

import org.junit.Assert.*
import org.junit.Test

class ClipTransformGeometryTest {
    private fun clip() = VideoClip(uri = null, title = "test", sourceDurationMs = 10_000L)
    private fun map(m: FloatArray, x: Float, y: Float) =
        floatArrayOf(m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5])

    @Test fun autoCanvasNeverFlipsAtRotationThresholds() {
        for ((width, height) in listOf(1080 to 1920, 1920 to 1080, 1080 to 1080)) {
            val source = clip().copy(width = width, height = height)
            for (resolution in ExportResolution.entries) {
                val expected = VideoExporter.computeOutputDimensions(source, resolution, AspectRatioOption.AUTO)
                for (angle in listOf(0f, 44f, 45f, 90f, 135f, 180f, 270f)) {
                    assertEquals(expected, VideoExporter.computeOutputDimensions(source.copy(rotationDegrees = angle), resolution, AspectRatioOption.AUTO))
                }
            }
        }
    }

    @Test fun identityPreservesCorners() {
        val m = ClipTransformGeometry.matrixValues(clip(), 9f / 16f)
        assertArrayEquals(floatArrayOf(-1f, 1f), map(m, -1f, 1f), 0.0001f)
    }

    @Test fun upwardDragMovesCenterUpInExportCoordinatesAtAnyAspectRatio() {
        for (aspect in floatArrayOf(9f / 16f, 16f / 9f, 1f)) {
            val m = ClipTransformGeometry.matrixValues(clip().copy(positionY = -0.2f, scaleFactor = 2f), aspect)
            assertArrayEquals(floatArrayOf(0f, 0.4f), map(m, 0f, 0f), 0.0001f)
        }
    }

    @Test fun clockwiseRotationAccountsForNonSquareCanvasAndMirror() {
        val aspect = 9f / 16f
        val rotated = ClipTransformGeometry.matrixValues(clip().copy(rotationDegrees = 90f), aspect)
        assertArrayEquals(floatArrayOf(0f, -aspect), map(rotated, 1f, 0f), 0.0001f)
        val mirrored = ClipTransformGeometry.matrixValues(clip().copy(rotationDegrees = 90f, isMirrored = true), aspect)
        assertArrayEquals(floatArrayOf(0f, aspect), map(mirrored, 1f, 0f), 0.0001f)
    }

    @Test fun positionSurvivesOtherEditsAndSplitThenResetsToCenter() {
        var clips = TimelineOperations.updateClipTransform(listOf(clip()), 0, positionX = 0.1f, positionY = -0.2f)
        clips = TimelineOperations.updateClipTransform(clips, 0, scaleFactor = 2f, rotationDegrees = 15f)
        val split = TimelineOperations.splitAt(clips, 4_000L)!!.first
        assertEquals(2, split.size)
        split.forEach {
            assertEquals(-0.2f, it.positionY, 0.0001f)
            assertEquals(2f, it.scaleFactor, 0.0001f)
        }
        val reset = TimelineOperations.resetClipTransform(split, 1)
        assertEquals(0f, reset[1].positionY, 0.0001f)
        assertEquals(1f, reset[1].scaleFactor, 0.0001f)
        assertEquals(-0.2f, reset[0].positionY, 0.0001f)
    }

    @Test fun offsetsAreBoundedWithoutChangingOtherClips() {
        val source = listOf(clip(), clip())
        val result = TimelineOperations.updateClipTransform(source, 0, positionX = 10f, positionY = -10f)
        assertEquals(1f, result[0].positionX, 0f)
        assertEquals(-1f, result[0].positionY, 0f)
        assertEquals(source[1], result[1])
    }
}
