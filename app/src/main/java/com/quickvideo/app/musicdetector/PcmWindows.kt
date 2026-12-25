package com.quickvideo.app.musicdetector

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

internal const val TARGET_SAMPLE_RATE = 16_000
internal const val HOP_SAMPLES = 7_680 // 480ms at 16kHz

/**
 * Rational box-filter resampler to 16kHz mono that emits overlapping YAMNet windows
 * every 480ms (7680 samples) while tracking timestamp gaps and overlaps.
 */
internal class PcmWindows(
    windowSize: Int,
    private val consume: (pcm: FloatArray, activeStart: Int, activeEnd: Int) -> Unit
) {
    private val window = FloatArray(windowSize)
    private val padding = (windowSize - HOP_SAMPLES) / 2
    private var filled = padding
    private var windowStart = -padding.toLong()
    private var realSamples = 0L
    private var sourceRate = 0
    private var phase = 0
    private var weightedSum = 0.0

    val durationUs: Long
        get() {
            val fractional = if (sourceRate == 0) 0.0 else phase.toDouble() / sourceRate.toDouble()
            return ((realSamples.toDouble() + fractional) * 1_000_000.0 / TARGET_SAMPLE_RATE.toDouble()).roundToLong()
        }

    fun beginChunk(presentationTimeUs: Long, sampleRate: Int, frameCount: Int): Int {
        if (sampleRate != sourceRate) {
            flushPartial()
            sourceRate = sampleRate
        }
        val deltaUs = presentationTimeUs - durationUs
        if (deltaUs > 80_000L || (realSamples == 0L && phase == 0 && deltaUs > 0L)) {
            flushPartial()
            val targetSample = (presentationTimeUs.toDouble() * TARGET_SAMPLE_RATE.toDouble() / 1_000_000.0).roundToLong()
            padTo(targetSample)
        }
        if (deltaUs < -80_000L || (realSamples == 0L && phase == 0 && presentationTimeUs < 0L)) {
            val skipFrames = (-deltaUs.toDouble() * sampleRate.toDouble() / 1_000_000.0).roundToLong()
            return skipFrames.coerceIn(0L, frameCount.toLong()).toInt()
        }
        return 0
    }

    fun add(sample: Float) {
        var remaining = TARGET_SAMPLE_RATE
        while (remaining > 0) {
            val step = min(remaining, sourceRate - phase)
            weightedSum += (step.toFloat() * sample).toDouble()
            phase += step
            remaining -= step
            if (phase == sourceRate) {
                flushPartial()
            }
        }
    }

    fun finish(durationMs: Long) {
        flushPartial()
        val totalSamples = durationMs * TARGET_SAMPLE_RATE.toLong() / 1000L
        padTo(totalSamples)
        while (windowStart + padding.toLong() < totalSamples) {
            window.fill(0f, filled, window.size)
            emit(totalSamples)
        }
    }

    private fun flushPartial() {
        if (phase == 0) return
        val value = (weightedSum / phase.toDouble()).toFloat()
        phase = 0
        weightedSum = 0.0
        window[filled++] = value
        realSamples++
        if (filled == window.size) {
            emit(realSamples)
        }
    }

    private fun padTo(targetSamples: Long) {
        while (realSamples < targetSamples) {
            val n = min(targetSamples - realSamples, (window.size - filled).toLong()).toInt()
            window.fill(0f, filled, filled + n)
            filled += n
            realSamples += n.toLong()
            if (filled == window.size) {
                emit(realSamples)
            }
        }
    }

    private fun emit(totalRealSamples: Long) {
        val activeStart = max(0L, -windowStart).toInt()
        val activeEnd = (totalRealSamples - windowStart).coerceIn(activeStart.toLong(), window.size.toLong()).toInt()
        consume(window, activeStart, activeEnd)
        window.copyInto(window, destinationOffset = 0, startIndex = HOP_SAMPLES)
        filled = window.size - HOP_SAMPLES
        windowStart += HOP_SAMPLES.toLong()
    }
}
