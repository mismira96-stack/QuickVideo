package com.quickvideo.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * VLLO-style Distortion Track Lane:
 * - Packs sequential non-overlapping distortion ranges into a single tall VLLO bar lane
 *   and only stacks rows when ranges genuinely overlap in time.
 * - Selected range displays VLLO-style white border and left/right < > trim handle ears.
 */
class MosaicRangeView(context: Context) : View(context) {
    var timeToX: ((Long) -> Float)? = null
    var xToTime: ((Float) -> Long)? = null
    var playheadTime: (() -> Long)? = null
    var onSelect: ((MosaicPlacement) -> Unit)? = null
    var onGestureStart: (() -> Unit)? = null
    var onChange: ((MosaicPlacement, Long, Long, Boolean) -> Unit)? = null
    var placements = emptyList<MosaicPlacement>()
    var selectedId: String? = null
    var selectedClipIndex: Int = -1

    private val d = resources.displayMetrics.density
    private val sd = resources.displayMetrics.scaledDensity

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * d
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#181A1D")
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#32363D")
        strokeWidth = 1f * d
    }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = EditorUi.accent
        strokeWidth = 1.6f * d
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textSize = 10.5f * sd
    }
    private val durationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2ECFF")
        textSize = 9.5f * sd
    }

    private data class LaidOutRange(val placement: MosaicPlacement, val top: Float, val bottom: Float)

    private var hit: MosaicPlacement? = null
    private var downX = 0f
    private var mode = 0
    private var dragging = false
    private var startMs = 0L
    private var endMs = 0L

    private fun layoutRanges(): List<LaidOutRange> {
        if (placements.isEmpty()) return emptyList()
        val laneEnds = mutableListOf<Long>()
        val assigned = placements.map { p ->
            var lane = laneEnds.indexOfFirst { it <= p.startMs }
            if (lane < 0) {
                if (laneEnds.size < 3) {
                    lane = laneEnds.size
                    laneEnds.add(p.endMs)
                } else {
                    lane = laneEnds.indices.minByOrNull { laneEnds[it] } ?: 0
                    laneEnds[lane] = maxOf(laneEnds[lane], p.endMs)
                }
            } else {
                laneEnds[lane] = p.endMs
            }
            p to lane
        }
        val laneCount = laneEnds.size.coerceIn(1, 3)
        val totalH = if (height > 0) height.toFloat() else 48f * d
        return assigned.map { (p, lane) ->
            when (laneCount) {
                1 -> {
                    val barH = (totalH - 12f * d).coerceAtLeast(24f * d)
                    val top = (totalH - barH) / 2f
                    LaidOutRange(p, top, top + barH)
                }
                2 -> {
                    val gap = 3f * d
                    val barH = ((totalH - 8f * d - gap) / 2f).coerceAtLeast(14f * d)
                    val top = 4f * d + lane * (barH + gap)
                    LaidOutRange(p, top, top + barH)
                }
                else -> {
                    val gap = 2f * d
                    val barH = ((totalH - 6f * d - gap * 2f) / 3f).coerceAtLeast(10f * d)
                    val top = 3f * d + lane * (barH + gap)
                    LaidOutRange(p, top, top + barH)
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(EditorUi.surface)
        // Top subtle lane divider matching VLLO multi-track look
        canvas.drawLine(0f, 0.5f * d, width.toFloat(), 0.5f * d, dividerPaint)

        val laidOut = layoutRanges()
        val selectedItems = mutableListOf<LaidOutRange>()

        for (item in laidOut) {
            val p = item.placement
            val isSelected = p.region.id == selectedId && p.clipIndex == selectedClipIndex
            if (isSelected) {
                selectedItems.add(item)
                continue
            }
            drawBar(canvas, item, selected = false)
        }
        // Always draw selected range on top with VLLO white handles
        for (item in selectedItems) {
            drawBar(canvas, item, selected = true)
        }

        // Continuous playhead line across the distortion track
        playheadTime?.invoke()?.let { time ->
            val x = timeToX?.invoke(time) ?: return@let
            if (x in -2f * d..(width + 2f * d)) {
                canvas.drawLine(x, 0f, x, height.toFloat(), playheadPaint)
            }
        }
    }

    private fun drawBar(canvas: Canvas, item: LaidOutRange, selected: Boolean) {
        val p = item.placement
        val left = timeToX?.invoke(p.startMs) ?: 0f
        val rawRight = timeToX?.invoke(p.endMs) ?: left
        val right = rawRight.coerceAtLeast(left + 6f * d)
        val rect = RectF(left, item.top, right, item.bottom)
        val barHeight = rect.height()
        val radius = 5f * d

        fillPaint.color = when {
            p.region.type == DistortionType.BLUR && selected -> Color.parseColor("#7D63B8")
            p.region.type == DistortionType.BLUR -> Color.parseColor("#57467F")
            selected -> EditorUi.primary
            else -> Color.parseColor("#2A4E8F")
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        val handleW = if (selected) minOf(12f * d, rect.width() * 0.25f).coerceAtLeast(if (rect.width() > 26f * d) 10f * d else 0f) else 0f
        val textLeft = rect.left + handleW + 5f * d
        val textRight = rect.right - handleW - 5f * d
        val availW = textRight - textLeft

        if (availW > 14f * d) {
            val typeLabel = p.region.type.label
            val durSec = ((p.endMs - p.startMs).coerceAtLeast(0L) / 1000.0)
            val durLabel = String.format("%.1fs", durSec)
            val combined = "$typeLabel $durLabel"

            labelPaint.textSize = if (barHeight >= 26f * d) 10.5f * sd else 9f * sd
            val baseline = rect.centerY() + labelPaint.textSize * 0.35f
            if (barHeight >= 28f * d && availW >= labelPaint.measureText(combined)) {
                canvas.drawText(typeLabel, textLeft, baseline, labelPaint)
                val tw = labelPaint.measureText("$typeLabel ")
                canvas.drawText(durLabel, textLeft + tw, baseline, durationPaint)
            } else if (availW >= labelPaint.measureText(typeLabel)) {
                canvas.drawText(typeLabel, textLeft, baseline, labelPaint)
            } else if (availW >= labelPaint.measureText(typeLabel.take(1))) {
                canvas.drawText(typeLabel.take(1), textLeft, baseline, labelPaint)
            }
        }

        if (selected) {
            canvas.drawRoundRect(rect, radius, radius, borderPaint)
            if (handleW >= 8f * d) {
                // Left white ear with "<" chevron
                val leftEar = RectF(rect.left, rect.top, rect.left + handleW, rect.bottom)
                canvas.drawRoundRect(leftEar, radius, radius, handleFillPaint)
                val cy = rect.centerY()
                val lcx = leftEar.centerX()
                val cs = 2.6f * d
                val leftChev = Path().apply {
                    moveTo(lcx + cs * 0.6f, cy - cs)
                    lineTo(lcx - cs * 0.7f, cy)
                    lineTo(lcx + cs * 0.6f, cy + cs)
                }
                canvas.drawPath(leftChev, chevronPaint)

                // Right white ear with ">" chevron
                val rightEar = RectF(rect.right - handleW, rect.top, rect.right, rect.bottom)
                canvas.drawRoundRect(rightEar, radius, radius, handleFillPaint)
                val rcx = rightEar.centerX()
                val rightChev = Path().apply {
                    moveTo(rcx - cs * 0.6f, cy - cs)
                    lineTo(rcx + cs * 0.7f, cy)
                    lineTo(rcx - cs * 0.6f, cy + cs)
                }
                canvas.drawPath(rightChev, chevronPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val laidOut = layoutRanges()
                val candidates = laidOut.filter { item ->
                    val left = timeToX?.invoke(item.placement.startMs) ?: 0f
                    val right = timeToX?.invoke(item.placement.endMs) ?: left
                    event.y in (item.top - 6f * d)..(item.bottom + 6f * d) &&
                        event.x >= left - 18f * d && event.x <= right + 18f * d
                }
                // Prefer already-selected bar if overlapping touch, else closest bar edge/center
                hit = candidates.firstOrNull {
                    it.placement.region.id == selectedId && it.placement.clipIndex == selectedClipIndex
                }?.placement ?: candidates.minByOrNull { item ->
                    val left = timeToX?.invoke(item.placement.startMs) ?: 0f
                    val right = timeToX?.invoke(item.placement.endMs) ?: left
                    minOf(abs(event.x - left), abs(event.x - right))
                }?.placement

                val p = hit ?: return true
                downX = event.x; dragging = false; startMs = p.startMs; endMs = p.endMs
                val startX = timeToX?.invoke(p.startMs) ?: 0f
                val endX = timeToX?.invoke(p.endMs) ?: startX
                val edgeGrab = minOf(18f * d, (endX - startX).coerceAtLeast(0f) / 3f)
                mode = if (event.x <= startX + edgeGrab) -1
                    else if (event.x >= endX - edgeGrab) 1 else 0
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val p = hit ?: return true
                if (!dragging && abs(event.x - downX) <= ViewConfiguration.get(context).scaledTouchSlop) return true
                if (!dragging) { dragging = true; onGestureStart?.invoke() }
                val delta = (xToTime?.invoke(event.x) ?: 0) - (xToTime?.invoke(downX) ?: 0)
                startMs = if (mode <= 0) p.startMs + delta else p.startMs
                endMs = if (mode >= 0) p.endMs + delta else p.endMs
                onChange?.invoke(p, startMs, endMs, false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                hit?.let { if (dragging) onChange?.invoke(it, startMs, endMs, true) else onSelect?.invoke(it) }
                hit = null; parent?.requestDisallowInterceptTouchEvent(false); performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
