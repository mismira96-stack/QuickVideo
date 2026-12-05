package com.quickvideo.app

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * Interactive preview overlay for distortion (Mosaic / Blur) regions:
 * - Drag interior to move position
 * - Drag any of the 4 corner handles to resize smoothly
 */
class MosaicOverlayView(context: Context) : View(context) {
    var onSelect: ((String) -> Unit)? = null
    var onGestureStart: (() -> Unit)? = null
    var onChange: ((MosaicRegion, Boolean) -> Unit)? = null

    private enum class DragMode { MOVE, TL, TR, BR, BL }

    private val matrix = Matrix()
    private val inverse = Matrix()
    private var regions = emptyList<MosaicRegion>()
    private var selectedId: String? = null
    private var regionNumbers: Map<String, Int> = emptyMap()
    private var original: MosaicRegion? = null
    private var start = floatArrayOf(0f, 0f)
    private var downX = 0f
    private var downY = 0f
    private var dragMode = DragMode.MOVE
    private var dragging = false
    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * d
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * d
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B3121418")
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textSize = 10.5f * resources.displayMetrics.scaledDensity
    }

    fun update(regions: List<MosaicRegion>, selected: String?, sourceToView: Matrix, numbers: Map<String, Int> = emptyMap()) {
        this.regions = regions; selectedId = selected; regionNumbers = numbers
        matrix.set(sourceToView); matrix.invert(inverse); invalidate()
    }

    private fun point(x: Float, y: Float) = floatArrayOf(x, y).also { matrix.mapPoints(it) }

    override fun onDraw(canvas: Canvas) {
        regions.forEachIndexed { i, r ->
            val points = floatArrayOf(r.left, r.top, r.right, r.top, r.right, r.bottom, r.left, r.bottom)
            matrix.mapPoints(points)
            val path = Path().apply {
                moveTo(points[0], points[1])
                for (j in 1..3) lineTo(points[j * 2], points[j * 2 + 1])
                close()
            }
            val isSelected = r.id == selectedId
            borderPaint.color = if (isSelected) EditorUi.accent else Color.parseColor("#CCFFFFFF")
            canvas.drawPath(path, borderPaint)

            // 4 corner handles on selected region (1 bottom-right subtle dot on unselected)
            if (isSelected) {
                handleFillPaint.color = if (r.type == DistortionType.BLUR) Color.parseColor("#7D63B8") else EditorUi.primary
                val handleR = 7f * d
                for (j in 0..3) {
                    val cx = points[j * 2]
                    val cy = points[j * 2 + 1]
                    canvas.drawCircle(cx, cy, handleR, handleFillPaint)
                    canvas.drawCircle(cx, cy, handleR, handleStrokePaint)
                }
            } else {
                handleFillPaint.color = Color.parseColor("#99FFFFFF")
                canvas.drawCircle(points[4], points[5], 4.5f * d, handleFillPaint)
            }

            // High-contrast small pill badge (e.g., "1 블러" / "1 모자이크")
            val tag = "${regionNumbers[r.id] ?: (i + 1)} ${r.type.label}"
            val tw = labelPaint.measureText(tag)
            val bx = points[0] + 6f * d
            val by = points[1] + 6f * d
            val badgeRect = RectF(bx, by, bx + tw + 10f * d, by + 18f * d)
            canvas.drawRoundRect(badgeRect, 4f * d, 4f * d, badgeBgPaint)
            canvas.drawText(tag, bx + 5f * d, by + 13f * d, labelPaint)
        }
    }

    private fun detectCorner(r: MosaicRegion, x: Float, y: Float): DragMode? {
        val threshold = 24f * d
        val corners = listOf(
            DragMode.BR to point(r.right, r.bottom),
            DragMode.TL to point(r.left, r.top),
            DragMode.TR to point(r.right, r.top),
            DragMode.BL to point(r.left, r.bottom)
        )
        return corners
            .map { (m, pt) -> m to hypot(x - pt[0], y - pt[1]) }
            .filter { it.second < threshold }
            .minByOrNull { it.second }
            ?.first
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val p = floatArrayOf(event.x, event.y).also { inverse.mapPoints(it) }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                val hit = regions.asReversed().firstOrNull { r ->
                    detectCorner(r, event.x, event.y) != null ||
                        RectF(r.left, r.top, r.right, r.bottom).contains(p[0], p[1])
                }
                original = hit
                if (hit != null) {
                    selectedId = hit.id
                    onSelect?.invoke(hit.id)
                    dragMode = detectCorner(hit, event.x, event.y) ?: DragMode.MOVE
                }
                start = p; downX = event.x; downY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val r = original ?: return true
                if (!dragging && hypot(event.x - downX, event.y - downY) <= slop) return true
                if (!dragging) { dragging = true; onGestureStart?.invoke() }
                val dx = p[0] - start[0]
                val dy = p[1] - start[1]
                val minSpan = 0.04f
                val changed = when (dragMode) {
                    DragMode.BR -> r.copy(
                        right = (r.right + dx).coerceIn(r.left + minSpan, 1f),
                        bottom = (r.bottom + dy).coerceIn(r.top + minSpan, 1f)
                    )
                    DragMode.TL -> r.copy(
                        left = (r.left + dx).coerceIn(0f, r.right - minSpan),
                        top = (r.top + dy).coerceIn(0f, r.bottom - minSpan)
                    )
                    DragMode.TR -> r.copy(
                        right = (r.right + dx).coerceIn(r.left + minSpan, 1f),
                        top = (r.top + dy).coerceIn(0f, r.bottom - minSpan)
                    )
                    DragMode.BL -> r.copy(
                        left = (r.left + dx).coerceIn(0f, r.right - minSpan),
                        bottom = (r.bottom + dy).coerceIn(r.top + minSpan, 1f)
                    )
                    DragMode.MOVE -> {
                        val x = (r.left + dx).coerceIn(0f, 1f - (r.right - r.left))
                        val y = (r.top + dy).coerceIn(0f, 1f - (r.bottom - r.top))
                        r.copy(left = x, top = y, right = x + r.right - r.left, bottom = y + r.bottom - r.top)
                    }
                }
                onChange?.invoke(changed, false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) regions.firstOrNull { it.id == selectedId }?.let { onChange?.invoke(it, true) }
                original = null; dragging = false; parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
