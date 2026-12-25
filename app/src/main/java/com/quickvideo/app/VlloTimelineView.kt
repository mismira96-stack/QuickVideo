package com.quickvideo.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToLong

class VlloTimelineView(context: Context) : View(context) {

    interface Listener {
        fun onScrubStart()
        fun onScrubTo(timelineMs: Long)
        fun onScrubEnd(timelineMs: Long, seek: Boolean = true)
        fun onClipSelected(index: Int)
        fun onClipTrimChanged(index: Int, newTrimStartMs: Long, newTrimEndMs: Long, previewTimelineMs: Long, finished: Boolean)
    }

    var listener: Listener? = null
    var onViewportChanged: (() -> Unit)? = null
    fun timeToScreenX(timeMs: Long) = msToX(timeMs, width / 2f)
    fun screenXToTime(x: Float) = xToMs(x, width / 2f)

    private var clips: List<VideoClip> = emptyList()
    private var placements: List<ClipPlacement> = emptyList()
    var selectedClipIndex: Int = 0
        private set
    private var playheadMs: Long = 0L
    private var viewportCenterMs: Long? = null

    private val visibleCenterMs: Long
        get() = viewportCenterMs ?: playheadMs

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private val defaultPxPerSecond = 84f * density
    private var pxPerSecond = defaultPxPerSecond
    private val rulerStepsMs = longArrayOf(
        125L, 250L, 500L, 1000L, 2500L, 5000L, 15_000L, 30_000L, 60_000L,
        150_000L, 300_000L, 900_000L, 1_800_000L
    )

    private val trackHeightPx = 58f * density
    private val rulerHeightPx = 22f * density
    private val trackTopPx = rulerHeightPx + 6f * density
    private val handleWidthPx = 7f * density
    private val cornerRadiusPx = 4f * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#17181B")
    }
    private val rulerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A0A4A8")
        textSize = 10f * scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val rulerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55575A")
        strokeWidth = 1f * density
    }
    private val clipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2C2E31")
    }
    private val clipDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#10131C")
        strokeWidth = density
    }
    private val selectedBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F0F2F4")
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F0F2F4")
        style = Paint.Style.FILL
    }
    private val handleGripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5A5E63")
        strokeWidth = density
        strokeCap = Paint.Cap.ROUND
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B3000000")
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10.5f * scaledDensity
        typeface = Typeface.DEFAULT
    }
    private val playheadLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = EditorUi.accent
        strokeWidth = 1.25f * density
    }
    private val viewportReferencePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#668C969F")
        strokeWidth = density
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f * density, 3f * density), 0f)
    }
    private val musicSelectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3634D399")
        style = Paint.Style.FILL
    }
    private val musicUnselectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1434D399")
        style = Paint.Style.FILL
    }
    private val musicSelectedBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34D399")
        style = Paint.Style.FILL
    }
    private val musicFocusedBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5EEAD4")
        style = Paint.Style.FILL
    }
    private val musicUnselectedBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5534D399")
        style = Paint.Style.FILL
    }
    private val musicBoundaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC34D399")
        strokeWidth = 1.25f * density
    }

    private var musicOverlayClipIndex: Int = -1
    private var musicOverlayRangesMs: List<Pair<Long, Long>> = emptyList()
    private var musicOverlaySelected: Set<Int> = emptySet()
    private var musicOverlayFocused: Int = -1

    private val clipStripBitmaps = HashMap<String, List<Bitmap>>()
    private var thumbJob: Job? = null
    private val uiScope = CoroutineScope(Dispatchers.Main)

    private enum class TouchMode {
        NONE, SCRUB, TRIM_LEFT, TRIM_RIGHT, ZOOM
    }

    private var touchMode = TouchMode.NONE
    private var downX = 0f
    private var isDragging = false
    private var lastScrubX = 0f
    private var lastScrubEventTime = 0L
    private var initialTrimStartMs = 0L
    private var initialTrimEndMs = 0L
    private var activeTrimStartMs = 0L
    private var activeTrimEndMs = 0L
    private var trimInitialViewportMs = 0L
    private var trimInitialClipEndTimelineMs = 0L

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && width > 0 && height > 0) {
            // Prevent Android edge back-swipe gestures from intercepting left/right trim handles.
            val edgeBand = (40f * density).toInt().coerceAtMost(width / 3)
            systemGestureExclusionRects = listOf(
                Rect(0, 0, edgeBand, height),
                Rect(width - edgeBand, 0, width, height)
            )
        }
    }

    companion object {
        /**
         * Keeps the clip's right edge stationary on screen while dragging the left trim handle,
         * so the left handle tracks the user's finger 1:1 instead of staying frozen at the playhead.
         */
        internal fun computeLeftTrimViewportCenterMs(
            initialViewportMs: Long,
            initialClipEndTimelineMs: Long,
            newClipEndTimelineMs: Long
        ): Long = initialViewportMs - (initialClipEndTimelineMs - newClipEndTimelineMs)
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (touchMode != TouchMode.ZOOM) return false
            val totalSeconds = (placements.last().timelineEndMs / 1000f).coerceAtLeast(1f)
            val fitScale = (width / totalSeconds).coerceAtMost(defaultPxPerSecond)
            pxPerSecond = (pxPerSecond * detector.scaleFactor).coerceIn(fitScale, defaultPxPerSecond * 4f)
            invalidate()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    fun setTimelineData(
        newClips: List<VideoClip>,
        selectedIndex: Int,
        currentPlayheadMs: Long
    ) {
        val oldIds = clips.map { it.id }
        clips = newClips
        placements = TimelineOperations.placements(newClips)
        selectedClipIndex = selectedIndex.coerceIn(0, max(0, newClips.lastIndex))
        val total = TimelineOperations.totalDurationMs(newClips)
        if (oldIds.isEmpty() && total > 0L) {
            // Start long videos with a wider view while keeping short clips at the normal scale.
            pxPerSecond = (max(width.toFloat(), 320f * density) / (total / 1000f))
                .coerceIn(16f * density, defaultPxPerSecond)
        }
        playheadMs = currentPlayheadMs.coerceIn(0L, total)
        viewportCenterMs = null

        if (oldIds != newClips.map { it.id }) {
            ensureClipThumbnails(newClips)
        }
        invalidate()
    }

    fun setPlayheadPosition(timelineMs: Long) {
        if (touchMode != TouchMode.NONE) return
        val total = TimelineOperations.totalDurationMs(clips)
        if (timelineMs != playheadMs) viewportCenterMs = null
        playheadMs = timelineMs.coerceIn(0L, total)
        val placement = TimelineOperations.findPlacementAt(clips, playheadMs)
        if (placement != null && placement.index != selectedClipIndex) {
            selectedClipIndex = placement.index
            listener?.onClipSelected(selectedClipIndex)
        }
        invalidate()
    }

    fun getPlayheadPosition(): Long = playheadMs

    fun showTimelineEdge(atEnd: Boolean) {
        if (clips.isEmpty()) return
        viewportCenterMs = if (atEnd) placements.last().timelineEndMs else 0L
        invalidate()
    }

    fun followPlayhead() {
        viewportCenterMs = null
        invalidate()
    }

    fun selectClip(index: Int) {
        if (index in clips.indices) {
            selectedClipIndex = index
            listener?.onClipSelected(index)
            invalidate()
        }
    }

    fun setMusicOverlay(
        clipIndex: Int,
        timelineRangesMs: List<Pair<Long, Long>>,
        selectedIndices: Set<Int>,
        focusedIndex: Int = -1
    ) {
        musicOverlayClipIndex = clipIndex
        musicOverlayRangesMs = timelineRangesMs
        musicOverlaySelected = selectedIndices
        musicOverlayFocused = focusedIndex
        invalidate()
    }

    fun clearMusicOverlay() {
        if (musicOverlayClipIndex == -1 && musicOverlayRangesMs.isEmpty()) return
        musicOverlayClipIndex = -1
        musicOverlayRangesMs = emptyList()
        musicOverlaySelected = emptySet()
        musicOverlayFocused = -1
        invalidate()
    }

    private fun ensureClipThumbnails(targetClips: List<VideoClip>) {
        thumbJob?.cancel()
        thumbJob = uiScope.launch {
            for (clip in targetClips) {
                val clipUri = clip.uri ?: continue
                if (clipStripBitmaps.containsKey(clipUri.toString())) continue
                val bitmaps = withContext(Dispatchers.IO) {
                    val list = mutableListOf<Bitmap>()
                    val count = 6
                    val step = (clip.sourceDurationMs / count).coerceAtLeast(200L)
                    for (i in 0 until count) {
                        val t = (i * step).coerceAtMost(clip.sourceDurationMs)
                        val bmp = VideoRepository.extractFrameAt(context, clipUri, t, 140, 140)
                        if (bmp != null) list.add(bmp)
                    }
                    list
                }
                if (bitmaps.isNotEmpty()) {
                    clipStripBitmaps[clipUri.toString()] = bitmaps
                    invalidate()
                }
            }
        }
    }

    private fun msToX(ms: Long, centerX: Float): Float {
        val deltaMs = ms - visibleCenterMs
        return centerX + (deltaMs / 1000f) * pxPerSecond
    }

    private fun xToMs(x: Float, centerX: Float): Long {
        val deltaPx = x - centerX
        val deltaMs = ((deltaPx / pxPerSecond) * 1000f).roundToLong()
        return visibleCenterMs + deltaMs
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val centerX = w / 2f

        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val trackTop = trackTopPx
        val trackBottom = (trackTop + trackHeightPx).coerceAtMost(h - 7f * density)
        if (trackBottom <= trackTop) return

        // 1. Draw Time Ruler ticks
        val totalMs = TimelineOperations.totalDurationMs(clips)
        val maxRulerMs = max(totalMs + 5000L, 10000L)
        val tickStepMs = rulerStepsMs.firstOrNull { it / 1000f * pxPerSecond >= 38f * density }
            ?: rulerStepsMs.last()
        var tickMs = xToMs(-40f, centerX).coerceAtLeast(0L) / tickStepMs * tickStepMs
        val lastTickMs = minOf(maxRulerMs, xToMs(w + 40f, centerX))
        while (tickMs <= lastTickMs) {
            val x = msToX(tickMs, centerX)
            if (x >= -40f && x <= w + 40f) {
                if (tickMs % (2L * tickStepMs) == 0L) {
                    canvas.drawText(
                        TimelineOperations.formatDuration(tickMs, tickMs % 1000L != 0L),
                        x,
                        rulerHeightPx - 7f * density,
                        rulerTextPaint
                    )
                    canvas.drawLine(x, rulerHeightPx - 4f * density, x, rulerHeightPx + 3f * density, rulerTickPaint)
                } else {
                    canvas.drawCircle(x, rulerHeightPx - 3f * density, 1.5f * density, rulerTickPaint)
                }
            }
            tickMs += tickStepMs
        }

        // 2. Draw Video Clip Blocks
        for (placement in placements) {
            val leftX = msToX(placement.timelineStartMs, centerX)
            val rightX = msToX(placement.timelineEndMs, centerX)
            if (rightX < -50f || leftX > w + 50f) continue

            val clipRect = RectF(leftX, trackTop, rightX, trackBottom)
            canvas.save()
            val clipPath = Path().apply {
                addRoundRect(clipRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
            }
            canvas.clipPath(clipPath)
            canvas.drawRect(clipRect, clipBgPaint)

            // Draw thumbnail filmstrip inside clip (offset by trimStartMs so left-trimming visually shifts frames)
            val frames = clipStripBitmaps[placement.clip.uri.toString()]
            if (!frames.isNullOrEmpty()) {
                val cellWidth = trackBottom - trackTop
                val trimStartShiftPx = ((placement.clip.trimStartMs / placement.clip.speed.coerceIn(0.25f, 2.0f)) / 1000f) * pxPerSecond
                val stripOriginX = leftX - trimStartShiftPx
                var frameIdx = floor((maxOf(leftX, 0f) - stripOriginX) / cellWidth).toInt().coerceAtLeast(0)
                var curX = stripOriginX + frameIdx * cellWidth
                val visibleRight = minOf(rightX, w)
                while (curX < visibleRight) {
                    val bmp = frames[frameIdx % frames.size]
                    val dstLeft = curX.coerceAtLeast(leftX)
                    val dstRight = (curX + cellWidth).coerceAtMost(rightX)
                    if (dstRight > dstLeft) {
                        val fracStart = ((dstLeft - curX) / cellWidth).coerceIn(0f, 1f)
                        val fracEnd = ((dstRight - curX) / cellWidth).coerceIn(fracStart, 1f)
                        val srcLeft = (fracStart * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                        val srcRight = (fracEnd * bmp.width).toInt().coerceIn(srcLeft + 1, bmp.width)
                        val src = Rect(srcLeft, 0, srcRight, bmp.height)
                        val dst = RectF(dstLeft, trackTop, dstRight, trackBottom)
                        canvas.drawBitmap(bmp, src, dst, null)
                    }
                    curX += cellWidth
                    frameIdx++
                }
            }

            // Slight dark gradient/tint for readability
            canvas.drawColor(if (placement.index == selectedClipIndex) 0x18000000 else 0x48000000)

            // Music segment highlights on the analyzed clip when the Music Segments panel is open
            if (placement.index == musicOverlayClipIndex && musicOverlayRangesMs.isNotEmpty()) {
                val barHeight = 4f * density
                for ((idx, range) in musicOverlayRangesMs.withIndex()) {
                    val segLeft = msToX(range.first, centerX).coerceIn(leftX, rightX)
                    val segRight = msToX(range.second, centerX).coerceIn(segLeft, rightX)
                    if (segRight - segLeft < 1f) continue
                    val isChecked = idx in musicOverlaySelected
                    val isFocused = idx == musicOverlayFocused
                    canvas.drawRect(
                        segLeft,
                        trackTop,
                        segRight,
                        trackBottom,
                        if (isChecked) musicSelectedFillPaint else musicUnselectedFillPaint
                    )
                    val barPaint = when {
                        isFocused -> musicFocusedBarPaint
                        isChecked -> musicSelectedBarPaint
                        else -> musicUnselectedBarPaint
                    }
                    canvas.drawRect(segLeft, trackTop, segRight, trackTop + barHeight, barPaint)
                    if (isChecked) {
                        if (segLeft > leftX + 2f) {
                            canvas.drawLine(segLeft, trackTop, segLeft, trackBottom, musicBoundaryPaint)
                        }
                        if (segRight < rightX - 2f) {
                            canvas.drawLine(segRight, trackTop, segRight, trackBottom, musicBoundaryPaint)
                        }
                    }
                }
            }

            // Draw clip number & speed/duration/mute/rotation badge inside clip
            val label = buildString {
                append("#${placement.index + 1} ")
                append(String.format("%.1fs", placement.clip.timelineDurationMs / 1000f))
                if (abs(placement.clip.speed - 1.0f) > 0.01f) {
                    append(" · ${formatSpeed(placement.clip.speed)}")
                }
                if (placement.clip.isMuted) {
                    append(" · 음소거")
                }
                if (abs(placement.clip.rotationDegrees) > 0.5f) {
                    append(" · ${placement.clip.rotationDegrees.roundToLong()}°")
                }
                if (abs(placement.clip.scaleFactor - 1.0f) > 0.02f) {
                    append(" · ${(placement.clip.scaleFactor * 100).roundToLong()}%")
                }
                if (placement.clip.isMirrored) {
                    append(" · 반전")
                }
            }
            val textWidth = badgeTextPaint.measureText(label)
            val badgeRect = RectF(
                leftX + 8f * density,
                trackTop + 6f * density,
                (leftX + 18f * density + textWidth).coerceAtMost(rightX - 4f * density),
                trackTop + 24f * density
            )
            if (badgeRect.width() > 24f * density) {
                canvas.drawRoundRect(badgeRect, 5f * density, 5f * density, badgeBgPaint)
                canvas.drawText(
                    label,
                    badgeRect.left + 5f * density,
                    badgeRect.bottom - 5f * density,
                    badgeTextPaint
                )
            }

            canvas.restore()

            // Divider between clips
            canvas.drawLine(rightX, trackTop, rightX, trackBottom, clipDividerPaint)
        }

        // 3. Draw VLLO Trim Handles on Selected Clip
        if (selectedClipIndex in placements.indices) {
            val sel = placements[selectedClipIndex]
            val leftX = msToX(sel.timelineStartMs, centerX)
            val rightX = msToX(sel.timelineEndMs, centerX)
            val selRect = RectF(leftX, trackTop, rightX, trackBottom)

            // Outer highlight border
            canvas.drawRoundRect(selRect, cornerRadiusPx, cornerRadiusPx, selectedBorderPaint)
            val tag = "선택 ${selectedClipIndex + 1}"
            val tagWidth = badgeTextPaint.measureText(tag) + 12f * density
            val visibleLeft = maxOf(leftX + 8f * density, 8f * density)
            if (minOf(rightX, w) - visibleLeft > tagWidth) {
                val tagRect = RectF(visibleLeft, trackBottom - 24f * density,
                    visibleLeft + tagWidth, trackBottom - 5f * density)
                canvas.drawRoundRect(tagRect, 4f * density, 4f * density, badgeBgPaint)
                canvas.drawText(tag, visibleLeft + 6f * density, trackBottom - 10f * density, badgeTextPaint)
            }

            // Left handle ear
            val leftHandleRect = RectF(
                leftX - handleWidthPx * 0.5f,
                trackTop - 2f * density,
                leftX + handleWidthPx * 0.5f,
                trackBottom + 2f * density
            )
            canvas.drawRoundRect(leftHandleRect, 6f * density, 6f * density, handlePaint)
            val gripCenterY = (trackTop + trackBottom) / 2f
            canvas.drawLine(
                leftHandleRect.centerX(),
                gripCenterY - 9f * density,
                leftHandleRect.centerX(),
                gripCenterY + 9f * density,
                handleGripPaint
            )

            // Right handle ear
            val rightHandleRect = RectF(
                rightX - handleWidthPx * 0.5f,
                trackTop - 2f * density,
                rightX + handleWidthPx * 0.5f,
                trackBottom + 2f * density
            )
            canvas.drawRoundRect(rightHandleRect, 6f * density, 6f * density, handlePaint)
            canvas.drawLine(
                rightHandleRect.centerX(),
                gripCenterY - 9f * density,
                rightHandleRect.centerX(),
                gripCenterY + 9f * density,
                handleGripPaint
            )
        }

        // Keep the actual playhead at its time when viewing another part of the timeline.
        val playheadTop = rulerHeightPx - 2f * density
        val playheadBottom = h
        val playheadX = msToX(playheadMs, centerX)
        if (viewportCenterMs != null) {
            // A gray dashed viewing reference is deliberately distinct from the blue playhead.
            canvas.drawLine(centerX, playheadTop, centerX, playheadBottom, viewportReferencePaint)
        }
        canvas.drawLine(playheadX, playheadTop, playheadX, playheadBottom, playheadLinePaint)
        onViewportChanged?.invoke()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (clips.isEmpty()) return false
        val centerX = width / 2f
        val trackTop = trackTopPx
        val trackBottom = (trackTop + trackHeightPx).coerceAtMost(height - 7f * density)

        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && touchMode != TouchMode.ZOOM) {
            if ((touchMode == TouchMode.TRIM_LEFT || touchMode == TouchMode.TRIM_RIGHT) &&
                (activeTrimStartMs != initialTrimStartMs || activeTrimEndMs != initialTrimEndMs)
            ) {
                // Let a trim already in progress finish before starting a zoom gesture.
                return true
            }
            touchMode = TouchMode.ZOOM
        }
        scaleDetector.onTouchEvent(event)
        if (touchMode == TouchMode.ZOOM) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                touchMode = TouchMode.NONE
                listener?.onScrubEnd(playheadMs)
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                isDragging = false
                lastScrubX = event.x
                lastScrubEventTime = event.eventTime

                // Check if user touched left/right trim handle of the selected clip
                val sel = placements.getOrNull(selectedClipIndex)
                if (sel != null && event.y in (trackTop - 16f * density)..(trackBottom + 16f * density)) {
                    val leftX = msToX(sel.timelineStartMs, centerX)
                    val rightX = msToX(sel.timelineEndMs, centerX)
                    val hitRadius = 28f * density
                    val leftDist = abs(event.x - leftX)
                    val rightDist = abs(event.x - rightX)
                    val hitLeft = leftDist <= hitRadius
                    val hitRight = rightDist <= hitRadius

                    if (hitLeft && (!hitRight || leftDist <= rightDist)) {
                        touchMode = TouchMode.TRIM_LEFT
                        initialTrimStartMs = sel.clip.trimStartMs
                        initialTrimEndMs = sel.clip.trimEndMs
                        activeTrimStartMs = initialTrimStartMs
                        activeTrimEndMs = initialTrimEndMs
                        trimInitialViewportMs = visibleCenterMs
                        trimInitialClipEndTimelineMs = sel.timelineEndMs
                        listener?.onScrubStart()
                        return true
                    } else if (hitRight) {
                        touchMode = TouchMode.TRIM_RIGHT
                        initialTrimStartMs = sel.clip.trimStartMs
                        initialTrimEndMs = sel.clip.trimEndMs
                        activeTrimStartMs = initialTrimStartMs
                        activeTrimEndMs = initialTrimEndMs
                        trimInitialViewportMs = visibleCenterMs
                        trimInitialClipEndTimelineMs = sel.timelineEndMs
                        listener?.onScrubStart()
                        return true
                    }
                }

                touchMode = TouchMode.SCRUB
                listener?.onScrubStart()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount != 1) return true
                val dx = event.x - downX
                if (abs(dx) > 4f * density) {
                    isDragging = true
                }
                if (!isDragging) return true

                when (touchMode) {
                    TouchMode.SCRUB -> {
                        val movementPx = event.x - lastScrubX
                        val elapsedMs = (event.eventTime - lastScrubEventTime).coerceAtLeast(1L)
                        lastScrubX = event.x
                        lastScrubEventTime = event.eventTime
                        val speedDpPerSecond = abs(movementPx) * 1000f / (elapsedMs * density)
                        // Keep slow movement at the normal scale and cover more time on a quick swipe.
                        val acceleration = ((speedDpPerSecond - 450f) / 1350f).coerceIn(0f, 1f)
                        val deltaMs = (-movementPx / pxPerSecond * 1000f * (1f + 7f * acceleration)).roundToLong()
                        val targetMs = (visibleCenterMs + deltaMs).coerceIn(0L, placements.last().timelineEndMs)
                        if (targetMs == playheadMs && viewportCenterMs == null) return true
                        viewportCenterMs = null
                        playheadMs = targetMs
                        val placement = placements.firstOrNull { playheadMs < it.timelineEndMs } ?: placements.last()
                        if (placement.index != selectedClipIndex) {
                            selectedClipIndex = placement.index
                            listener?.onClipSelected(selectedClipIndex)
                        }
                        listener?.onScrubTo(playheadMs)
                        invalidate()
                    }

                    TouchMode.TRIM_LEFT -> {
                        val sel = placements.getOrNull(selectedClipIndex) ?: return true
                        val deltaTimelineMs = ((dx / pxPerSecond) * 1000f).roundToLong()
                        val deltaSourceMs = (deltaTimelineMs * sel.clip.speed).roundToLong()
                        val maxStart = (initialTrimEndMs - VideoClip.MIN_CLIP_SOURCE_MS).coerceAtLeast(0L)
                        activeTrimStartMs = (initialTrimStartMs + deltaSourceMs).coerceIn(0L, maxStart)
                        activeTrimEndMs = initialTrimEndMs

                        clips = TimelineOperations.updateClipTrim(
                            clips,
                            selectedClipIndex,
                            activeTrimStartMs,
                            activeTrimEndMs
                        )
                        placements = TimelineOperations.placements(clips)
                        val updated = placements[selectedClipIndex]
                        // Anchor right edge on screen so left handle moves 1:1 under the user's finger.
                        viewportCenterMs = computeLeftTrimViewportCenterMs(
                            initialViewportMs = trimInitialViewportMs,
                            initialClipEndTimelineMs = trimInitialClipEndTimelineMs,
                            newClipEndTimelineMs = updated.timelineEndMs
                        )
                        playheadMs = updated.timelineStartMs
                        listener?.onClipTrimChanged(
                            selectedClipIndex,
                            activeTrimStartMs,
                            activeTrimEndMs,
                            playheadMs,
                            finished = false
                        )
                        invalidate()
                    }

                    TouchMode.TRIM_RIGHT -> {
                        val sel = placements.getOrNull(selectedClipIndex) ?: return true
                        val deltaTimelineMs = ((dx / pxPerSecond) * 1000f).roundToLong()
                        val deltaSourceMs = (deltaTimelineMs * sel.clip.speed).roundToLong()
                        val minEnd = initialTrimStartMs + VideoClip.MIN_CLIP_SOURCE_MS
                        activeTrimEndMs = (initialTrimEndMs + deltaSourceMs)
                            .coerceIn(minEnd, sel.clip.sourceDurationMs)
                        activeTrimStartMs = initialTrimStartMs

                        clips = TimelineOperations.updateClipTrim(
                            clips,
                            selectedClipIndex,
                            activeTrimStartMs,
                            activeTrimEndMs
                        )
                        placements = TimelineOperations.placements(clips)
                        val updated = placements[selectedClipIndex]
                        // Anchor left edge on screen so right handle moves 1:1 under the user's finger.
                        viewportCenterMs = trimInitialViewportMs
                        playheadMs = updated.timelineEndMs
                        listener?.onClipTrimChanged(
                            selectedClipIndex,
                            activeTrimStartMs,
                            activeTrimEndMs,
                            playheadMs,
                            finished = false
                        )
                        invalidate()
                    }

                    TouchMode.NONE, TouchMode.ZOOM -> Unit
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (touchMode) {
                    TouchMode.SCRUB -> {
                        if (!isDragging) {
                            // Tap to select clip
                            val tappedMs = xToMs(event.x, centerX)
                            val tappedPlacement = placements.firstOrNull {
                                tappedMs >= it.timelineStartMs && tappedMs <= it.timelineEndMs
                            }
                            if (tappedPlacement != null) {
                                selectedClipIndex = tappedPlacement.index
                                listener?.onClipSelected(selectedClipIndex)
                            }
                        }
                        listener?.onScrubEnd(playheadMs, seek = isDragging)
                    }

                    TouchMode.TRIM_LEFT, TouchMode.TRIM_RIGHT -> {
                        viewportCenterMs = null
                        if (isDragging) {
                            listener?.onClipTrimChanged(
                                selectedClipIndex,
                                activeTrimStartMs,
                                activeTrimEndMs,
                                playheadMs,
                                finished = true
                            )
                        } else {
                            listener?.onScrubEnd(playheadMs)
                        }
                    }

                    TouchMode.NONE, TouchMode.ZOOM -> Unit
                }
                touchMode = TouchMode.NONE
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun formatSpeed(speed: Float): String {
        return if (abs(speed - speed.toInt()) < 0.01f) {
            "${speed.toInt()}.0x"
        } else if (abs(speed * 10f - (speed * 10f).toInt()) < 0.01f) {
            String.format("%.1fx", speed)
        } else {
            String.format("%.2fx", speed)
        }
    }
}
