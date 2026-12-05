package com.quickvideo.app

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.nio.ByteBuffer

/** Preserve the decoder's source timestamp/period association without changing ExoPlayer timing. */
@OptIn(UnstableApi::class)
class MosaicPreviewState {
    private data class Stream(val startUs: Long, val offsetUs: Long, val uid: Any)
    private data class Frame(val sourceMs: Long, val uid: Any?)
    private val streams = LinkedHashMap<Pair<Long, Long>, Stream>()
    private val frames = object : LinkedHashMap<Long, Frame>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Frame>?) = size > 512
    }
    @Volatile private var latestClips: List<VideoClip> = emptyList()
    @Volatile private var scene = emptyMap<Any, VideoClip>()
    @Volatile var enabled = false
        private set
    @Volatile private var fallbackRendered = false
    @Volatile internal var lastResolvedSourceMs: Long = -1
        private set
    @Volatile internal var lastResolvedClipId: String? = null
        private set
    @Volatile internal var lastResolvedCount: Int = -1
        private set
    private data class Observation(val sourceMs: Long, val clipId: String, val count: Int)
    private val observations = ArrayDeque<Observation>()
    @Volatile internal var observeFrames = false
    @Synchronized internal fun clearObservation() { observations.clear() }
    @Synchronized internal fun processed(sourceMs: Long, clipId: String, count: Int) = observations.any {
        kotlin.math.abs(it.sourceMs - sourceMs) <= 70 && it.clipId == clipId && it.count == count
    }
    fun consumeFallbackRendered(): Boolean {
        val was = fallbackRendered
        fallbackRendered = false
        return was
    }
    fun update(clips: List<VideoClip>, timeline: Timeline) {
        latestClips = clips
        enabled = clips.any { it.mosaics.isNotEmpty() }
        syncTimeline(timeline, clips)
    }
    private fun syncTimeline(timeline: Timeline, clips: List<VideoClip> = latestClips) {
        if (timeline.isEmpty || clips.isEmpty()) return
        val byId = clips.associateBy { it.id }
        val periods = HashMap<Any, VideoClip>()
        val period = Timeline.Period()
        val window = Timeline.Window()
        for (i in 0 until timeline.periodCount) {
            timeline.getPeriod(i, period, true)
            timeline.getWindow(period.windowIndex, window)
            byId[window.mediaItem.mediaId]?.let { periods[checkNotNull(period.uid)] = it }
        }
        synchronized(this) {
            scene = periods
            frames.entries.removeAll { it.value.uid !in periods }
        }
    }
    @Synchronized fun stream(start: Long, offset: Long, uid: Any) {
        streams[start to offset] = Stream(start, offset, uid)
        while (streams.size > 64) streams.remove(streams.keys.first())
    }
    @Synchronized fun frame(timeUs: Long, offsetUs: Long, startUs: Long) {
        val stream = streams[startUs to offsetUs]
        frames[timeUs] = Frame((timeUs - offsetUs) / 1000L, stream?.uid)
    }
    @Synchronized internal fun describe() = "frames=${frames.entries.toList().takeLast(4)} streams=${streams.values} scene=${scene.keys}"
    @Synchronized fun regions(timeUs: Long): List<MosaicRegion> {
        if (!enabled) return emptyList()
        val frame = frames[timeUs]
        val clip = frame?.uid?.let { scene[it] }
        // While a new stream's identity is pending, cover the frame rather than expose a face.
        if (frame == null || clip == null) {
            fallbackRendered = true
            return listOf(FALLBACK)
        }
        fallbackRendered = false
        val active = MosaicOperations.active(clip, frame.sourceMs)
        lastResolvedSourceMs = frame.sourceMs
        lastResolvedClipId = clip.id
        lastResolvedCount = active.size
        if (observeFrames) {
            observations.addLast(Observation(frame.sourceMs, clip.id, active.size))
            while (observations.size > 512) observations.removeFirst()
        }
        return active
    }

    fun renderers(context: Context): DefaultRenderersFactory = object : DefaultRenderersFactory(context) {
        override fun buildVideoRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
            enableDecoderFallback: Boolean, eventHandler: Handler, eventListener: VideoRendererEventListener,
            allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>) {
            out.add(object : MediaCodecVideoRenderer(context, codecAdapterFactory, mediaCodecSelector,
                allowedVideoJoiningTimeMs, enableDecoderFallback, eventHandler, eventListener, 50) {
                override fun onStreamChanged(formats: Array<out Format>, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
                    syncTimeline(timeline)
                    stream(startPositionUs, offsetUs, mediaPeriodId.periodUid)
                    super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
                }
                override fun processOutputBuffer(positionUs: Long, elapsedRealtimeUs: Long, codec: MediaCodecAdapter?, buffer: ByteBuffer?,
                    bufferIndex: Int, bufferFlags: Int, sampleCount: Int, bufferPresentationTimeUs: Long,
                    isDecodeOnlyBuffer: Boolean, isLastBuffer: Boolean, format: Format): Boolean {
                    frame(bufferPresentationTimeUs, outputStreamOffsetUs, outputStreamStartPositionUs)
                    return super.processOutputBuffer(positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex, bufferFlags,
                        sampleCount, bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format)
                }
            })
        }
    }
    companion object {
        private val FALLBACK = MosaicRegion(startMs = 0, endMs = Long.MAX_VALUE, left = 0f, top = 0f, right = 1f, bottom = 1f)
    }
}
