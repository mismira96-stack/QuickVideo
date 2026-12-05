package com.quickvideo.app

import android.app.Activity
import android.graphics.Matrix
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import kotlin.math.roundToLong

/** Blur is edited directly on its timeline track; only strength needs a compact extra row. */
class MosaicEditor(private val activity: Activity, private val host: Host, private val timeline: VlloTimelineView) {
    interface Host {
        val mosaicClips: List<VideoClip>
        val mosaicSelectedClip: Int
        val mosaicTimeMs: Long
        fun mosaicCheckpoint()
        fun mosaicEnter()
        fun mosaicSeek(timeMs: Long)
        fun mosaicSelect(index: Int)
        fun mosaicCommit(clips: List<VideoClip>, render: Boolean)
        fun mosaicSourceToView(clip: VideoClip): Matrix
    }
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()
    private fun action(label: String, click: () -> Unit) = TextView(activity).apply {
        text = label; textSize = 12f; gravity = Gravity.CENTER
        setTextColor(EditorUi.text); minHeight = dp(44); isFocusable = true
        setPadding(dp(4), 0, dp(4), 0); setOnClickListener { click() }
    }
    private var selected: String? = null
    private var opened = false
    private var gestureClipId: String? = null
    private var lastRenderMs = 0L
    private var strengthCheckpoint = false
    private var pendingStrength = 0.5f
    private val strengthLabel = TextView(activity).apply {
        text = "강도 50%"; textSize = 12f; gravity = Gravity.CENTER_VERTICAL
        setTextColor(EditorUi.text); maxLines = 1; minWidth = dp(66)
    }
    val strengthSlider = SeekBar(activity).apply {
        max = 99; progress = 49; contentDescription = "선택한 블러 강도"
        progressTintList = android.content.res.ColorStateList.valueOf(EditorUi.accent)
        thumbTintList = android.content.res.ColorStateList.valueOf(EditorUi.accent)
    }
    val doneButton = action("완료") { close() }.apply { setTextColor(EditorUi.accent) }
    val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
        setBackgroundColor(EditorUi.surface); setPadding(dp(12), 0, dp(12), 0)
        addView(strengthLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        addView(strengthSlider, LinearLayout.LayoutParams(0, dp(44), 1f))
        addView(doneButton, LinearLayout.LayoutParams(dp(56), dp(44)))
    }
    val overlay = MosaicOverlayView(activity).apply { visibility = View.GONE }
    val ranges = MosaicRangeView(activity).apply {
        layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
        timeToX = { timeline.timeToScreenX(it) - left }
        xToTime = { timeline.screenXToTime(it + left) }
        playheadTime = { host.mosaicTimeMs }
    }
    val button = action("왜곡\n블러") { add() }.apply {
        contentDescription = "왜곡: 현재 위치에 블러 추가"
        setBackgroundColor(EditorUi.raised)
    }
    val deleteButton = FrameLayout(activity).apply {
        contentDescription = "선택한 블러 구간 삭제"; isFocusable = true
        addView(EditorToolIconView(activity, EditorToolIconView.IconType.DELETE),
            FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        setOnClickListener { delete() }
    }
    val track = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL; setBackgroundColor(EditorUi.surface)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
        addView(button, LinearLayout.LayoutParams(dp(64), dp(52)))
        addView(View(activity).apply { setBackgroundColor(android.graphics.Color.parseColor("#32363D")) },
            LinearLayout.LayoutParams(dp(1), dp(52)))
        addView(ranges)
        addView(deleteButton, LinearLayout.LayoutParams(dp(44), dp(52)))
    }

    init {
        strengthSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) { strengthCheckpoint = false }
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val region = chosen() ?: return
                val value = (progress + 1) / 100f
                if (region.strength != value) {
                    if (!strengthCheckpoint) { host.mosaicCheckpoint(); strengthCheckpoint = true }
                    commit(host.mosaicSelectedClip, region.copy(strength = value), false)
                }
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                if (strengthCheckpoint) chosen()?.let { commit(host.mosaicSelectedClip, it, true) }
                strengthCheckpoint = false
            }
        })
        overlay.onSelect = { id ->
            val visible = TimelineOperations.findPlacementAt(host.mosaicClips, host.mosaicTimeMs)
            gestureClipId = visible?.clip?.id
            if (visible != null) host.mosaicSelect(visible.index)
            selected = id; refresh()
        }
        overlay.onGestureStart = { host.mosaicCheckpoint() }
        overlay.onChange = { region, finished ->
            val index = host.mosaicClips.indexOfFirst { it.id == gestureClipId }
            if (index >= 0) commit(index, region, finished)
        }
        ranges.onSelect = { placement ->
            host.mosaicSelect(placement.clipIndex); host.mosaicEnter()
            selected = placement.region.id; opened = true
            host.mosaicSeek(placement.startMs); refresh()
        }
        ranges.onGestureStart = { host.mosaicCheckpoint() }
        ranges.onChange = { p, start, end, finished ->
            val placement = TimelineOperations.placements(host.mosaicClips).getOrNull(p.clipIndex)
            if (placement != null) {
                var s = start; var e = end
                if (end - start == p.endMs - p.startMs) {
                    if (s < placement.timelineStartMs) { e += placement.timelineStartMs - s; s = placement.timelineStartMs }
                    if (e > placement.timelineEndMs) { s -= e - placement.timelineEndMs; e = placement.timelineEndMs }
                }
                val sourceStart = placement.clip.trimStartMs + ((s.coerceIn(placement.timelineStartMs, placement.timelineEndMs) - placement.timelineStartMs) * placement.clip.speed).roundToLong()
                val sourceEnd = placement.clip.trimStartMs + ((e.coerceIn(placement.timelineStartMs, placement.timelineEndMs) - placement.timelineStartMs) * placement.clip.speed).roundToLong()
                selected = p.region.id
                host.mosaicSelect(p.clipIndex)
                val changed = p.region.copy(startMs = sourceStart, endMs = sourceEnd)
                if (commit(p.clipIndex, changed, finished) && finished) {
                    val target = if (start == p.startMs && end != p.endMs) (e - 1).coerceAtLeast(s) else s
                    host.mosaicSeek(target.coerceIn(placement.timelineStartMs, placement.timelineEndMs))
                }
            }
        }
        timeline.onViewportChanged = { ranges.invalidate() }
    }
    fun toggle() {
        if (opened) close() else {
            host.mosaicEnter(); opened = true; refresh()
        }
    }
    fun close() { opened = false; selected = null; refresh() }
    private fun current() = host.mosaicClips.getOrNull(host.mosaicSelectedClip)
    private fun chosen() = current()?.mosaics?.firstOrNull { it.id == selected }
    private fun show(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()

    /** The left entry is the add action itself; there is no second '+' step or type picker. */
    fun add() {
        val visible = TimelineOperations.findPlacementAt(host.mosaicClips, host.mosaicTimeMs) ?: return
        host.mosaicSelect(visible.index)
        host.mosaicEnter()
        val clip = current() ?: return
        val placement = TimelineOperations.placements(host.mosaicClips)[host.mosaicSelectedClip]
        if (clip.trimEndMs - clip.trimStartMs < MosaicOperations.MIN_DURATION_MS) return show("블러 구간을 넣기에는 클립이 너무 짧아요.")
        val source = TimelineOperations.timelineToSourceMs(placement, host.mosaicTimeMs)
            .coerceIn(clip.trimStartMs, clip.trimEndMs - MosaicOperations.MIN_DURATION_MS)
        val region = MosaicRegion(startMs = source,
            endMs = minOf(clip.trimEndMs, source + (3000 * clip.speed).roundToLong()),
            type = DistortionType.BLUR, strength = pendingStrength)
        try {
            val updated = MosaicOperations.update(host.mosaicClips, host.mosaicSelectedClip, region)
            host.mosaicCheckpoint(); selected = region.id; opened = true
            host.mosaicCommit(updated, true)
            val p = MosaicOperations.placements(updated).first { it.clipIndex == host.mosaicSelectedClip && it.region.id == region.id }
            host.mosaicSeek(p.startMs)
        } catch (error: IllegalArgumentException) { show(error.message ?: "블러를 추가할 수 없어요.") }
        refresh()
    }
    private fun commit(index: Int, region: MosaicRegion, finished: Boolean): Boolean = try {
        val updated = MosaicOperations.update(host.mosaicClips, index, region)
        val now = android.os.SystemClock.uptimeMillis()
        val render = finished || now - lastRenderMs >= 100L
        if (render) lastRenderMs = now
        host.mosaicCommit(updated, render); refresh(); true
    } catch (error: IllegalArgumentException) {
        if (finished) show(error.message?.takeUnless { it == "Failed requirement." } ?: "구간의 시작과 끝을 확인해 주세요.")
        false
    }
    private fun delete() {
        val region = chosen() ?: return
        host.mosaicCheckpoint()
        host.mosaicCommit(MosaicOperations.delete(host.mosaicClips, host.mosaicSelectedClip, region.id), true)
        close()
    }
    @Suppress("UNUSED_PARAMETER")
    fun refresh(rebuildChips: Boolean = true) {
        val all = MosaicOperations.placements(host.mosaicClips)
        if (opened && current()?.mosaics?.none { it.id == selected } != false) {
            selected = all.firstOrNull { it.clipIndex == host.mosaicSelectedClip }?.region?.id
        }
        if (chosen() == null) opened = false
        val region = chosen()
        panel.visibility = if (opened) View.VISIBLE else View.GONE
        overlay.visibility = if (opened) View.VISIBLE else View.GONE
        button.setTextColor(if (opened) EditorUi.accent else EditorUi.text)
        ranges.placements = all; ranges.selectedId = if (opened) selected else null
        ranges.selectedClipIndex = host.mosaicSelectedClip; ranges.invalidate()
        deleteButton.isEnabled = opened && region != null
        deleteButton.alpha = if (deleteButton.isEnabled) 1f else 0.3f
        region?.let { pendingStrength = it.strength }
        val percent = (pendingStrength * 100).roundToLong().toInt().coerceIn(1,100)
        strengthLabel.text = "강도 $percent%"; strengthSlider.progress = percent - 1
        strengthSlider.isEnabled = opened && region != null
        val placement = TimelineOperations.findPlacementAt(host.mosaicClips, host.mosaicTimeMs)
        if (placement != null) {
            val sourceTime = TimelineOperations.timelineToSourceMs(placement, host.mosaicTimeMs)
            val numbers = all.filter { it.clipIndex == placement.index }.mapIndexed { i, p -> p.region.id to i + 1 }.toMap()
            overlay.update(MosaicOperations.active(placement.clip, sourceTime), selected,
                host.mosaicSourceToView(placement.clip), numbers)
        }
    }
}
