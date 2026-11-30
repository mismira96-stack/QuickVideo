package com.quickvideo.app

import kotlin.math.cos
import kotlin.math.sin

/** Same center-based transform as the preview, in Media3's y-up normalized coordinates. */
object ClipTransformGeometry {
    fun matrixValues(clip: VideoClip, canvasAspectRatio: Float): FloatArray {
        require(canvasAspectRatio > 0f && canvasAspectRatio.isFinite())
        val radians = Math.toRadians(clip.rotationDegrees.toDouble())
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        val sx = clip.scaleFactor * if (clip.isMirrored) -1f else 1f
        val sy = clip.scaleFactor
        return floatArrayOf(
            sx * c, sy * s / canvasAspectRatio, 2f * clip.positionX,
            -sx * s * canvasAspectRatio, sy * c, -2f * clip.positionY,
            0f, 0f, 1f
        )
    }
}
