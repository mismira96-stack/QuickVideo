package com.quickvideo.app

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/** Source-coordinate pixelation and separable Gaussian blur, shared by preview and export. */
@OptIn(UnstableApi::class)
class MosaicEffect private constructor(private val horizontal: Boolean, private val regionsAt: (Long) -> List<MosaicRegion>) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Shader(useHdr, horizontal, regionsAt)

    private class Shader(useHdr: Boolean, private val horizontal: Boolean, private val regionsAt: (Long) -> List<MosaicRegion>) : BaseGlShaderProgram(useHdr, 1) {
        private val program = GlProgram(VERTEX, FRAGMENT)
        private val rectanglesLocation = program.getUniformLocation("uRects[0]")
        private val settingsLocation = program.getUniformLocation("uSettings[0]")
        private var pixel = floatArrayOf(1f, 1f)
        private var shortSide = 1f
        init { program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4) }
        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            pixel = floatArrayOf(1f / inputWidth, 1f / inputHeight)
            shortSide = minOf(inputWidth, inputHeight).toFloat()
            return Size(inputWidth, inputHeight)
        }
        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                val active = regionsAt(presentationTimeUs)
                check(active.size <= MosaicOperations.MAX_SIMULTANEOUS)
                val rects = FloatArray(32)
                val settings = FloatArray(8)
                active.forEachIndexed { i, r ->
                    rects[i * 4] = r.left; rects[i * 4 + 1] = 1f - r.bottom
                    rects[i * 4 + 2] = r.right; rects[i * 4 + 3] = 1f - r.top
                    settings[i] = if (r.type == DistortionType.BLUR) -r.strength else r.strength
                }
                program.use()
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                program.setIntUniform("uCount", active.size)
                program.setFloatsUniform("uPixel", pixel)
                program.setFloatUniform("uShortSide", shortSide)
                program.setIntUniform("uHorizontal", if (horizontal) 1 else 0)
                program.bindAttributesAndUniforms()
                // Media3 1.4.1 GlProgram binds one vector per uniform and has a 16-float buffer.
                // Upload this eight-vector array directly after its regular uniform bindings.
                GLES20.glUniform4fv(rectanglesLocation, MosaicOperations.MAX_SIMULTANEOUS, rects, 0)
                GLES20.glUniform4fv(settingsLocation, 2, settings, 0)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (error: Exception) { throw VideoFrameProcessingException(error, presentationTimeUs) }
        }
        override fun release() { super.release(); program.delete() }
    }
    companion object {
        fun create(regionsAt: (Long) -> List<MosaicRegion>): List<GlEffect> =
            listOf(MosaicEffect(true, regionsAt), MosaicEffect(false, regionsAt))
        private const val VERTEX = """
            attribute vec4 aFramePosition;
            varying vec2 vTex;
            void main() { gl_Position = aFramePosition; vTex = (aFramePosition.xy + 1.0) * 0.5; }
        """
        private const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform int uCount;
            uniform vec4 uRects[8];
            uniform vec4 uSettings[2];
            uniform vec2 uPixel;
            uniform float uShortSide;
            uniform int uHorizontal;
            varying vec2 vTex;
            void main() {
                vec2 samplePos = vTex;
                vec4 bounds = vec4(0.0, 0.0, 1.0, 1.0);
                float setting = 0.0;
                for (int i = 0; i < 8; i++) {
                    if (i < uCount) {
                        vec4 r = uRects[i];
                        if (vTex.x >= r.x && vTex.x <= r.z && vTex.y >= r.y && vTex.y <= r.w) {
                            vec4 group = i < 4 ? uSettings[0] : uSettings[1];
                            float channel = mod(float(i), 4.0);
                            setting = channel < 0.5 ? group.x : channel < 1.5 ? group.y : channel < 2.5 ? group.z : group.w;
                            bounds = r;
                        }
                    }
                }
                if (setting < 0.0) {
                    float radius = uShortSide * (0.004 + 0.05 * abs(setting));
                    vec2 delta = uHorizontal == 1 ? vec2(uPixel.x, 0.0) : vec2(0.0, uPixel.y);
                    vec4 sum = vec4(0.0);
                    float total = 0.0;
                    for (int j = -8; j <= 8; j++) {
                        float weight = exp(-0.5 * float(j * j) / 7.111111);
                        vec2 p = clamp(vTex + delta * (float(j) * radius / 8.0), bounds.xy + uPixel * 0.5, bounds.zw - uPixel * 0.5);
                        sum += texture2D(uTexSampler, p) * weight;
                        total += weight;
                    }
                    gl_FragColor = sum / total;
                } else {
                    if (setting > 0.0 && uHorizontal == 0) {
                        vec2 stepSize = uPixel * max(8.0, uShortSide * (0.012 + 0.096 * setting));
                        samplePos = clamp((floor(vTex / stepSize) + 0.5) * stepSize, bounds.xy, bounds.zw);
                    }
                    gl_FragColor = texture2D(uTexSampler, samplePos);
                }
            }
        """
    }
}
