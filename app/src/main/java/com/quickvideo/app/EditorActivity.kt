package com.quickvideo.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.quickvideo.app.musicdetector.AudioSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

@OptIn(UnstableApi::class)
class EditorActivity : AppCompatActivity(), MosaicEditor.Host {

    companion object {
        const val EXTRA_VIDEO_URI_STRINGS = "extra_video_uri_strings"
        const val EXTRA_RESUME_DRAFT = "extra_resume_draft"
    }

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var aspectContainer: AspectRatioFrameLayout
    private lateinit var transformOverlayView: VlloTransformOverlayView
    private lateinit var timelineView: VlloTimelineView
    private lateinit var mosaicEditor: MosaicEditor
    private lateinit var musicCutPanel: MusicCutPanelController
    private val mosaicPreview = MosaicPreviewState()
    private val mosaicEffects = MosaicEffect.create { mosaicPreview.regions(it) }
    private var videoEffectsEnabled = false

    private lateinit var timeIndicatorText: TextView
    private lateinit var ratioBadgeButton: TextView
    private lateinit var playPauseButton: TextView
    private lateinit var clipInfoBadge: TextView
    private lateinit var undoButton: TextView
    private lateinit var clipJumpScroll: HorizontalScrollView
    private lateinit var clipJumpRow: LinearLayout
    private lateinit var cutTrimBar: LinearLayout
    private var lastClipJumpKey: String = ""

    // Bottom action bar dynamic buttons
    private lateinit var speedActionIcon: EditorToolIconView
    private lateinit var speedActionLabel: TextView
    private lateinit var transformActionIcon: EditorToolIconView
    private lateinit var transformActionLabel: TextView
    private lateinit var mirrorActionIcon: EditorToolIconView
    private lateinit var mirrorActionLabel: TextView
    private lateinit var muteActionIcon: EditorToolIconView
    private lateinit var muteActionLabel: TextView
    private lateinit var musicActionIcon: EditorToolIconView
    private lateinit var musicActionLabel: TextView

    // Speed Sub-Panel views
    private lateinit var speedPanel: LinearLayout
    private lateinit var speedValueText: TextView
    private lateinit var speedSeekBar: SeekBar
    private val speedPresetButtons = mutableListOf<Pair<Float, TextView>>()

    // Transform (Finger Rotate & Scale & Mirror) Sub-Panel views
    private lateinit var transformPanel: LinearLayout
    private lateinit var rotationValueText: TextView
    private lateinit var rotationSeekBar: SeekBar
    private lateinit var scaleValueText: TextView
    private lateinit var scaleSeekBar: SeekBar
    private var isTransformModeActive: Boolean = false

    private var clips: List<VideoClip> = emptyList()
    private data class EditSnapshot(val clips: List<VideoClip>, val selectedId: String?, val playheadMs: Long)
    private val undoStack = ArrayDeque<EditSnapshot>()
    private var selectedClipIndex: Int = 0
    private var aspectRatioOption: AspectRatioOption = AspectRatioOption.AUTO

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isScrubbing = false
    private var lastScrubSeekUptimeMs = 0L
    private var scrubLastTargetIndex = -1
    private var scrubCrossedBackward = false
    private var isTrimGestureActive = false
    private var trimBaseSourceStartMs = 0L
    private var trimBaseSourceEndMs = 0L
    private var trimInitialPlayerIndex = -1
    private var trimPreviewUsesFullSource = false
    private var lastTrimPreviewSeekUptimeMs = 0L
    private var draftOverwriteProtected = false
    private val debouncedDraftSave = Runnable { saveCurrentDraft(sync = false) }

    private val addVideoLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(15)
    ) { uris ->
        if (uris.isNotEmpty()) {
            EditorDraftStore.persistReadPermissions(this, uris)
            appendVideoUris(uris)
        }
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            if (::player.isInitialized && player.isPlaying && !isScrubbing && clips.isNotEmpty()) {
                syncPlayheadFromPlayer()
            }
            mainHandler.postDelayed(this, 33L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupPlayer()
        setupUi()

        val resumeDraft = intent.getBooleanExtra(EXTRA_RESUME_DRAFT, false) || savedInstanceState != null
        val uriStrings = intent.getStringArrayListExtra(EXTRA_VIDEO_URI_STRINGS) ?: arrayListOf()
        val initialUris = uriStrings.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }

        if (resumeDraft) {
            loadSavedDraft(fallbackUris = initialUris, notifyRestored = true)
            return
        }

        if (initialUris.isEmpty()) {
            Toast.makeText(this, "선택된 동영상이 없습니다.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        loadInitialClips(initialUris)
    }

    private fun ensurePlayerEffectsMode(enableEffects: Boolean, forceRecreate: Boolean = false) {
        if (::player.isInitialized && videoEffectsEnabled == enableEffects && !forceRecreate) return
        if (::player.isInitialized) {
            if (::playerView.isInitialized) playerView.player = null
            player.release()
        }
        setupPlayer(enableEffects)
        if (::playerView.isInitialized) {
            playerView.player = player
        }
    }

    private fun setupPlayer(enableEffects: Boolean = false) {
        videoEffectsEnabled = enableEffects
        val builder = if (enableEffects) {
            ExoPlayer.Builder(this, mosaicPreview.renderers(this))
        } else {
            ExoPlayer.Builder(this)
        }
        player = builder.build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            // Attach GPU effects only when blur/mosaic regions exist; avoids Media3 1.4.1
            // VideoSink backward-seek black-screen bug on multi-split clipped playlists.
            if (enableEffects) {
                setVideoEffects(mosaicEffects)
            }
            addListener(object : Player.Listener {
                override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                    val needRedraw = videoEffectsEnabled && mosaicPreview.consumeFallbackRendered() && !isPlaying && playbackState == Player.STATE_READY
                    updateMosaicPreview(render = needRedraw)
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val idx = currentMediaItemIndex
                    if (idx in clips.indices) {
                        // Paused playlist rebuilds must not overwrite an explicit selection/Undo.
                        if (playWhenReady) {
                            selectedClipIndex = idx
                            if (::timelineView.isInitialized) timelineView.selectClip(idx)
                            if (::musicCutPanel.isInitialized) musicCutPanel.onTimelineStateChanged()
                        }
                        applyClipSpeedToPlayer(idx)
                        updateClipInfoUi()
                        syncTransformPanelToSelectedClip()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updatePlayPauseIcon()
                    if (isPlaying) {
                        val idx = currentMediaItemIndex
                        if (idx in clips.indices) {
                            applyClipSpeedToPlayer(idx)
                        }
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && !isPlaying && mosaicPreview.consumeFallbackRendered()) {
                        updateMosaicPreview(render = true)
                    }
                    if (playbackState == Player.STATE_ENDED && playWhenReady) {
                        pause()
                        val total = TimelineOperations.totalDurationMs(clips)
                        timelineView.setPlayheadPosition(total)
                        updateTimeLabel(total, total)
                    }
                }
            })
        }
    }

    @OptIn(UnstableApi::class)
    private fun setupUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#17181B"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // 1. VLLO Top Toolbar: [✕] [↶ 취소] [비율: 원본] .... [추출하기] (Uniform 36dp height)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setBackgroundColor(Color.parseColor("#222427"))
        }

        val backBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#292C2F"))
                setStroke(dp(1), Color.parseColor("#383B40"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { finish() }
        }
        topBar.addView(backBtn)

        undoButton = TextView(this).apply {
            text = "↶ 취소"
            setTextColor(Color.parseColor("#6E7B96"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(12), 0, dp(12), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#292C2F"))
                setStroke(dp(1), Color.parseColor("#383B40"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply {
                leftMargin = dp(8)
            }
            setOnClickListener { performUndo() }
        }
        topBar.addView(undoButton)

        ratioBadgeButton = TextView(this).apply {
            text = "비율: 원본"
            setTextColor(Color.parseColor("#E4E9F6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(12), 0, dp(12), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#292C2F"))
                setStroke(dp(1), Color.parseColor("#383B40"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply {
                leftMargin = dp(8)
            }
            setOnClickListener { cycleAspectRatio() }
        }
        topBar.addView(ratioBadgeButton)

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        topBar.addView(spacer)

        val exportBtn = TextView(this).apply {
            text = "추출하기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(18), 0, dp(18), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            )
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(EditorUi.primary)
            }
            setOnClickListener { showExportDialog() }
        }
        topBar.addView(exportBtn)
        root.addView(topBar)

        // 2. Video Preview Area with Direct Hand Drag Rotate & Resize Overlay
        val previewStage = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#17181B"))
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        aspectContainer = AspectRatioFrameLayout(this).apply {
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            clipChildren = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }

        playerView = (LayoutInflater.from(this).inflate(
            R.layout.view_editor_player,
            aspectContainer,
            false
        ) as PlayerView).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            player = this@EditorActivity.player
        }
        aspectContainer.addView(playerView)
        playerView.videoSurfaceView?.addOnLayoutChangeListener { surface, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                surface.post {
                    if (!isDestroyed && videoEffectsEnabled && surface.width > 0 && surface.height > 0) {
                        if (oldRight > oldLeft && oldBottom > oldTop && surface is android.view.TextureView) {
                            // Recreate the output Surface as well as its logical size. Some EGL
                            // producers retain the old buffer geometry when a paused panel resizes.
                            player.clearVideoTextureView(surface)
                            player.setVideoTextureView(surface)
                        }
                        // Panel expansion resizes the TextureView. Keep the effects output canvas
                        // in sync even when Media3's surface-size callback is delayed while paused.
                        for (i in 0 until player.rendererCount) {
                            if (player.getRendererType(i) == androidx.media3.common.C.TRACK_TYPE_VIDEO) {
                                player.createMessage(player.getRenderer(i))
                                    .setType(androidx.media3.exoplayer.Renderer.MSG_SET_VIDEO_OUTPUT_RESOLUTION)
                                    .setPayload(androidx.media3.common.util.Size(surface.width, surface.height)).send()
                            }
                        }
                        if (clips.any { it.mosaics.isNotEmpty() } && player.playbackState == Player.STATE_READY && !player.isPlaying) updateMosaicPreview(true)
                    }
                }
            }
        }
        previewStage.addView(aspectContainer)

        // Interactive touch overlay for finger drag rotation & pinch/handle scaling
        transformOverlayView = VlloTransformOverlayView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            onGestureStart = {
                pushUndoSnapshot()
                ensureSelectedClipForTransform()
            }
            onTransformChanged = { newRotation, newScale, newX, newY ->
                if (selectedClipIndex in clips.indices) {
                    ensureSelectedClipForTransform()
                    val cur = clips[selectedClipIndex]
                    clips = TimelineOperations.updateClipTransform(
                        clips,
                        selectedClipIndex,
                        rotationDegrees = newRotation,
                        scaleFactor = newScale,
                        isMirrored = cur.isMirrored,
                        positionX = newX,
                        positionY = newY
                    )
                    applyClipTransformToPreview(clips[selectedClipIndex])
                    updateClipInfoUi()
                    syncTransformPanelToSelectedClip()
                    scheduleDraftSave()
                    timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
                }
            }
            onDoubleTapReset = {
                if (selectedClipIndex in clips.indices) {
                    pushUndoSnapshot()
                    ensureSelectedClipForTransform()
                    clips = TimelineOperations.resetClipTransform(clips, selectedClipIndex)
                    applyClipTransformToPreview(clips[selectedClipIndex])
                    updateClipInfoUi()
                    syncTransformPanelToSelectedClip()
                    scheduleDraftSave()
                    timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
                    Toast.makeText(this@EditorActivity, "위치·각도·크기를 초기화했습니다.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        previewStage.addView(transformOverlayView)
        aspectContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            clips.getOrNull(player.currentMediaItemIndex)?.let { applyClipTransformToPreview(it) }
        }

        clipInfoBadge = TextView(this).apply {
            text = "클립 1/1 · 1.0x"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#A8222427"))
                setStroke(dp(1), Color.parseColor("#383B40"))
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            ).apply {
                setMargins(dp(16), dp(12), dp(16), dp(12))
            }
        }
        previewStage.addView(clipInfoBadge)
        root.addView(previewStage)

        // 3. Transport & Time Bar (FrameLayout so [⏮ ▶ ⏭] is 100% centered with Timeline Playhead)
        val transportBar = FrameLayout(this).apply {
            setPadding(dp(16), dp(6), dp(16), dp(6))
            setBackgroundColor(Color.parseColor("#222427"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        }

        timeIndicatorText = TextView(this).apply {
            text = "00:00.0/00:00.0"
            setTextColor(Color.parseColor("#D8E0F2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            letterSpacing = -0.05f
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            )
        }
        transportBar.addView(timeIndicatorText)

        val centerPlayControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val prevClipBtn = createTransportIconButton("⏮") {
            jumpToClipEdge(previous = true)
        }
        centerPlayControls.addView(prevClipBtn)

        playPauseButton = TextView(this).apply {
            text = "▶"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(EditorUi.primary)
            }
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            setOnClickListener { togglePlayPause() }
        }
        centerPlayControls.addView(playPauseButton)

        val nextClipBtn = createTransportIconButton("⏭") {
            jumpToClipEdge(previous = false)
        }
        centerPlayControls.addView(nextClipBtn)
        transportBar.addView(centerPlayControls)

        val addClipBtn = TextView(this).apply {
            text = "+ 추가"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(34),
                Gravity.END or Gravity.CENTER_VERTICAL
            )
            background = GradientDrawable().apply {
                cornerRadius = dp(17).toFloat()
                setColor(Color.parseColor("#292C2F"))
                setStroke(dp(1), Color.parseColor("#383B40"))
            }
            setOnClickListener {
                player.pause()
                addVideoLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                )
            }
        }
        transportBar.addView(addClipBtn)
        root.addView(transportBar)

        // 3.5. Compact Split-Clip Jump Bar (visible automatically whenever clips.size > 1)
        clipJumpScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#1B1D20"))
            setPadding(dp(12), dp(2), dp(12), dp(2))
            clipToPadding = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        clipJumpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        clipJumpScroll.addView(clipJumpRow)
        root.addView(clipJumpScroll)

        // 4. VLLO Multi-Clip Scrollable Timeline with Fixed Center Playhead
        timelineView = VlloTimelineView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(96)
            )
            listener = object : VlloTimelineView.Listener {
                override fun onScrubStart() {
                    isScrubbing = true
                    lastScrubSeekUptimeMs = 0L
                    scrubLastTargetIndex = player.currentMediaItemIndex
                    scrubCrossedBackward = false
                    player.pause()
                }

                override fun onScrubTo(timelineMs: Long) {
                    val targetIdx = TimelineOperations.findPlacementAt(clips, timelineMs)?.index ?: -1
                    if (scrubLastTargetIndex >= 0 && targetIdx in clips.indices && targetIdx < scrubLastTargetIndex) {
                        scrubCrossedBackward = true
                    }
                    if (targetIdx >= 0) scrubLastTargetIndex = targetIdx
                    val now = SystemClock.uptimeMillis()
                    if (lastScrubSeekUptimeMs == 0L || now - lastScrubSeekUptimeMs >= 80L) {
                        if (lastScrubSeekUptimeMs == 0L) {
                            player.setSeekParameters(SeekParameters(100_000L, 100_000L))
                        }
                        lastScrubSeekUptimeMs = now
                        seekPlayerToTimelineMs(timelineMs, updateClipPlayback = false)
                    }
                    updateTimeLabel(timelineMs, TimelineOperations.totalDurationMs(clips))
                }

                override fun onScrubEnd(timelineMs: Long, seek: Boolean) {
                    val wasFullSource = trimPreviewUsesFullSource
                    isScrubbing = false
                    isTrimGestureActive = false
                    trimPreviewUsesFullSource = false
                    lastTrimPreviewSeekUptimeMs = 0L
                    player.setSeekParameters(SeekParameters.EXACT)
                    val targetIdx = TimelineOperations.findPlacementAt(clips, timelineMs)?.index ?: -1
                    if (scrubLastTargetIndex >= 0 && targetIdx in clips.indices && targetIdx < scrubLastTargetIndex) {
                        scrubCrossedBackward = true
                    }
                    val crossedBack = scrubCrossedBackward
                    scrubLastTargetIndex = -1
                    scrubCrossedBackward = false
                    if (wasFullSource) {
                        rebuildPlayerPlaylistInternal(
                            targetTimelineMs = timelineMs,
                            autoPlay = false,
                            forceResetEffects = videoEffectsEnabled,
                            saveDraft = false
                        )
                    } else if (seek) {
                        if (videoEffectsEnabled && crossedBack) {
                            rebuildPlayerPlaylistInternal(targetTimelineMs = timelineMs, autoPlay = false, forceResetEffects = true)
                        } else {
                            seekPlayerToTimelineMs(timelineMs)
                        }
                    }
                    updateTimeLabel(timelineMs, TimelineOperations.totalDurationMs(clips))
                }

                override fun onClipSelected(index: Int) {
                    this@EditorActivity.selectedClipIndex = index
                    // Selection alone must not put another clip's transform on the visible frame.
                    updateClipInfoUi()
                    syncSpeedPanelToSelectedClip()
                    syncTransformPanelToSelectedClip()
                    if (::musicCutPanel.isInitialized) musicCutPanel.onTimelineStateChanged()
                }

                override fun onClipTrimChanged(
                    index: Int,
                    newTrimStartMs: Long,
                    newTrimEndMs: Long,
                    previewTimelineMs: Long,
                    finished: Boolean
                ) {
                    if (!finished) {
                        val beforeClip = clips.getOrNull(index) ?: return
                        if (!isTrimGestureActive) {
                            if (newTrimStartMs == beforeClip.trimStartMs && newTrimEndMs == beforeClip.trimEndMs) {
                                updateTimeLabel(previewTimelineMs, TimelineOperations.totalDurationMs(clips))
                                updateClipInfoUi()
                                return
                            }
                            isTrimGestureActive = true
                            trimBaseSourceStartMs = beforeClip.trimStartMs
                            trimBaseSourceEndMs = beforeClip.trimEndMs
                            trimInitialPlayerIndex = player.currentMediaItemIndex
                            trimPreviewUsesFullSource = false
                            lastTrimPreviewSeekUptimeMs = 0L
                            pushUndoSnapshot()
                            player.setSeekParameters(SeekParameters(100_000L, 100_000L))
                        }

                        clips = TimelineOperations.updateClipTrim(clips, index, newTrimStartMs, newTrimEndMs)
                        val updatedClip = clips.getOrNull(index)
                        val targetSourceMs = if (newTrimStartMs != trimBaseSourceStartMs) {
                            newTrimStartMs
                        } else {
                            newTrimEndMs
                        }
                        val expandingBeyondBase =
                            newTrimStartMs < trimBaseSourceStartMs || newTrimEndMs > trimBaseSourceEndMs

                        // If restoring previously trimmed footage, temporarily load unclipped source
                        // so live preview shows frames outside the initial ClippingConfiguration.
                        if (expandingBeyondBase && !trimPreviewUsesFullSource && updatedClip?.uri != null) {
                            trimPreviewUsesFullSource = true
                            val fullItem = MediaItem.Builder()
                                .setMediaId(updatedClip.id)
                                .setUri(updatedClip.uri)
                                .build()
                            player.setMediaItems(
                                listOf(fullItem),
                                0,
                                targetSourceMs.coerceIn(0L, updatedClip.sourceDurationMs)
                            )
                            player.prepare()
                            applyClipTransformToPreview(updatedClip)
                            lastTrimPreviewSeekUptimeMs = SystemClock.uptimeMillis()
                        } else {
                            val now = SystemClock.uptimeMillis()
                            if (lastTrimPreviewSeekUptimeMs == 0L || now - lastTrimPreviewSeekUptimeMs >= 80L) {
                                lastTrimPreviewSeekUptimeMs = now
                                if (trimPreviewUsesFullSource && updatedClip != null && player.mediaItemCount > 0) {
                                    player.seekTo(0, targetSourceMs.coerceIn(0L, updatedClip.sourceDurationMs))
                                    applyClipTransformToPreview(updatedClip)
                                } else if (index in 0 until player.mediaItemCount) {
                                    val maxPreparedOffset = (trimBaseSourceEndMs - trimBaseSourceStartMs).coerceAtLeast(0L)
                                    val seekOffsetMs = (targetSourceMs - trimBaseSourceStartMs).coerceIn(0L, maxPreparedOffset)
                                    player.seekTo(index, seekOffsetMs)
                                    updatedClip?.let { applyClipTransformToPreview(it) }
                                }
                            }
                        }
                        updateTimeLabel(previewTimelineMs, TimelineOperations.totalDurationMs(clips))
                        updateClipInfoUi()
                    } else {
                        val hadChange = isTrimGestureActive
                        val wasFullSource = trimPreviewUsesFullSource
                        val crossedBack = videoEffectsEnabled &&
                            (wasFullSource || (trimInitialPlayerIndex >= 0 && index < trimInitialPlayerIndex))
                        isTrimGestureActive = false
                        isScrubbing = false
                        trimPreviewUsesFullSource = false
                        lastTrimPreviewSeekUptimeMs = 0L
                        trimInitialPlayerIndex = -1
                        player.setSeekParameters(SeekParameters.EXACT)
                        if (hadChange || wasFullSource) {
                            clips = TimelineOperations.updateClipTrim(clips, index, newTrimStartMs, newTrimEndMs)
                            rebuildPlayerPlaylistInternal(
                                targetTimelineMs = previewTimelineMs,
                                autoPlay = false,
                                forceResetEffects = crossedBack,
                                saveDraft = hadChange
                            )
                        } else {
                            updateTimeLabel(previewTimelineMs, TimelineOperations.totalDurationMs(clips))
                            updateClipInfoUi()
                        }
                    }
                }
            }
        }
        root.addView(timelineView)

        // 5. Symmetrical 5-Button Cut/Trim Bar: [첨부터] [여기부터] [✂ 분할] [여기까지] [끝까지]
        cutTrimBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
            setBackgroundColor(Color.parseColor("#222427"))
        }

        cutTrimBar.addView(
            createVlloActionButton(EditorToolIconView.IconType.CUT_TO_START, "처음부터") {
                performTrimToVeryStart()
            }.first
        )
        cutTrimBar.addView(
            createVlloActionButton(EditorToolIconView.IconType.CUT_BEFORE, "여기부터") {
                performTrimFromHere()
            }.first
        )
        cutTrimBar.addView(
            createVlloActionButton(EditorToolIconView.IconType.SPLIT, "분할") {
                performSplitAtPlayhead()
            }.first
        )
        cutTrimBar.addView(
            createVlloActionButton(EditorToolIconView.IconType.CUT_AFTER, "여기까지") {
                performTrimToHere()
            }.first
        )
        cutTrimBar.addView(
            createVlloActionButton(EditorToolIconView.IconType.CUT_TO_END, "끝까지") {
                performTrimToVeryEnd()
            }.first
        )
        root.addView(cutTrimBar)

        // 6. Collapsible Sub-Panels (Speed Panel & Hand Rotate/Scale/Mirror Panel)
        speedPanel = buildSpeedControlPanel()
        root.addView(speedPanel)

        transformPanel = buildTransformControlPanel()
        root.addView(transformPanel)
        musicCutPanel = MusicCutPanelController(
            activity = this,
            timelineView = timelineView,
            host = object : MusicCutPanelController.Host {
                override fun currentClips(): List<VideoClip> = clips
                override fun selectedClipIndex(): Int = selectedClipIndex
                override fun currentPlayheadMs(): Long = timelineView.getPlayheadPosition()
                override fun onJumpToTimelineMs(timelineMs: Long, togglePlayIfAtTarget: Boolean) {
                    if (togglePlayIfAtTarget) {
                        togglePlayPause()
                        return
                    }
                    player.pause()
                    timelineView.setPlayheadPosition(timelineMs)
                    seekPlayerToTimelineMs(timelineMs)
                    updateTimeLabel(timelineMs, TimelineOperations.totalDurationMs(clips))
                    updatePlayPauseIcon()
                }
                override fun onApplySplitBoundaries(clipIndex: Int, boundaries: List<Long>) {
                    applyMusicSplitBoundaries(clipIndex, boundaries)
                }
                override fun onApplyKeepOnlyMusic(clipIndex: Int, segments: List<AudioSegment>) {
                    applyKeepOnlyMusicSegments(clipIndex, segments)
                }
                override fun onPanelVisibilityChanged(open: Boolean) {
                    updateClipInfoUi()
                }
            }
        )
        root.addView(musicCutPanel.panel)
        mosaicEditor = MosaicEditor(this, this, timelineView)
        previewStage.addView(mosaicEditor.overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(mosaicEditor.track, root.indexOfChild(cutTrimBar))
        root.addView(mosaicEditor.panel, root.indexOfChild(cutTrimBar))

        // Bottom clip tools: delete stays first for repeated split-and-delete editing.
        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(2), dp(6), dp(4))
            setBackgroundColor(Color.parseColor("#2C2E31"))
        }

        val speedBtnTriple = createVlloActionButton(EditorToolIconView.IconType.SPEED, "배속") {
            toggleSpeedPanel()
        }
        speedActionIcon = speedBtnTriple.second
        speedActionLabel = speedBtnTriple.third
        actionBar.addView(
            createVlloActionButton(EditorToolIconView.IconType.DELETE, "삭제") {
                performDeleteSelectedClip()
            }.first
        )

        val transformBtnTriple = createVlloActionButton(EditorToolIconView.IconType.ROTATE, "회전/크기") {
            toggleTransformPanel()
        }
        transformActionIcon = transformBtnTriple.second
        transformActionLabel = transformBtnTriple.third
        actionBar.addView(transformBtnTriple.first)

        val mirrorBtnTriple = createVlloActionButton(EditorToolIconView.IconType.MIRROR, "좌우반전") {
            performToggleMirror()
        }
        mirrorActionIcon = mirrorBtnTriple.second
        mirrorActionLabel = mirrorBtnTriple.third
        actionBar.addView(mirrorBtnTriple.first)

        val muteBtnTriple = createVlloActionButton(EditorToolIconView.IconType.MUTE_OFF, "음소거") {
            performToggleMute()
        }
        muteActionIcon = muteBtnTriple.second
        muteActionLabel = muteBtnTriple.third
        actionBar.addView(muteBtnTriple.first)

        actionBar.addView(speedBtnTriple.first)

        val musicBtnTriple = createVlloActionButton(EditorToolIconView.IconType.MUSIC_CUT, "음악 구간") {
            toggleMusicCutPanel()
        }
        musicActionIcon = musicBtnTriple.second
        musicActionLabel = musicBtnTriple.third
        actionBar.addView(musicBtnTriple.first)

        root.addView(actionBar)

        // Apply system status bar & navigation bar insets so UI never overlaps nav bar
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, windowInsets ->
            val sysBars = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(
                dp(16) + sysBars.left,
                dp(10) + sysBars.top,
                dp(16) + sysBars.right,
                dp(10)
            )
            transportBar.setPadding(
                dp(16) + sysBars.left,
                dp(6),
                dp(16) + sysBars.right,
                dp(6)
            )
            cutTrimBar.setPadding(
                dp(6) + sysBars.left,
                0,
                dp(6) + sysBars.right,
                0
            )
            speedPanel.setPadding(
                dp(16) + sysBars.left,
                dp(8),
                dp(16) + sysBars.right,
                dp(8)
            )
            transformPanel.setPadding(
                dp(16) + sysBars.left,
                dp(8),
                dp(16) + sysBars.right,
                dp(8)
            )
            mosaicEditor.track.setPadding(
                sysBars.left,
                0,
                sysBars.right,
                0
            )
            mosaicEditor.panel.setPadding(
                dp(12) + sysBars.left,
                0,
                dp(12) + sysBars.right,
                0
            )
            actionBar.setPadding(
                dp(6) + sysBars.left,
                dp(2),
                dp(6) + sysBars.right,
                dp(4) + sysBars.bottom
            )
            windowInsets
        }

        setContentView(root)
    }

    private fun buildSpeedControlPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(EditorUi.surface)
            visibility = View.GONE
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(this).apply {
            text = "클립 배속 조절 (0.25x ~ 2.0x)"
            setTextColor(Color.parseColor("#B5C0D8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(title)

        speedValueText = TextView(this).apply {
            text = "1.0x"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        headerRow.addView(speedValueText)

        val closeSpeedBtn = TextView(this).apply {
            text = "완료"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(4), dp(4), dp(4))
            setOnClickListener {
                panel.visibility = View.GONE
            }
        }
        headerRow.addView(closeSpeedBtn)
        panel.addView(headerRow)

        speedSeekBar = SeekBar(this).apply {
            max = 35
            progress = 15 // 1.0x
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val speed = 0.25f + progress * 0.05f
                    speedValueText.text = String.format("%.2fx", speed).replace(".00x", ".0x")
                    if (fromUser) {
                        applySpeedToSelectedClip(speed, rebuildPlayer = false)
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    pushUndoSnapshot()
                    player.pause()
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val speed = 0.25f + (seekBar?.progress ?: 15) * 0.05f
                    applySpeedToSelectedClip(speed, rebuildPlayer = true)
                }
            })
        }
        panel.addView(speedSeekBar)

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val presets = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        speedPresetButtons.clear()
        for (preset in presets) {
            val btn = TextView(this).apply {
                text = if (preset == 1.0f || preset == 2.0f || preset == 0.5f || preset == 1.5f) {
                    String.format("%.1fx", preset)
                } else {
                    String.format("%.2fx", preset)
                }
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(7), dp(4), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
                setOnClickListener {
                    pushUndoSnapshot()
                    applySpeedToSelectedClip(preset, rebuildPlayer = true)
                }
            }
            speedPresetButtons.add(preset to btn)
            presetRow.addView(btn)
        }
        panel.addView(presetRow)
        return panel
    }

    private fun buildTransformControlPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(EditorUi.surface)
            visibility = View.GONE
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val hintText = TextView(this).apply {
            text = "드래그로 이동\n핀치·회전"
            contentDescription = "한 손가락 드래그로 위치 이동. 두 손가락으로 확대와 회전."
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(hintText)

        val rotate90Btn = TextView(this).apply {
            text = "↻ 90°"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(EditorUi.primary)
            }
            setOnClickListener {
                performRotate90()
            }
        }
        headerRow.addView(rotate90Btn)

        val resetBtn = TextView(this).apply {
            text = "초기화"
            setTextColor(Color.parseColor("#B5C0D8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                if (selectedClipIndex in clips.indices) {
                    pushUndoSnapshot()
                    ensureSelectedClipForTransform()
                    clips = TimelineOperations.resetClipTransform(clips, selectedClipIndex)
                    applyClipTransformToPreview(clips[selectedClipIndex])
                    updateClipInfoUi()
                    syncTransformPanelToSelectedClip()
                    scheduleDraftSave()
                    timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
                }
            }
        }
        headerRow.addView(resetBtn)

        val closeBtn = TextView(this).apply {
            text = "완료"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener {
                setTransformMode(false)
            }
        }
        headerRow.addView(closeBtn)
        panel.addView(headerRow)

        // Row 1: Angle slider (-180° .. +180°)
        val angleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        }
        val angleLabel = TextView(this).apply {
            text = "각도"
            setTextColor(Color.parseColor("#D8E0F2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        angleRow.addView(angleLabel)

        rotationSeekBar = SeekBar(this).apply {
            max = 360 // 0..360 => -180°..+180°
            progress = 180
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val deg = (progress - 180).toFloat()
                    rotationValueText.text = "${deg.roundToInt()}°"
                    if (fromUser && selectedClipIndex in clips.indices) {
                        val cur = clips[selectedClipIndex]
                        clips = TimelineOperations.updateClipTransform(
                            clips,
                            selectedClipIndex,
                            rotationDegrees = deg,
                            scaleFactor = cur.scaleFactor,
                            isMirrored = cur.isMirrored
                        )
                        applyClipTransformToPreview(clips[selectedClipIndex])
                        updateClipInfoUi()
                        timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    pushUndoSnapshot()
                    ensureSelectedClipForTransform()
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    scheduleDraftSave()
                }
            })
        }
        angleRow.addView(rotationSeekBar)

        rotationValueText = TextView(this).apply {
            text = "0°"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(46), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        angleRow.addView(rotationValueText)
        panel.addView(angleRow)

        // Row 2: Scale slider (30% .. 300%)
        val scaleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        }
        val scaleLabel = TextView(this).apply {
            text = "크기"
            setTextColor(Color.parseColor("#D8E0F2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        scaleRow.addView(scaleLabel)

        scaleSeekBar = SeekBar(this).apply {
            max = 370 // 0..370 => 30% .. 400%
            progress = 70 // 100%
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val pct = 30 + progress
                    scaleValueText.text = "${pct}%"
                    if (fromUser && selectedClipIndex in clips.indices) {
                        val cur = clips[selectedClipIndex]
                        clips = TimelineOperations.updateClipTransform(
                            clips,
                            selectedClipIndex,
                            rotationDegrees = cur.rotationDegrees,
                            scaleFactor = pct / 100f,
                            isMirrored = cur.isMirrored
                        )
                        applyClipTransformToPreview(clips[selectedClipIndex])
                        updateClipInfoUi()
                        timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    pushUndoSnapshot()
                    ensureSelectedClipForTransform()
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    scheduleDraftSave()
                }
            })
        }
        scaleRow.addView(scaleSeekBar)

        scaleValueText = TextView(this).apply {
            text = "100%"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(46), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        scaleRow.addView(scaleValueText)
        panel.addView(scaleRow)

        return panel
    }

    private fun createTransportIconButton(symbol: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = symbol
            setTextColor(Color.parseColor("#D0D8EC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            setOnClickListener { onClick() }
        }
    }

    private fun createVlloActionButton(
        iconType: EditorToolIconView.IconType,
        label: String,
        onClick: () -> Unit
    ): Triple<LinearLayout, EditorToolIconView, TextView> {
        val iconView = EditorToolIconView(this, iconType).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            setHighlighted(iconType == EditorToolIconView.IconType.SPLIT)
        }
        val labelView = TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#D8E0F2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT
            includeFontPadding = false
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, 0)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(2), dp(3), dp(2), dp(3))
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            addView(iconView)
            addView(labelView)
            setOnClickListener { onClick() }
            contentDescription = label
        }
        return Triple(container, iconView, labelView)
    }

    private fun loadSavedDraft(fallbackUris: List<Uri>, notifyRestored: Boolean) {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val raw = EditorDraftStore.load(this@EditorActivity) ?: return@withContext null
                raw to EditorDraftStore.resolveAccessibleClips(this@EditorActivity, raw)
            }
            if (loaded != null) {
                val (_, resolution) = loaded
                val restored = resolution.accessibleDraft
                if (restored != null && !resolution.hasMissing) {
                    applyRestoredDraft(restored, protectOverwrite = false, notifyRestored = notifyRestored)
                    return@launch
                }
                if (restored != null && resolution.hasMissing) {
                    // Do NOT silently drop missing clips or overwrite the saved draft file.
                    AlertDialog.Builder(this@EditorActivity)
                        .setTitle("일부 원본 영상에 접근할 수 없어요")
                        .setMessage(
                            "임시저장된 ${resolution.totalCount}개 중 ${resolution.missingCount}개 원본 파일에 현재 접근할 수 없습니다.\n\n" +
                                "남은 ${restored.clips.size}개 클립만 임시로 열어 볼까요? 새로 편집하기 전까지 원래 임시저장은 그대로 보관됩니다."
                        )
                        .setCancelable(false)
                        .setNegativeButton("돌아가기") { _, _ -> finish() }
                        .setPositiveButton("남은 클립 열기") { _, _ ->
                            applyRestoredDraft(restored, protectOverwrite = true, notifyRestored = false)
                        }
                        .show()
                    return@launch
                }
                // All clips in a valid saved draft are currently unreadable:
                // ALWAYS preserve the saved draft untouched (never fall back to unedited Intent URIs).
                Toast.makeText(
                    this@EditorActivity,
                    "원본 영상에 접근할 수 없습니다. 권한이나 저장소를 확인한 뒤 다시 시도해 주세요.",
                    Toast.LENGTH_LONG
                ).show()
                finish()
                return@launch
            }
            if (fallbackUris.isNotEmpty()) {
                loadInitialClips(fallbackUris)
            } else {
                Toast.makeText(this@EditorActivity, "복구할 임시저장 내역이 없습니다.", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun applyRestoredDraft(restored: EditorDraft, protectOverwrite: Boolean, notifyRestored: Boolean) {
        draftOverwriteProtected = protectOverwrite
        clips = restored.clips
        aspectRatioOption = restored.aspectRatio
        ratioBadgeButton.text = "비율: ${aspectRatioOption.label}"
        selectedClipIndex = restored.selectedClipIndex.coerceIn(0, clips.lastIndex)
        updateAspectContainerRatio()
        rebuildPlayerPlaylistInternal(
            targetTimelineMs = restored.playheadMs,
            autoPlay = false,
            forceResetEffects = false,
            saveDraft = !protectOverwrite
        )
        if (notifyRestored) {
            Toast.makeText(this, "이전 편집 내용을 복구했습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun scheduleDraftSave(userEdit: Boolean = true) {
        if (userEdit) draftOverwriteProtected = false
        if (draftOverwriteProtected || clips.isEmpty() || !::timelineView.isInitialized) return
        mainHandler.removeCallbacks(debouncedDraftSave)
        mainHandler.postDelayed(debouncedDraftSave, 250L)
    }

    private fun saveCurrentDraft(sync: Boolean = false) {
        if (draftOverwriteProtected || clips.isEmpty() || !::timelineView.isInitialized) return
        val safeIndex = selectedClipIndex.coerceIn(0, clips.lastIndex)
        val draft = EditorDraft(
            savedAtMs = System.currentTimeMillis(),
            aspectRatio = aspectRatioOption,
            selectedClipIndex = safeIndex,
            playheadMs = timelineView.getPlayheadPosition(),
            clips = clips.toList(),
            selectedClipId = clips[safeIndex].id
        )
        if (sync) {
            mainHandler.removeCallbacks(debouncedDraftSave)
            EditorDraftStore.save(this, draft)
        } else {
            EditorDraftStore.saveAsync(this, draft)
        }
    }

    private fun loadInitialClips(uris: List<Uri>) {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                uris.mapNotNull { VideoRepository.inspectVideoClip(this@EditorActivity, it) }
            }
            if (loaded.isEmpty()) {
                Toast.makeText(this@EditorActivity, "영상을 불러올 수 없습니다.", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            clips = loaded
            selectedClipIndex = 0
            updateAspectContainerRatio()
            rebuildPlayerPlaylist(targetTimelineMs = 0L, autoPlay = false)
        }
    }

    private fun appendVideoUris(uris: List<Uri>) {
        lifecycleScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { VideoRepository.inspectVideoClip(this@EditorActivity, it) }
            }
            if (added.isNotEmpty()) {
                pushUndoSnapshot()
                val currentPlayhead = timelineView.getPlayheadPosition()
                clips = clips + added
                selectedClipIndex = clips.lastIndex
                rebuildPlayerPlaylist(targetTimelineMs = currentPlayhead, autoPlay = false)
                Toast.makeText(this@EditorActivity, "${added.size}개 영상이 추가되었습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pushUndoSnapshot() {
        draftOverwriteProtected = false
        if (clips.isNotEmpty()) {
            if (undoStack.size >= 20) undoStack.removeFirst()
            undoStack.addLast(EditSnapshot(clips.toList(), clips.getOrNull(selectedClipIndex)?.id, timelineView.getPlayheadPosition()))
            updateUndoButtonState()
        }
    }

    private fun performUndo() {
        if (undoStack.isEmpty()) {
            Toast.makeText(this, "되돌릴 작업이 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        player.pause()
        val snapshot = undoStack.removeLast()
        clips = snapshot.clips
        selectedClipIndex = clips.indexOfFirst { it.id == snapshot.selectedId }.coerceAtLeast(0)
        updateUndoButtonState()
        val clampedPlayhead = snapshot.playheadMs
            .coerceIn(0L, TimelineOperations.totalDurationMs(clips))
        rebuildPlayerPlaylist(targetTimelineMs = clampedPlayhead, autoPlay = false)
    }

    private fun updateUndoButtonState() {
        undoButton.setTextColor(
            if (undoStack.isNotEmpty()) Color.WHITE else Color.parseColor("#6E7B96")
        )
    }

    /**
     * Cut Row Action 1: 처음부터 (Restore start trim to 00:00 and move playhead to start, or jump to start)
     */
    private fun performTrimToVeryStart() {
        player.pause()
        val playhead = timelineView.getPlayheadPosition()
        val result = TimelineOperations.trimToVeryStart(clips, playhead, selectedClipIndex) ?: return
        val (updatedClips, targetMs, modified) = result
        if (modified) {
            pushUndoSnapshot()
            clips = updatedClips
            rebuildPlayerPlaylist(targetTimelineMs = targetMs, autoPlay = false)
            Toast.makeText(this, "잘라낸 앞부분을 처음부터 다시 붙였습니다.", Toast.LENGTH_SHORT).show()
        } else {
            timelineView.setPlayheadPosition(targetMs)
            seekPlayerToTimelineMs(targetMs)
            updateTimeLabel(targetMs, TimelineOperations.totalDurationMs(clips))
            Toast.makeText(this, "처음 위치로 이동했습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Cut Row Action 2: 여기부터 (Trim Start to Playhead)
     */
    private fun performTrimFromHere() {
        player.pause()
        val playhead = timelineView.getPlayheadPosition()
        val result = TimelineOperations.trimFromHere(clips, playhead)
        if (result == null) {
            Toast.makeText(this, "현재 위치에서 앞부분을 더 자를 수 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndoSnapshot()
        clips = result.first
        rebuildPlayerPlaylist(targetTimelineMs = result.second, autoPlay = false)
        Toast.makeText(this, "여기부터 시작하도록 앞부분을 잘랐습니다.", Toast.LENGTH_SHORT).show()
    }

    /**
     * Cut Row Action 3: 분할 (Split at Playhead)
     */
    private fun performSplitAtPlayhead() {
        player.pause()
        val playhead = timelineView.getPlayheadPosition()
        val splitResult = TimelineOperations.splitAt(clips, playhead)
        if (splitResult == null) {
            Toast.makeText(this, "클립의 양 끝에서는 분할할 수 없습니다. 재생선을 안쪽으로 이동해 주세요.", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndoSnapshot()
        clips = splitResult.first
        selectedClipIndex = splitResult.second
        rebuildPlayerPlaylist(targetTimelineMs = playhead, autoPlay = false)
        Toast.makeText(this, "클립이 분할되었습니다.", Toast.LENGTH_SHORT).show()
    }

    /**
     * Cut Row Action 4: 여기까지 (Trim End to Playhead)
     */
    private fun performTrimToHere() {
        player.pause()
        val playhead = timelineView.getPlayheadPosition()
        val result = TimelineOperations.trimToHere(clips, playhead)
        if (result == null) {
            Toast.makeText(this, "현재 위치에서 뒷부분을 더 자를 수 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndoSnapshot()
        clips = result.first
        rebuildPlayerPlaylist(targetTimelineMs = result.second, autoPlay = false)
        Toast.makeText(this, "여기까지만 나오도록 뒷부분을 잘랐습니다.", Toast.LENGTH_SHORT).show()
    }

    /**
     * Cut Row Action 5: 끝까지 (Restore end trim to full duration keeping playhead at seam, or jump to end)
     */
    private fun performTrimToVeryEnd() {
        player.pause()
        val playhead = timelineView.getPlayheadPosition()
        val result = TimelineOperations.trimToVeryEnd(clips, playhead, selectedClipIndex) ?: return
        val (updatedClips, targetMs, modified) = result
        if (modified) {
            pushUndoSnapshot()
            clips = updatedClips
            rebuildPlayerPlaylist(targetTimelineMs = targetMs, autoPlay = false)
            Toast.makeText(this, "잘라낸 뒷부분을 끝까지 다시 붙였습니다.", Toast.LENGTH_SHORT).show()
        } else {
            timelineView.setPlayheadPosition(targetMs)
            seekPlayerToTimelineMs(targetMs)
            updateTimeLabel(targetMs, TimelineOperations.totalDurationMs(clips))
            Toast.makeText(this, "끝 위치로 이동했습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Tool Bar Action 1: 배속 (Speed 0.25x ~ 2.0x)
     */
    private fun toggleSpeedPanel() {
        if (::mosaicEditor.isInitialized) mosaicEditor.close()
        if (::musicCutPanel.isInitialized) musicCutPanel.close()
        if (speedPanel.visibility == View.VISIBLE) {
            speedPanel.visibility = View.GONE
        } else {
            setTransformMode(false)
            syncSpeedPanelToSelectedClip()
            speedPanel.visibility = View.VISIBLE
        }
        updateEditorChromeForPanels()
    }

    /**
     * Tool Bar Action 2: 회전/크기 (Hand Drag Rotate & Scale Mode + Slider Panel)
     */
    private fun toggleTransformPanel() {
        setTransformMode(!isTransformModeActive)
    }

    private fun setTransformMode(active: Boolean) {
        if (active && ::mosaicEditor.isInitialized) mosaicEditor.close()
        if (active && ::musicCutPanel.isInitialized) musicCutPanel.close()
        isTransformModeActive = active
        if (active) {
            ensureSelectedClipForTransform()
            speedPanel.visibility = View.GONE
            syncTransformPanelToSelectedClip()
            transformPanel.visibility = View.VISIBLE
        } else {
            transformPanel.visibility = View.GONE
        }
        val clip = clips.getOrNull(player.currentMediaItemIndex)
        if (clip != null) {
            applyClipTransformToPreview(clip)
        }
        updateClipInfoUi()
    }

    /**
     * Tool Bar Action: 음악 구간 (YAMNet inline music segment detector & cutter)
     */
    private fun toggleMusicCutPanel() {
        if (!::musicCutPanel.isInitialized) return
        if (musicCutPanel.isOpen) {
            musicCutPanel.close()
            return
        }
        player.pause()
        updatePlayPauseIcon()
        if (::mosaicEditor.isInitialized) mosaicEditor.close()
        speedPanel.visibility = View.GONE
        setTransformMode(false)
        musicCutPanel.open()
    }

    private fun applyMusicSplitBoundaries(clipIndex: Int, boundaries: List<Long>) {
        if (clipIndex !in clips.indices || boundaries.isEmpty()) return
        player.pause()
        val beforePlacement = TimelineOperations.placements(clips).getOrNull(clipIndex)
        pushUndoSnapshot()
        val updated = MusicCuts.split(clips, clipIndex, boundaries)
        if (updated.size == clips.size) {
            Toast.makeText(this, "클립 안에 적용할 분할 지점이 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        val splitCount = updated.size - clips.size
        clips = updated
        selectedClipIndex = clipIndex.coerceIn(0, clips.lastIndex)
        val targetMs = if (beforePlacement != null) {
            TimelineOperations.sourceToTimelineMs(beforePlacement, boundaries.first())
        } else {
            0L
        }
        rebuildPlayerPlaylist(targetTimelineMs = targetMs, autoPlay = false)
        Toast.makeText(this, "음악 경계 ${splitCount}곳에서 분할했습니다.", Toast.LENGTH_SHORT).show()
    }

    private fun applyKeepOnlyMusicSegments(clipIndex: Int, segments: List<AudioSegment>) {
        if (clipIndex !in clips.indices || segments.isEmpty()) return
        player.pause()
        val updated = MusicCuts.keepOnlySegments(clips, clipIndex, segments)
        if (updated == null) {
            Toast.makeText(this, "잘라낼 비음악 구간이 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndoSnapshot()
        clips = updated
        selectedClipIndex = clipIndex.coerceIn(0, clips.lastIndex)
        val targetMs = TimelineOperations.placements(clips).getOrNull(selectedClipIndex)?.timelineStartMs ?: 0L
        rebuildPlayerPlaylist(targetTimelineMs = targetMs, autoPlay = false)
        Toast.makeText(this, "음악 구간 ${segments.size}개만 남겼습니다.", Toast.LENGTH_SHORT).show()
    }

    private fun syncSpeedPanelToSelectedClip() {
        val clip = clips.getOrNull(selectedClipIndex) ?: return
        val progress = ((clip.speed - 0.25f) / 0.05f).roundToInt().coerceIn(0, 35)
        speedSeekBar.progress = progress
        speedValueText.text = String.format("%.2fx", clip.speed).replace(".00x", ".0x")

        for ((presetVal, btn) in speedPresetButtons) {
            val active = abs(clip.speed - presetVal) < 0.02f
            btn.setTextColor(Color.WHITE)
            btn.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            btn.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (active) EditorUi.primary else Color.parseColor("#283046"))
            }
        }
    }

    private fun syncTransformPanelToSelectedClip() {
        val clip = clips.getOrNull(selectedClipIndex) ?: return
        val degInt = clip.rotationDegrees.roundToInt().coerceIn(-180, 180)
        rotationSeekBar.progress = (degInt + 180).coerceIn(0, 360)
        rotationValueText.text = "${degInt}°"

        val scalePct = (clip.scaleFactor * 100f).roundToInt().coerceIn(30, 400)
        scaleSeekBar.progress = (scalePct - 30).coerceIn(0, 370)
        scaleValueText.text = "${scalePct}%"
    }

    private fun applySpeedToSelectedClip(speed: Float, rebuildPlayer: Boolean) {
        if (selectedClipIndex !in clips.indices) return
        clips = TimelineOperations.updateClipSpeed(clips, selectedClipIndex, speed)
        val placements = TimelineOperations.placements(clips)
        val targetMs = placements[selectedClipIndex].timelineStartMs
        timelineView.setTimelineData(clips, selectedClipIndex, targetMs)
        updateClipInfoUi()
        syncSpeedPanelToSelectedClip()
        updateTimeLabel(targetMs, TimelineOperations.totalDurationMs(clips))

        if (rebuildPlayer) {
            applyClipSpeedToPlayer(selectedClipIndex)
            seekPlayerToTimelineMs(targetMs)
        }
    }

    /**
     * Tool Bar Action 3: 좌우반전 (Horizontal Mirror)
     */
    private fun performToggleMirror() {
        if (selectedClipIndex !in clips.indices) return
        pushUndoSnapshot()
        ensureSelectedClipForTransform()
        clips = TimelineOperations.toggleClipMirror(clips, selectedClipIndex)
        val clip = clips[selectedClipIndex]
        applyClipTransformToPreview(clip)
        timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
        updateClipInfoUi()
        scheduleDraftSave()
        Toast.makeText(
            this,
            if (clip.isMirrored) "영상을 좌우반전했습니다." else "좌우반전을 해제했습니다.",
            Toast.LENGTH_SHORT
        ).show()
    }

    /**
     * Tool Bar Action 4: 음소거 (Toggle Mute on selected clip)
     */
    private fun performToggleMute() {
        if (selectedClipIndex !in clips.indices) return
        pushUndoSnapshot()
        clips = TimelineOperations.toggleClipMute(clips, selectedClipIndex)
        val nowMuted = clips[selectedClipIndex].isMuted
        timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
        applyClipSpeedToPlayer(selectedClipIndex)
        updateClipInfoUi()
        scheduleDraftSave()
        Toast.makeText(
            this,
            if (nowMuted) "선택한 클립을 음소거했습니다." else "선택한 클립 소리를 켰습니다.",
            Toast.LENGTH_SHORT
        ).show()
    }

    /**
     * 90° Quick Rotate
     */
    private fun performRotate90() {
        if (selectedClipIndex !in clips.indices) return
        pushUndoSnapshot()
        ensureSelectedClipForTransform()
        clips = TimelineOperations.rotateClip90(clips, selectedClipIndex)
        val clip = clips[selectedClipIndex]
        applyClipTransformToPreview(clip)
        timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
        updateClipInfoUi()
        syncTransformPanelToSelectedClip()
    }

    /**
     * Tool Bar Action 5: 삭제 (Delete Clip)
     */
    private fun performDeleteSelectedClip() {
        if (clips.size <= 1) {
            Toast.makeText(this, "최소 1개의 영상 클립이 있어야 합니다.", Toast.LENGTH_SHORT).show()
            return
        }
        player.pause()
        selectedClipIndex = timelineView.selectedClipIndex
        pushUndoSnapshot()
        val mutable = clips.toMutableList()
        mutable.removeAt(selectedClipIndex)
        clips = mutable
        selectedClipIndex = selectedClipIndex.coerceIn(0, clips.lastIndex)
        val placements = TimelineOperations.placements(clips)
        val newPlayhead = placements[selectedClipIndex].timelineStartMs
        rebuildPlayerPlaylist(targetTimelineMs = newPlayhead, autoPlay = false)
        Toast.makeText(this, "선택한 클립을 삭제했습니다.", Toast.LENGTH_SHORT).show()
    }

    private fun jumpToClipEdge(previous: Boolean) {
        player.pause()
        val placements = TimelineOperations.placements(clips)
        if (placements.isEmpty()) return
        val cur = timelineView.getPlayheadPosition()

        val target = if (previous) {
            placements.lastOrNull { it.timelineStartMs < cur - 80L }?.timelineStartMs ?: 0L
        } else {
            placements.firstOrNull { it.timelineStartMs > cur + 80L }?.timelineStartMs
                ?: placements.last().timelineEndMs
        }
        timelineView.setPlayheadPosition(target)
        seekPlayerToTimelineMs(target)
        updateTimeLabel(target, TimelineOperations.totalDurationMs(clips))
        updatePlayPauseIcon()
        updateClipInfoUi()
    }

    private fun jumpToClipIndex(index: Int) {
        val placements = TimelineOperations.placements(clips)
        val placement = placements.getOrNull(index) ?: return
        val targetMs = placement.timelineStartMs
        val alreadyHere = selectedClipIndex == index &&
            abs(timelineView.getPlayheadPosition() - targetMs) < 350L
        if (alreadyHere) {
            togglePlayPause()
            return
        }
        player.pause()
        selectedClipIndex = index
        timelineView.setTimelineData(clips, selectedClipIndex, targetMs)
        seekPlayerToTimelineMs(targetMs)
        updateTimeLabel(targetMs, TimelineOperations.totalDurationMs(clips))
        updatePlayPauseIcon()
        updateClipInfoUi()
        syncSpeedPanelToSelectedClip()
        syncTransformPanelToSelectedClip()
        if (::musicCutPanel.isInitialized) musicCutPanel.onTimelineStateChanged()
    }

    private fun updateEditorChromeForPanels() {
        if (!::cutTrimBar.isInitialized) return
        val speedOpen = ::speedPanel.isInitialized && speedPanel.visibility == View.VISIBLE
        val transformOpen = ::transformPanel.isInitialized && transformPanel.visibility == View.VISIBLE
        val musicOpen = ::musicCutPanel.isInitialized && musicCutPanel.isOpen
        val anySubPanelOpen = speedOpen || transformOpen || musicOpen
        cutTrimBar.visibility = if (anySubPanelOpen) View.GONE else View.VISIBLE
        refreshClipJumpBar()
    }

    private fun refreshClipJumpBar() {
        if (!::clipJumpScroll.isInitialized) return
        val musicOpen = ::musicCutPanel.isInitialized && musicCutPanel.isOpen
        if (clips.size <= 1 || musicOpen) {
            if (clipJumpScroll.visibility != View.GONE) {
                clipJumpScroll.visibility = View.GONE
            }
            if (clips.size <= 1) {
                clipJumpRow.removeAllViews()
                lastClipJumpKey = ""
            }
            return
        }

        val musicFlags = BooleanArray(clips.size) { idx ->
            ::musicCutPanel.isInitialized && musicCutPanel.isClipMusic(clips[idx])
        }
        val key = buildString {
            append(selectedClipIndex)
            for (i in clips.indices) {
                append('|').append(clips[i].id)
                append(':').append(clips[i].timelineDurationMs / 100L)
                if (musicFlags[i]) append('M')
            }
        }
        if (key == lastClipJumpKey && clipJumpScroll.visibility == View.VISIBLE) return
        lastClipJumpKey = key

        clipJumpScroll.visibility = View.VISIBLE
        clipJumpRow.removeAllViews()
        val mintColor = Color.parseColor("#34D399")
        var selectedChipView: View? = null

        for (i in clips.indices) {
            val isSelected = i == selectedClipIndex
            val isMusic = musicFlags[i]
            val durLabel = TimelineOperations.formatDuration(clips[i].timelineDurationMs)
            val chipText = if (isMusic) "♪ #${i + 1} $durLabel" else "#${i + 1} $durLabel"
            val chip = TextView(this).apply {
                text = chipText
                setTextColor(
                    when {
                        isSelected -> Color.WHITE
                        isMusic -> mintColor
                        else -> Color.parseColor("#C2C8D0")
                    }
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                includeFontPadding = false
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = dp(11).toFloat()
                    setColor(
                        when {
                            isSelected -> EditorUi.selected
                            isMusic -> Color.parseColor("#172C26")
                            else -> Color.parseColor("#272A2E")
                        }
                    )
                    setStroke(
                        dp(1),
                        when {
                            isSelected -> EditorUi.accent
                            isMusic -> Color.parseColor("#4D34D399")
                            else -> Color.parseColor("#393D43")
                        }
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(5)
                }
                setOnClickListener { jumpToClipIndex(i) }
            }
            if (isSelected) selectedChipView = chip
            clipJumpRow.addView(chip)
        }

        selectedChipView?.let { targetView ->
            clipJumpScroll.post {
                val targetX = (targetView.left - (clipJumpScroll.width - targetView.width) / 2).coerceAtLeast(0)
                clipJumpScroll.smoothScrollTo(targetX, 0)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun cycleAspectRatio() {
        val all = AspectRatioOption.entries
        val nextIdx = (all.indexOf(aspectRatioOption) + 1) % all.size
        aspectRatioOption = all[nextIdx]
        ratioBadgeButton.text = "비율: ${aspectRatioOption.label}"
        updateAspectContainerRatio()
        scheduleDraftSave()
    }

    @OptIn(UnstableApi::class)
    private fun updateAspectContainerRatio() {
        val activeClip = clips.firstOrNull()
        val ratio = aspectRatioOption.ratio ?: run {
            if (activeClip != null && activeClip.height > 0) {
                activeClip.width.toFloat() / activeClip.height.toFloat()
            } else {
                9f / 16f
            }
        }
        aspectContainer.setAspectRatio(ratio)
    }

    private fun applyClipTransformToPreview(clip: VideoClip) {
        updateAspectContainerRatio()
        val mirrorSign = if (clip.isMirrored) -1f else 1f
        playerView.scaleX = mirrorSign * clip.scaleFactor
        playerView.scaleY = clip.scaleFactor
        playerView.rotation = clip.rotationDegrees
        playerView.translationX = clip.positionX * aspectContainer.width
        playerView.translationY = clip.positionY * aspectContainer.height
        transformOverlayView.setOutputFrame(aspectContainer.left.toFloat(), aspectContainer.top.toFloat(),
            aspectContainer.width.toFloat(), aspectContainer.height.toFloat())
        transformOverlayView.updateTransformState(
            rotationDegrees = clip.rotationDegrees,
            scaleFactor = clip.scaleFactor,
            showGuideBox = isTransformModeActive,
            positionX = clip.positionX,
            positionY = clip.positionY
        )
        if (::mosaicEditor.isInitialized) mosaicEditor.refresh(false)
    }

    private fun rebuildPlayerPlaylist(targetTimelineMs: Long, autoPlay: Boolean) {
        rebuildPlayerPlaylistInternal(targetTimelineMs, autoPlay, forceResetEffects = false, saveDraft = true)
    }

    private fun rebuildPlayerPlaylistInternal(
        targetTimelineMs: Long,
        autoPlay: Boolean,
        forceResetEffects: Boolean,
        saveDraft: Boolean = true
    ) {
        if (clips.isEmpty()) return
        val needsEffects = clips.any { it.mosaics.isNotEmpty() }
        ensurePlayerEffectsMode(needsEffects, forceRecreate = needsEffects && forceResetEffects)

        val mediaItems = clips.map { clip ->
            MediaItem.Builder()
                .setMediaId(clip.id)
                .setUri(requireNotNull(clip.uri))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs)
                        .setEndPositionMs(clip.trimEndMs)
                        .build()
                )
                .build()
        }

        val totalMs = TimelineOperations.totalDurationMs(clips)
        val clampedTimelineMs = targetTimelineMs.coerceIn(0L, totalMs)
        val startPlacement = TimelineOperations.findPlacementAt(clips, clampedTimelineMs)
        val startIndex = startPlacement?.index ?: 0
        val startOffsetMs = if (startPlacement != null) {
            val offsetTimelineMs = (clampedTimelineMs - startPlacement.timelineStartMs).coerceAtLeast(0L)
            (offsetTimelineMs * startPlacement.clip.speed).roundToLong()
                .coerceIn(0L, startPlacement.clip.trimmedSourceDurationMs)
        } else {
            0L
        }

        mosaicPreview.update(clips, player.currentTimeline)
        // Atomically set media items with target window/position to avoid decoding clip 0
        // and immediately abort-seeking on every split/trim.
        player.setMediaItems(mediaItems, startIndex, startOffsetMs)
        player.prepare()
        applyClipSpeedToPlayer(startIndex)

        timelineView.setTimelineData(clips, selectedClipIndex, clampedTimelineMs)
        updateAspectContainerRatio()
        updateTimeLabel(clampedTimelineMs, totalMs)
        updateClipInfoUi()
        syncSpeedPanelToSelectedClip()
        syncTransformPanelToSelectedClip()
        updateUndoButtonState()
        updateMosaicPreview()
        if (::mosaicEditor.isInitialized) mosaicEditor.refresh()
        if (::musicCutPanel.isInitialized) musicCutPanel.onTimelineStateChanged()
        if (saveDraft) scheduleDraftSave(userEdit = false)

        if (autoPlay) {
            player.play()
        }
    }

    private fun seekPlayerToTimelineMs(timelineMs: Long, updateClipPlayback: Boolean = true) {
        val placement = TimelineOperations.findPlacementAt(clips, timelineMs) ?: return
        val offsetTimelineMs = (timelineMs - placement.timelineStartMs).coerceAtLeast(0L)
        val offsetInClipSourceMs = (offsetTimelineMs * placement.clip.speed).roundToLong()
            .coerceIn(0L, placement.clip.trimmedSourceDurationMs)

        // Media3 1.4.1 VideoSink drops video frames (audio-only black screen) when seeking
        // backward across clipped MediaItems with VideoEffects attached. Reset the effects
        // pipeline cleanly on non-scrub backward cross-clip jumps or restarts from STATE_ENDED.
        if (videoEffectsEnabled && !isScrubbing &&
            (placement.index < player.currentMediaItemIndex || player.playbackState == Player.STATE_ENDED)
        ) {
            rebuildPlayerPlaylistInternal(targetTimelineMs = timelineMs, autoPlay = false, forceResetEffects = true)
            return
        }

        player.seekTo(placement.index, offsetInClipSourceMs)
        if (updateClipPlayback) applyClipSpeedToPlayer(placement.index)
    }

    private fun applyClipSpeedToPlayer(clipIndex: Int) {
        if (clipIndex != player.currentMediaItemIndex) return
        val clip = clips.getOrNull(clipIndex) ?: return
        if (abs(player.playbackParameters.speed - clip.speed) > 0.01f) {
            player.playbackParameters = PlaybackParameters(clip.speed, 1.0f)
        }
        val targetVolume = if (clip.isMuted) 0f else 1f
        if (abs(player.volume - targetVolume) > 0.01f) {
            player.volume = targetVolume
        }
        applyClipTransformToPreview(clip)
    }

    /** Selection/delete retain the playhead; starting a transform reveals its actual clip. */
    private fun ensureSelectedClipForTransform() {
        if (selectedClipIndex !in clips.indices) return
        player.pause()
        if (player.currentMediaItemIndex != selectedClipIndex) {
            val target = TimelineOperations.placements(clips)[selectedClipIndex].timelineStartMs
            timelineView.setPlayheadPosition(target)
            seekPlayerToTimelineMs(target)
            updateTimeLabel(target, TimelineOperations.totalDurationMs(clips))
        }
        applyClipSpeedToPlayer(selectedClipIndex)
    }

    private fun syncPlayheadFromPlayer() {
        val idx = player.currentMediaItemIndex
        val placements = TimelineOperations.placements(clips)
        if (idx !in placements.indices) return
        val placement = placements[idx]
        val posInClipSource = player.currentPosition.coerceIn(0L, placement.clip.trimmedSourceDurationMs)
        val timelineOffset = (posInClipSource / placement.clip.speed).roundToLong()
        val globalTimelineMs = (placement.timelineStartMs + timelineOffset)
            .coerceIn(0L, TimelineOperations.totalDurationMs(clips))

        timelineView.setPlayheadPosition(globalTimelineMs)
        updateTimeLabel(globalTimelineMs, TimelineOperations.totalDurationMs(clips))
    }

    private fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
        } else {
            timelineView.followPlayhead()
            val total = TimelineOperations.totalDurationMs(clips)
            if (timelineView.getPlayheadPosition() >= total - 50L) {
                timelineView.setPlayheadPosition(0L)
                seekPlayerToTimelineMs(0L)
            }
            val playhead = timelineView.getPlayheadPosition()
            val currentPlacement = TimelineOperations.findPlacementAt(clips, playhead)
            if (currentPlacement != null) {
                if (player.currentMediaItemIndex != currentPlacement.index || player.playbackState == Player.STATE_IDLE) {
                    seekPlayerToTimelineMs(playhead)
                }
                applyClipSpeedToPlayer(currentPlacement.index)
            }
            player.play()
        }
        updatePlayPauseIcon()
    }

    private fun updatePlayPauseIcon() {
        playPauseButton.text = if (player.isPlaying) "⏸" else "▶"
    }

    private fun updateTimeLabel(currentMs: Long, totalMs: Long) {
        timeIndicatorText.text =
            "${TimelineOperations.formatDuration(currentMs, true)}/${TimelineOperations.formatDuration(totalMs, true)}"
        if (::mosaicEditor.isInitialized) mosaicEditor.refresh(false)
    }

    private fun updateClipInfoUi() {
        if (::mosaicEditor.isInitialized) mosaicEditor.refresh(false)
        val clip = clips.getOrNull(selectedClipIndex) ?: return
        val speedText = String.format("%.2fx", clip.speed).replace(".00x", ".0x")
        val orientText = if (clip.isPortrait) "세로" else "가로"
        val extra = buildString {
            append("클립 ${selectedClipIndex + 1}/${clips.size} · $orientText · ${TimelineOperations.formatDuration(clip.timelineDurationMs, true)} · $speedText")
            if (abs(clip.rotationDegrees) > 0.5f) append(" · ${clip.rotationDegrees.roundToInt()}°")
            if (abs(clip.scaleFactor - 1.0f) > 0.02f) append(" · ${(clip.scaleFactor * 100).roundToInt()}%")
            if (clip.isMirrored) append(" · 좌우반전")
            if (clip.isMuted) append(" · 음소거")
            if (abs(clip.positionX) > 0.005f || abs(clip.positionY) > 0.005f) append(" · 위치 조정")
        }
        clipInfoBadge.text = extra

        if (::speedActionIcon.isInitialized) {
            val speedActive = abs(clip.speed - 1.0f) > 0.01f
            speedActionIcon.setHighlighted(speedActive)
            speedActionLabel.text = if (speedActive) speedText else "배속"
            speedActionLabel.setTextColor(
                if (speedActive) EditorUi.accent else Color.parseColor("#D8E0F2")
            )
        }
        if (::transformActionIcon.isInitialized) {
            val moved = abs(clip.positionX) > 0.005f || abs(clip.positionY) > 0.005f
            val transformed = isTransformModeActive || moved || abs(clip.rotationDegrees) > 0.5f || abs(clip.scaleFactor - 1.0f) > 0.02f
            transformActionIcon.setHighlighted(transformed)
            transformActionLabel.text = if (abs(clip.rotationDegrees) > 0.5f) {
                "${clip.rotationDegrees.roundToInt()}°·${(clip.scaleFactor * 100).roundToInt()}%"
            } else if (abs(clip.scaleFactor - 1.0f) > 0.02f) {
                "크기 ${(clip.scaleFactor * 100).roundToInt()}%"
            } else {
                if (moved) "위치 조정" else "회전/크기"
            }
            transformActionLabel.setTextColor(
                if (transformed) EditorUi.accent else Color.parseColor("#D8E0F2")
            )
        }
        if (::mirrorActionIcon.isInitialized) {
            mirrorActionIcon.setHighlighted(clip.isMirrored)
            mirrorActionLabel.text = if (clip.isMirrored) "반전됨" else "좌우반전"
            mirrorActionLabel.setTextColor(
                if (clip.isMirrored) EditorUi.accent else Color.parseColor("#D8E0F2")
            )
        }
        if (::muteActionIcon.isInitialized) {
            muteActionIcon.iconType = if (clip.isMuted) {
                EditorToolIconView.IconType.MUTE_ON
            } else {
                EditorToolIconView.IconType.MUTE_OFF
            }
            muteActionIcon.setHighlighted(clip.isMuted)
            muteActionLabel.text = if (clip.isMuted) "음소거됨" else "음소거"
            muteActionLabel.setTextColor(
                if (clip.isMuted) EditorUi.accent else Color.parseColor("#D8E0F2")
            )
        }
        if (::musicActionIcon.isInitialized && ::musicCutPanel.isInitialized) {
            val musicOpen = musicCutPanel.isOpen
            musicActionIcon.setHighlighted(musicOpen)
            musicActionLabel.setTextColor(
                if (musicOpen) EditorUi.accent else Color.parseColor("#D8E0F2")
            )
        }
        updateEditorChromeForPanels()
    }

    private fun updateMosaicPreview(render: Boolean = false) {
        if (!::player.isInitialized) return
        mosaicPreview.update(clips, player.currentTimeline)
        if (render && clips.isNotEmpty()) {
            player.pause()
            val index = player.currentMediaItemIndex
            val position = player.currentPosition
            // Seeking to the same millisecond is a Media3 no-op. Flush the paused frame,
            // then restore its exact position so changed regions are decoded again.
            player.seekTo(index, if (position > 0) position - 1 else 1)
            player.seekTo(index, position)
        }
    }

    override val mosaicClips: List<VideoClip> get() = clips
    override val mosaicSelectedClip: Int get() = selectedClipIndex
    override val mosaicTimeMs: Long get() = timelineView.getPlayheadPosition()
    override fun mosaicCheckpoint() { player.pause(); pushUndoSnapshot() }
    override fun mosaicEnter() {
        if (::musicCutPanel.isInitialized) musicCutPanel.close()
        speedPanel.visibility = View.GONE
        setTransformMode(false)
        ensureSelectedClipForTransform()
    }
    override fun mosaicSelect(index: Int) { timelineView.selectClip(index) }
    override fun mosaicSeek(timeMs: Long) {
        player.pause(); timelineView.setPlayheadPosition(timeMs); seekPlayerToTimelineMs(timeMs)
        updateTimeLabel(timeMs, TimelineOperations.totalDurationMs(clips))
    }
    override fun mosaicCommit(clips: List<VideoClip>, render: Boolean) {
        this.clips = clips
        val needsEffects = clips.any { it.mosaics.isNotEmpty() }
        if (needsEffects != videoEffectsEnabled) {
            draftOverwriteProtected = false
            rebuildPlayerPlaylistInternal(
                targetTimelineMs = timelineView.getPlayheadPosition(),
                autoPlay = false,
                forceResetEffects = false,
                saveDraft = true
            )
            return
        }
        updateMosaicPreview(render)
        timelineView.setTimelineData(clips, selectedClipIndex, timelineView.getPlayheadPosition())
        updateClipInfoUi()
        scheduleDraftSave()
    }
    override fun mosaicSourceToView(clip: VideoClip): Matrix {
        val fit = minOf(playerView.width.toFloat() / clip.width, playerView.height.toFloat() / clip.height)
        return Matrix().apply {
            setScale(clip.width * fit, clip.height * fit)
            postTranslate((playerView.width - clip.width * fit) / 2f, (playerView.height - clip.height * fit) / 2f)
            postConcat(playerView.matrix)
            postTranslate((aspectContainer.left + playerView.left).toFloat(), (aspectContainer.top + playerView.top).toFloat())
        }
    }

    private fun showExportDialog() {
        player.pause()
        saveCurrentDraft(sync = true)
        EditorExportDialogs.showExportOptionsDialog(this, clips, aspectRatioOption)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveCurrentDraft(sync = true)
    }

    override fun onResume() {
        super.onResume()
        mainHandler.post(progressTicker)
        EditorExportDialogs.attachExportUi(this)
    }

    override fun onPause() {
        super.onPause()
        EditorExportDialogs.detachExportUi(this)
        saveCurrentDraft(sync = true)
        mainHandler.removeCallbacks(progressTicker)
        if (::player.isInitialized) {
            player.pause()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::musicCutPanel.isInitialized) musicCutPanel.close()
        EditorExportDialogs.detachExportUi(this)
        mainHandler.removeCallbacks(debouncedDraftSave)
        mainHandler.removeCallbacks(progressTicker)
        if (::player.isInitialized) {
            player.release()
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
