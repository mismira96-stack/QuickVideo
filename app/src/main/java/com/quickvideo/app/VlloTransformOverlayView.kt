package com.quickvideo.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.*

/** Interior drag moves; corner drag and two-finger gestures scale/rotate. */
class VlloTransformOverlayView(context: Context) : View(context) {
    var onGestureStart: (() -> Unit)? = null
    var onTransformChanged: ((Float, Float, Float, Float) -> Unit)? = null
    var onDoubleTapReset: (() -> Unit)? = null
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val frame = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = (EditorUi.accent and 0x00FFFFFF) or 0x99000000.toInt()
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private var rotation = 0f
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var guide = false
    private var interacting = false
    private var corner = false
    private var downX = 0f
    private var downY = 0f
    private var startX = 0f
    private var startY = 0f
    private var startRotation = 0f
    private var startScale = 1f
    private var startDist = 1f
    private var startAngle = 0f
    private var tapTime = 0L
    private var tapX = 0f
    private var tapY = 0f
    private var resetTap = false

    fun setOutputFrame(left: Float, top: Float, width: Float, height: Float) {
        frame.set(left, top, left + width, top + height)
        invalidate()
    }

    fun updateTransformState(rotationDegrees: Float, scaleFactor: Float, showGuideBox: Boolean,
                             positionX: Float = 0f, positionY: Float = 0f) {
        rotation = rotationDegrees
        scale = scaleFactor
        guide = showGuideBox
        offsetX = positionX
        offsetY = positionY
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if ((!guide && !interacting) || frame.isEmpty) return
        val hw = frame.width() * scale / 2f
        val hh = frame.height() * scale / 2f
        canvas.save()
        canvas.clipRect(frame)
        canvas.translate(frame.centerX() + offsetX * frame.width(), frame.centerY() + offsetY * frame.height())
        canvas.rotate(rotation)
        canvas.drawRect(-hw, -hh, hw, hh, paint)
        for (i in 1..3) {
            val gx = -hw + hw * i / 2f
            val gy = -hh + hh * i / 2f
            canvas.drawLine(gx, -hh, gx, hh, paint)
            canvas.drawLine(-hw, gy, hw, gy, paint)
        }
        for (cx in floatArrayOf(-hw, hw)) for (cy in floatArrayOf(-hh, hh)) {
            canvas.drawCircle(cx, cy, 5f * density, paint)
        }
        canvas.restore()
    }

    private fun angle(dx: Float, dy: Float) = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
    private fun baseline(px: Float, py: Float) {
        downX = px; downY = py
        startX = offsetX; startY = offsetY
        startRotation = rotation; startScale = scale
        val dx = px - frame.centerX() - offsetX * frame.width()
        val dy = py - frame.centerY() - offsetY * frame.height()
        startDist = hypot(dx, dy).coerceAtLeast(20f)
        startAngle = angle(dx, dy)
    }

    private fun begin() {
        if (!interacting) {
            interacting = true
            tapTime = 0L
            parent?.requestDisallowInterceptTouchEvent(true)
            onGestureStart?.invoke()
            // The activity may have revealed a different selected clip. Rebase its transform,
            // preserving the original finger-down point so the first movement is not lost.
            baseline(downX, downY)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (frame.isEmpty) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetTap = guide && SystemClock.uptimeMillis() - tapTime < 280L &&
                    hypot(event.x - tapX, event.y - tapY) < 24f * density
                if (resetTap) {
                    tapTime = 0L
                    onDoubleTapReset?.invoke()
                    return true
                }
                baseline(event.x, event.y)
                val dx = event.x - frame.centerX() - offsetX * frame.width()
                val dy = event.y - frame.centerY() - offsetY * frame.height()
                val rad = Math.toRadians(-rotation.toDouble())
                val localX = dx * cos(rad) - dy * sin(rad)
                val localY = dx * sin(rad) + dy * cos(rad)
                corner = guide && abs(abs(localX) - frame.width() * scale / 2f) < 24f * density &&
                    abs(abs(localY) - frame.height() * scale / 2f) < 24f * density
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    begin()
                    startRotation = rotation; startScale = scale
                    val dx = event.getX(1) - event.getX(0)
                    val dy = event.getY(1) - event.getY(0)
                    startDist = hypot(dx, dy).coerceAtLeast(20f)
                    startAngle = angle(dx, dy)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount == 2) {
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    baseline(event.getX(remaining), event.getY(remaining))
                    corner = false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (resetTap) return true
                if (event.pointerCount >= 2) {
                    begin()
                    val dx = event.getX(1) - event.getX(0)
                    val dy = event.getY(1) - event.getY(0)
                    rotation = snapAngle(startRotation + angle(dx, dy) - startAngle)
                    scale = (startScale * hypot(dx, dy) / startDist).coerceIn(0.3f, 4f)
                } else {
                    if (!corner && !guide && scale <= 1.01f &&
                        abs(offsetX) < 0.001f && abs(offsetY) < 0.001f) return true
                    if (!interacting && hypot(event.x - downX, event.y - downY) <= slop) return true
                    begin()
                    if (!corner && !guide && scale <= 1.01f &&
                        abs(offsetX) < 0.001f && abs(offsetY) < 0.001f) return true
                    if (corner) {
                        val dx = event.x - frame.centerX() - startX * frame.width()
                        val dy = event.y - frame.centerY() - startY * frame.height()
                        rotation = snapAngle(startRotation + angle(dx, dy) - startAngle)
                        scale = (startScale * hypot(dx, dy) / startDist).coerceIn(0.3f, 4f)
                    } else {
                        offsetX = (startX + (event.x - downX) / frame.width()).coerceIn(-1f, 1f)
                        offsetY = (startY + (event.y - downY) / frame.height()).coerceIn(-1f, 1f)
                    }
                }
                onTransformChanged?.invoke(rotation, scale, offsetX, offsetY)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!interacting && !resetTap && event.actionMasked == MotionEvent.ACTION_UP) {
                    tapTime = SystemClock.uptimeMillis(); tapX = event.x; tapY = event.y
                    performClick()
                }
                interacting = false
                resetTap = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun snapAngle(angle: Float): Float {
        var norm = angle % 360f
        if (norm > 180f) norm -= 360f
        if (norm <= -180f) norm += 360f
        for (target in floatArrayOf(-180f, -90f, 0f, 90f, 180f)) {
            if (abs(norm - target) <= 2.5f) return if (target == -180f) 180f else target
        }
        return norm
    }
}
