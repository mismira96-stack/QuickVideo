package com.quickvideo.app.musicdetector

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.min

/**
 * On-device audio analyzer that decodes a local video's audio track with MediaCodec
 * and classifies music/speech/silence/noise spans via YAMNet (TensorFlow Lite).
 */
class MusicSegmentDetector(
    context: Context,
    private val options: DetectorOptions = DetectorOptions()
) {
    private val appContext = context.applicationContext

    fun analyze(
        uri: Uri,
        onProgress: (AnalysisProgress) -> Unit = {}
    ): AudioAnalysis {
        require(uri.scheme == "content" || uri.scheme == "file") {
            "Only local content:// and file:// URIs are supported."
        }
        val startedMs = SystemClock.elapsedRealtime()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(appContext, uri, null)
            var audioTrackIndex = -1
            var videoDurationUs: Long? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/") && audioTrackIndex < 0) {
                    audioTrackIndex = i
                }
                if (mime.startsWith("video/") && videoDurationUs == null) {
                    videoDurationUs = durationUs(format)
                }
            }

            if (audioTrackIndex < 0) {
                val durMs = (videoDurationUs ?: 0L) / 1000L
                val timeline = if (durMs > 0L) {
                    listOf(AudioSegment(0L, durMs, AudioKind.SILENCE, 1f))
                } else {
                    emptyList()
                }
                return AudioAnalysis(
                    durationMs = durMs,
                    analysisTimeMs = SystemClock.elapsedRealtime() - startedMs,
                    timeline = timeline,
                    hasAudioTrack = false
                )
            }

            val audioFormat = extractor.getTrackFormat(audioTrackIndex)
            val expectedDurationMs = (videoDurationUs ?: durationUs(audioFormat))?.div(1000L)
            onProgress(AnalysisProgress(0L, expectedDurationMs))
            extractor.selectTrack(audioTrackIndex)

            Yamnet(appContext.assets, options.silenceRms).use { yamnet ->
                val frames = ArrayList<FrameScores>()
                val windows = PcmWindows(yamnet.windowSize) { pcm, activeStart, activeEnd ->
                    checkCancelled()
                    frames.add(yamnet.score(pcm, activeStart, activeEnd))
                    if (frames.size % 4 == 0) {
                        val posMs = frames.size.toLong() * HOP_MS
                        val clampedPos = expectedDurationMs?.let { min(it, posMs) } ?: posMs
                        onProgress(AnalysisProgress(clampedPos, expectedDurationMs))
                    }
                }

                decode(extractor, audioFormat, windows)

                val totalDurationUs = videoDurationUs ?: windows.durationUs
                val durationMs = (totalDurationUs + 999L) / 1000L
                windows.finish(durationMs)
                onProgress(AnalysisProgress(durationMs, durationMs))

                val timeline = segment(frames, durationMs, options)
                return AudioAnalysis(
                    durationMs = durationMs,
                    analysisTimeMs = SystemClock.elapsedRealtime() - startedMs,
                    timeline = timeline,
                    hasAudioTrack = true
                )
            }
        } finally {
            extractor.release()
        }
    }

    private fun decode(
        extractor: MediaExtractor,
        format: MediaFormat,
        windows: PcmWindows
    ) {
        val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
        val codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var lastProgressMs = SystemClock.elapsedRealtime()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                checkCancelled()

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = checkNotNull(codec.getInputBuffer(inIdx))
                        inBuf.clear()
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        lastProgressMs = SystemClock.elapsedRealtime()
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                if (outIdx >= 0) {
                    try {
                        outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val outBuf = checkNotNull(codec.getOutputBuffer(outIdx)).duplicate()
                            outBuf.limit(info.offset + info.size)
                            outBuf.position(info.offset)
                            readPcm(outBuf, codec.getOutputFormat(outIdx), info.presentationTimeUs, windows)
                        }
                    } finally {
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                    lastProgressMs = SystemClock.elapsedRealtime()
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    lastProgressMs = SystemClock.elapsedRealtime()
                }

                check(SystemClock.elapsedRealtime() - lastProgressMs < 15_000L) {
                    "Audio decoder stopped returning data."
                }
            }
        } finally {
            codec.release()
        }
    }

    private fun readPcm(
        buffer: ByteBuffer,
        format: MediaFormat,
        presentationTimeUs: Long,
        windows: PcmWindows
    ) {
        val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> error("Unsupported decoded PCM encoding: $encoding")
        }
        require(sampleRate > 0 && channels > 0)

        val frameBytes = bytesPerSample * channels
        val totalFrames = buffer.remaining() / frameBytes
        val skipFrames = windows.beginChunk(presentationTimeUs, sampleRate, totalFrames)
        buffer.order(ByteOrder.nativeOrder())
        buffer.position(buffer.position() + skipFrames * frameBytes)

        val framesToRead = totalFrames - skipFrames
        for (frame in 0 until framesToRead) {
            var sum = 0f
            for (ch in 0 until channels) {
                sum += if (bytesPerSample == 2) {
                    buffer.short.toFloat() / 32768f
                } else {
                    buffer.float
                }
            }
            windows.add((sum / channels.toFloat()).coerceIn(-1f, 1f))
        }
    }

    private fun durationUs(format: MediaFormat): Long? {
        if (!format.containsKey(MediaFormat.KEY_DURATION)) return null
        return format.getLong(MediaFormat.KEY_DURATION).takeIf { it > 0L }
    }

    private fun checkCancelled() {
        if (Thread.currentThread().isInterrupted) {
            throw CancellationException("Analysis canceled.")
        }
    }
}
