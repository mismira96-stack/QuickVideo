package com.quickvideo.app

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.quickvideo.app.musicdetector.AudioAnalysis
import com.quickvideo.app.musicdetector.AudioKind
import com.quickvideo.app.musicdetector.AudioSegment
import com.quickvideo.app.musicdetector.MusicSegmentDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * Compact, non-blocking VLLO-style bottom inline panel for YAMNet music segment detection,
 * live timeline highlighting, one-tap segment preview, boundary splitting, and keep-music-only cutting.
 */
class MusicCutPanelController(
    private val activity: AppCompatActivity,
    private val timelineView: VlloTimelineView,
    private val host: Host
) {
    interface Host {
        fun currentClips(): List<VideoClip>
        fun selectedClipIndex(): Int
        fun currentPlayheadMs(): Long
        fun onJumpToTimelineMs(timelineMs: Long, togglePlayIfAtTarget: Boolean)
        fun onApplySplitBoundaries(clipIndex: Int, boundaries: List<Long>)
        fun onApplyKeepOnlyMusic(clipIndex: Int, segments: List<AudioSegment>)
        fun onPanelVisibilityChanged(open: Boolean)
    }

    val panel: LinearLayout
    val isOpen: Boolean
        get() = panel.visibility == View.VISIBLE

    private val loadingContainer: LinearLayout
    private val loadingText: TextView
    private val loadingProgress: ProgressBar

    private val contentContainer: LinearLayout
    private val titleText: TextView
    private val selectAllButton: TextView
    private val chipsScroll: HorizontalScrollView
    private val chipsRow: LinearLayout
    private val emptyText: TextView
    private val actionRow: LinearLayout
    private val splitButton: TextView
    private val keepOnlyButton: TextView
    private val retryButton: TextView

    private val analysisCache = HashMap<String, AudioAnalysis>()
    private var activeJob: Job? = null
    private var requestGeneration: Long = 0L
    private var activeClipIndex: Int = -1
    private var activeClipId: String? = null
    private var activeClipUri: String? = null
    private var visibleSpans: List<VisibleMusicSpan> = emptyList()
    private val selectedSpanKeys = LinkedHashSet<Pair<Long, Long>>()
    private var focusedSpanKey: Pair<Long, Long>? = null

    private val musicMint = Color.parseColor("#34D399")
    private val musicMintDark = Color.parseColor("#13382D")
    private val chipUncheckedBg = Color.parseColor("#2A2E35")

    init {
        panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setBackgroundColor(EditorUi.surface)
            visibility = View.GONE
        }

        // --- Loading row (compact inline, non-blocking) ---
        loadingContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val loadingTop = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        loadingText = TextView(activity).apply {
            text = "오디오 분석 중 · 0%"
            setTextColor(EditorUi.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        loadingTop.addView(loadingText)

        val cancelBtn = TextView(activity).apply {
            text = "취소"
            setTextColor(EditorUi.secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pillBg(Color.parseColor("#32363E"), 10)
            setOnClickListener { close() }
        }
        loadingTop.addView(cancelBtn)
        loadingContainer.addView(loadingTop)

        loadingProgress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(musicMint)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#3A3F47"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(5)
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(2)
            }
        }
        loadingContainer.addView(loadingProgress)
        panel.addView(loadingContainer)

        // --- Compact Result / Empty content container ---
        contentContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        // Single-line compact header to maximize preview height
        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        titleText = TextView(activity).apply {
            setTextColor(EditorUi.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(titleText)

        selectAllButton = TextView(activity).apply {
            text = "전체 해제"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(3), dp(8), dp(3))
            setOnClickListener { toggleSelectAll() }
        }
        headerRow.addView(selectAllButton)

        val closeBtn = TextView(activity).apply {
            text = "✕"
            setTextColor(EditorUi.secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { close() }
        }
        headerRow.addView(closeBtn)
        contentContainer.addView(headerRow)

        chipsScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(5)
                bottomMargin = dp(6)
            }
        }
        chipsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipsScroll.addView(chipsRow)
        contentContainer.addView(chipsScroll)

        emptyText = TextView(activity).apply {
            setTextColor(EditorUi.secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(4), 0, dp(6))
            visibility = View.GONE
        }
        contentContainer.addView(emptyText)

        retryButton = TextView(activity).apply {
            text = "이 클립 분석하기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = pillBg(EditorUi.primary, 9)
            visibility = View.GONE
            setOnClickListener { analyzeSelectedClip(force = true) }
        }
        contentContainer.addView(retryButton)

        actionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        splitButton = TextView(activity).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = pillBg(Color.parseColor("#283046"), 9)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { applySplit() }
        }
        actionRow.addView(splitButton)

        keepOnlyButton = TextView(activity).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = pillBg(EditorUi.primary, 9)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { applyKeepOnly() }
        }
        actionRow.addView(keepOnlyButton)
        contentContainer.addView(actionRow)

        panel.addView(contentContainer)
    }

    fun toggle() {
        if (isOpen) close() else open()
    }

    fun open() {
        panel.visibility = View.VISIBLE
        host.onPanelVisibilityChanged(true)
        analyzeSelectedClip(force = false)
    }

    fun close() {
        requestGeneration++
        activeJob?.cancel()
        activeJob = null
        activeClipIndex = -1
        activeClipId = null
        activeClipUri = null
        visibleSpans = emptyList()
        selectedSpanKeys.clear()
        focusedSpanKey = null
        timelineView.clearMusicOverlay()
        if (panel.visibility != View.GONE) {
            panel.visibility = View.GONE
            host.onPanelVisibilityChanged(false)
        }
    }

    /**
     * Returns true if cached YAMNet analysis exists for [clip]'s source URI and at least
     * half of the clip's active trim range is classified as MUSIC.
     */
    fun isClipMusic(clip: VideoClip): Boolean {
        val uriKey = clip.uri?.toString() ?: return false
        val analysis = analysisCache[uriKey] ?: return false
        val clipDur = clip.trimmedSourceDurationMs
        if (clipDur <= 0L) return false
        var musicMs = 0L
        for (seg in analysis.musicSegments) {
            val s = maxOf(seg.startMs, clip.trimStartMs)
            val e = minOf(seg.endMs, clip.trimEndMs)
            if (e > s) musicMs += (e - s)
        }
        return musicMs * 2L >= clipDur
    }

    /**
     * Keeps the panel strictly synchronized with the currently selected clip and its URI.
     * Cancels in-flight analysis if the user switches to or deletes into a different source video.
     */
    fun onTimelineStateChanged() {
        if (!isOpen) return
        val clips = host.currentClips()
        val idx = host.selectedClipIndex()
        val clip = clips.getOrNull(idx)
        if (clip == null) {
            close()
            return
        }
        val uriKey = clip.uri?.toString()

        // If an analysis is running for a DIFFERENT source video than the current selection, cancel it.
        if (activeJob?.isActive == true) {
            if (uriKey != activeClipUri) {
                requestGeneration++
                activeJob?.cancel()
                activeJob = null
            } else {
                activeClipIndex = idx
                activeClipId = clip.id
                return
            }
        }

        val cached = uriKey?.let { analysisCache[it] }
        if (cached != null) {
            bindAnalysis(idx, clip, cached, resetSelection = clip.id != activeClipId || uriKey != activeClipUri)
        } else {
            activeClipIndex = idx
            activeClipId = clip.id
            activeClipUri = uriKey
            visibleSpans = emptyList()
            selectedSpanKeys.clear()
            focusedSpanKey = null
            timelineView.clearMusicOverlay()
            showUnanalyzedPrompt(idx)
        }
    }

    private fun analyzeSelectedClip(force: Boolean) {
        val clips = host.currentClips()
        val idx = host.selectedClipIndex()
        val clip = clips.getOrNull(idx)
        val uri = clip?.uri
        if (clip == null || uri == null) {
            showError("분석할 클립이 없습니다.")
            return
        }

        val cacheKey = uri.toString()
        if (!force) {
            val cached = analysisCache[cacheKey]
            if (cached != null) {
                bindAnalysis(idx, clip, cached, resetSelection = true)
                return
            }
        }

        val myGeneration = ++requestGeneration
        activeJob?.cancel()
        activeClipIndex = idx
        activeClipId = clip.id
        activeClipUri = cacheKey
        timelineView.clearMusicOverlay()
        showLoading(0)

        activeJob = activity.lifecycleScope.launch {
            try {
                val analysis = withContext(Dispatchers.IO) {
                    runInterruptible {
                        MusicSegmentDetector(activity).analyze(uri) { progress ->
                            val pct = progress.fraction?.let { (it * 100f).toInt().coerceIn(0, 99) }
                            activity.runOnUiThread {
                                if (isOpen && myGeneration == requestGeneration && activeJob?.isActive == true) {
                                    showLoading(pct)
                                }
                            }
                        }
                    }
                }
                // Always cache by source URI, even if the user switched clips mid-flight.
                analysisCache[cacheKey] = analysis

                if (!isOpen || myGeneration != requestGeneration) return@launch
                activeJob = null

                val latestClips = host.currentClips()
                val targetIdx = MusicCutTargetResolver.resolveCompletionTarget(
                    clips = latestClips,
                    analyzedUri = cacheKey,
                    selectedIndex = host.selectedClipIndex()
                )
                if (targetIdx >= 0) {
                    bindAnalysis(targetIdx, latestClips[targetIdx], analysis, resetSelection = true)
                } else {
                    // Original clip was deleted or user moved to another source video: never cross-bind.
                    onTimelineStateChanged()
                }
            } catch (_: CancellationException) {
                // Cancelled cleanly by closing the panel or switching source video
            } catch (_: Throwable) {
                if (isOpen && myGeneration == requestGeneration) {
                    activeJob = null
                    showError("이 영상의 오디오를 분석할 수 없습니다.")
                }
            }
        }
    }

    private fun showLoading(percent: Int?) {
        loadingContainer.visibility = View.VISIBLE
        contentContainer.visibility = View.GONE
        if (percent == null) {
            loadingText.text = "오디오 분석 중..."
            loadingProgress.isIndeterminate = true
        } else {
            loadingText.text = "오디오 분석 중 · $percent%"
            loadingProgress.isIndeterminate = false
            loadingProgress.progress = percent
        }
    }

    private fun showUnanalyzedPrompt(clipIndex: Int) {
        loadingContainer.visibility = View.GONE
        contentContainer.visibility = View.VISIBLE
        titleText.text = "♪ 클립 ${clipIndex + 1} 음악 구간"
        selectAllButton.visibility = View.GONE
        chipsScroll.visibility = View.GONE
        chipsRow.removeAllViews()
        emptyText.visibility = View.GONE
        actionRow.visibility = View.GONE
        retryButton.text = "클립 ${clipIndex + 1} 분석하기"
        retryButton.visibility = View.VISIBLE
    }

    private fun showError(message: String) {
        loadingContainer.visibility = View.GONE
        contentContainer.visibility = View.VISIBLE
        titleText.text = "♪ 음악 구간"
        selectAllButton.visibility = View.GONE
        chipsScroll.visibility = View.GONE
        chipsRow.removeAllViews()
        emptyText.text = message
        emptyText.visibility = View.VISIBLE
        actionRow.visibility = View.GONE
        retryButton.text = "다시 분석"
        retryButton.visibility = View.VISIBLE
    }

    private fun bindAnalysis(
        clipIndex: Int,
        clip: VideoClip,
        analysis: AudioAnalysis,
        resetSelection: Boolean
    ) {
        loadingContainer.visibility = View.GONE
        contentContainer.visibility = View.VISIBLE
        retryButton.visibility = View.GONE

        activeClipIndex = clipIndex
        activeClipId = clip.id
        activeClipUri = clip.uri?.toString()
        visibleSpans = MusicCuts.visibleMusicSpans(clip, analysis)
        val visibleKeySet = visibleSpans.mapTo(HashSet()) { it.key }
        if (resetSelection) {
            selectedSpanKeys.clear()
            for (span in visibleSpans) selectedSpanKeys.add(span.key)
            focusedSpanKey = visibleSpans.firstOrNull()?.key
        } else {
            // Preserve checked/unchecked state by immutable original span key across trims and Undo.
            if (focusedSpanKey !in visibleKeySet) {
                focusedSpanKey = visibleSpans.firstOrNull()?.key
            }
        }

        val totals = MusicCuts.clipDurationByKindMs(clip, analysis)
        val musicSec = (totals[AudioKind.MUSIC] ?: 0L) / 1000.0
        val speechSec = (totals[AudioKind.SPEECH] ?: 0L) / 1000.0

        if (!analysis.hasAudioTrack) {
            titleText.text = "♪ 음악 구간"
            selectAllButton.visibility = View.GONE
            chipsScroll.visibility = View.GONE
            chipsRow.removeAllViews()
            emptyText.text = "오디오 트랙이 없는 영상입니다."
            emptyText.visibility = View.VISIBLE
            actionRow.visibility = View.GONE
            timelineView.clearMusicOverlay()
            return
        }

        if (visibleSpans.isEmpty()) {
            titleText.text = "♪ 음악 구간 없음"
            selectAllButton.visibility = View.GONE
            chipsScroll.visibility = View.GONE
            chipsRow.removeAllViews()
            emptyText.text = "선택한 클립에서 음악 구간을 찾지 못했습니다."
            emptyText.visibility = View.VISIBLE
            actionRow.visibility = View.GONE
            timelineView.clearMusicOverlay()
            return
        }

        titleText.text = "♪ 음악 ${visibleSpans.size}개 · ${formatCompactSeconds(musicSec)} (대화 ${formatCompactSeconds(speechSec)})"
        selectAllButton.visibility = View.VISIBLE
        chipsScroll.visibility = View.VISIBLE
        emptyText.visibility = View.GONE
        actionRow.visibility = View.VISIBLE

        renderChipsAndActions()
    }

    private fun toggleSelectAll() {
        if (visibleSpans.isEmpty()) return
        val allSelected = visibleSpans.all { it.key in selectedSpanKeys }
        if (allSelected) {
            for (span in visibleSpans) selectedSpanKeys.remove(span.key)
        } else {
            for (span in visibleSpans) selectedSpanKeys.add(span.key)
        }
        renderChipsAndActions()
    }

    private fun renderChipsAndActions() {
        val clips = host.currentClips()
        val verifiedIndex = MusicCutTargetResolver.resolveActionTarget(
            clips = clips,
            selectedIndex = host.selectedClipIndex(),
            boundClipId = activeClipId,
            boundUri = activeClipUri
        )
        if (verifiedIndex < 0) {
            onTimelineStateChanged()
            return
        }
        activeClipIndex = verifiedIndex
        val placements = TimelineOperations.placements(clips)
        val placement = placements.getOrNull(verifiedIndex) ?: return
        val clip = placement.clip

        val allSelected = visibleSpans.isNotEmpty() && visibleSpans.all { it.key in selectedSpanKeys }
        selectAllButton.text = if (allSelected) "전체 해제" else "전체 선택"

        chipsRow.removeAllViews()
        val timelineRanges = ArrayList<Pair<Long, Long>>(visibleSpans.size)
        val selectedIndicesForOverlay = HashSet<Int>()
        var focusedIndexForOverlay = -1

        for ((idx, span) in visibleSpans.withIndex()) {
            val seg = span.segment
            val tlStart = TimelineOperations.sourceToTimelineMs(placement, seg.startMs)
            val tlEnd = TimelineOperations.sourceToTimelineMs(placement, seg.endMs)
            timelineRanges.add(tlStart to tlEnd)

            val checked = span.key in selectedSpanKeys
            val focused = span.key == focusedSpanKey
            if (checked) selectedIndicesForOverlay.add(idx)
            if (focused) focusedIndexForOverlay = idx

            val chip = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5), dp(4), dp(9), dp(4))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (checked) musicMintDark else chipUncheckedBg)
                    setStroke(
                        dp(if (focused) 2 else 1),
                        when {
                            focused -> EditorUi.accent
                            checked -> musicMint
                            else -> Color.parseColor("#444A54")
                        }
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(5)
                }
            }

            val checkBadge = TextView(activity).apply {
                text = if (checked) "✓" else ""
                setTextColor(Color.parseColor("#0B1E18"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                    marginEnd = dp(5)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (checked) musicMint else Color.TRANSPARENT)
                    setStroke(dp(1), if (checked) musicMint else Color.parseColor("#7D8590"))
                }
                setOnClickListener {
                    if (span.key in selectedSpanKeys) {
                        selectedSpanKeys.remove(span.key)
                    } else {
                        selectedSpanKeys.add(span.key)
                    }
                    renderChipsAndActions()
                }
            }
            chip.addView(checkBadge)

            val label = TextView(activity).apply {
                text = "♪${idx + 1} ${TimelineOperations.formatDuration(tlStart)}–${TimelineOperations.formatDuration(tlEnd)}"
                setTextColor(if (checked) Color.WHITE else Color.parseColor("#9BA3AE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = if (focused) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                maxLines = 1
                setOnClickListener {
                    val alreadyHere = focusedSpanKey == span.key &&
                        kotlin.math.abs(host.currentPlayheadMs() - tlStart) < 350L
                    focusedSpanKey = span.key
                    renderChipsAndActions()
                    host.onJumpToTimelineMs(tlStart, togglePlayIfAtTarget = alreadyHere)
                }
            }
            chip.addView(label)

            chipsRow.addView(chip)
        }

        timelineView.setMusicOverlay(
            clipIndex = verifiedIndex,
            timelineRangesMs = timelineRanges,
            selectedIndices = selectedIndicesForOverlay,
            focusedIndex = focusedIndexForOverlay
        )

        val chosen = chosenSegments()
        val boundaries = MusicCuts.boundaries(clip, chosen)
        val canSplit = boundaries.isNotEmpty()
        splitButton.text = if (canSplit) "경계 분할 (${boundaries.size}곳)" else "경계 분할"
        splitButton.isEnabled = canSplit
        splitButton.alpha = if (canSplit) 1f else 0.42f

        val canKeepOnly = MusicCuts.keepOnlySegments(clips, verifiedIndex, chosen) != null
        keepOnlyButton.text = if (chosen.isNotEmpty()) "음악만 남기기 (${chosen.size}개)" else "음악만 남기기"
        keepOnlyButton.isEnabled = canKeepOnly
        keepOnlyButton.alpha = if (canKeepOnly) 1f else 0.42f
    }

    private fun chosenSegments(): List<AudioSegment> =
        visibleSpans.filter { it.key in selectedSpanKeys }.map { it.segment }

    private fun applySplit() {
        val clips = host.currentClips()
        val verifiedIndex = MusicCutTargetResolver.resolveActionTarget(
            clips = clips,
            selectedIndex = host.selectedClipIndex(),
            boundClipId = activeClipId,
            boundUri = activeClipUri
        )
        if (verifiedIndex < 0) {
            onTimelineStateChanged()
            return
        }
        val clip = clips[verifiedIndex]
        val boundaries = MusicCuts.boundaries(clip, chosenSegments())
        if (boundaries.isEmpty()) return
        close()
        host.onApplySplitBoundaries(verifiedIndex, boundaries)
    }

    private fun applyKeepOnly() {
        val clips = host.currentClips()
        val verifiedIndex = MusicCutTargetResolver.resolveActionTarget(
            clips = clips,
            selectedIndex = host.selectedClipIndex(),
            boundClipId = activeClipId,
            boundUri = activeClipUri
        )
        if (verifiedIndex < 0) {
            onTimelineStateChanged()
            return
        }
        val chosen = chosenSegments()
        if (chosen.isEmpty()) return
        close()
        host.onApplyKeepOnlyMusic(verifiedIndex, chosen)
    }

    private fun formatCompactSeconds(seconds: Double): String {
        val totalSec = seconds.toInt().coerceAtLeast(0)
        val m = totalSec / 60
        val s = totalSec % 60
        return if (m > 0) "${m}분${s}초" else "${s}초"
    }

    private fun pillBg(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()
}
