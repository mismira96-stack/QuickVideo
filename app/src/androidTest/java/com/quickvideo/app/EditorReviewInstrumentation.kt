package com.quickvideo.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** On-device gesture/coordinate regression tests. No production-only test screen is added. */
class EditorReviewInstrumentation : Instrumentation() {
    private var exportSource: String? = null
    private var previewOnly = false
    private var mosaicOnly = false
    private var mosaicPreviewOnly = false
    private var mosaicExportOnly = false
    private var guiReview = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        exportSource = arguments?.getString("sourceUri")
        previewOnly = arguments?.getString("preview") == "true"
        mosaicOnly = arguments?.getString("mosaic") != null
        mosaicPreviewOnly = arguments?.getString("mosaic") == "preview"
        mosaicExportOnly = arguments?.getString("mosaic") == "export"
        guiReview = arguments?.getString("guiReview") == "true"
        if (arguments?.getString("fixture") == "true") {
            val fixture = File(targetContext.filesDir, "instrumentation-fixture.mp4")
            context.assets.open("quickcut-review-source.mp4").use { input ->
                fixture.outputStream().use { output -> input.copyTo(output) }
            }
            exportSource = Uri.fromFile(fixture).toString()
        }
        start()
    }

    override fun onStart() {
        if (guiReview) { GuiReview(this).run(); return }
        if (mosaicOnly) { MosaicReview(this, mosaicPreviewOnly, mosaicExportOnly).run(); return }
        val results = Bundle()
        try {
            if (previewOnly) {
                val editor = startActivitySync(Intent(targetContext, EditorActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putStringArrayListExtra(EditorActivity.EXTRA_VIDEO_URI_STRINGS, arrayListOf(checkNotNull(exportSource)))) as EditorActivity
                // A bounded fixture-only window for real touch/screenshot QA; never opens user media.
                SystemClock.sleep(60_000L)
                runOnMainSync {
                    @Suppress("UNCHECKED_CAST")
                    val clips = EditorActivity::class.java.getDeclaredField("clips").apply { isAccessible = true }.get(editor) as List<VideoClip>
                    results.putString("previewTouch", clips.joinToString { "scale=${it.scaleFactor} x=${it.positionX} y=${it.positionY}" })
                }
                finish(Activity.RESULT_OK, results)
                return
            }
            runOnMainSync { testGestures() }
            results.putString("gestures", "PASS: pan, single undo boundary, corner rotation, pinch transition, double-tap reset")
            val activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            waitForIdleSync()
            val exported = exportSource?.let {
                verifyOutputCleanup(Uri.parse(it), results)
                verifySelectionUndo(Uri.parse(it))
                results.putString("selectionUndo", "PASS: split/delete/undo; off-playhead selection preserves visible transform; transform/mirror reveals selected clip")
                val basic = verifyExport(Uri.parse(it), results)
                verifyExport(Uri.parse(it), results, rotation = 90f, durationMs = 3_000L)
                verifyExport(Uri.parse(it), results, rotation = 30f, mirrored = true, durationMs = 3_000L)
                basic
            }
            runOnMainSync {
                val icon = targetContext.packageManager.getApplicationIcon(targetContext.packageName)
                val iconBitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
                icon.setBounds(0, 0, 432, 432)
                icon.draw(Canvas(iconBitmap))
                File(targetContext.cacheDir, "launcher-icon.png").outputStream().use { iconBitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                iconBitmap.recycle()
                // Actual completion dialog, rendered with a clearly marked UI fixture, not a claimed export.
                val dialog = EditorExportDialogs.showExportCompleteDialog(activity,
                    exported?.first ?: Uri.parse("content://media/external/video/media/0"), exported?.second ?: "UI-layout-test.mp4")
                val view = dialog.window!!.decorView
                view.measure(android.view.View.MeasureSpec.makeMeasureSpec((targetContext.resources.displayMetrics.widthPixels - 96), android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(targetContext.resources.displayMetrics.heightPixels, android.view.View.MeasureSpec.AT_MOST))
                view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                File(targetContext.cacheDir, "completion-layout.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                dialog.dismiss()
            }
            results.putString("completion", if (exported != null) "PASS: actual successful-export dialog rendered" else "PASS: actual dialog rendered with UI fixture; not an export result")
            finish(Activity.RESULT_OK, results)
        } catch (error: Throwable) {
            results.putString("failure", error.stackTraceToString())
            finish(Activity.RESULT_CANCELED, results)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun verifyOutputCleanup(source: Uri, results: Bundle) {
        fun sourceHash(): String = targetContext.contentResolver.openInputStream(source)!!.use {
            java.security.MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { byte -> "%02x".format(byte) }
        }
        val originalHash = sourceHash()
        fun tempFiles() = targetContext.cacheDir.listFiles().orEmpty()
            .filter { it.name.startsWith("quickvideo_export_") }.map { it.name }.toSet()
        val beforeFiles = tempFiles()
        runOnMainSync {
            val cancel = VideoExporter.exportProject(targetContext,
                listOf(VideoClip(uri = source, title = "cancel fixture", sourceDurationMs = 12_000L, width = 540, height = 960)),
                ExportResolution.ORIGINAL, ExportFps.FPS_30, AspectRatioOption.AUTO,
                object : VideoExporter.Callback {
                    override fun onProgress(percent: Int) {}
                    override fun onSuccess(savedUri: Uri, fileName: String) { error("Cancelled export succeeded unexpectedly") }
                    override fun onError(message: String) { error("Cancelled export delivered an error callback") }
                })
            cancel()
        }
        waitForIdleSync()
        check(tempFiles() == beforeFiles) { "Cancellation leaked a temporary output" }

        val collection = android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun outputIds(): Set<Long> {
            val ids = mutableSetOf<Long>()
            targetContext.contentResolver.query(collection, arrayOf("_id"), "_display_name LIKE ?", arrayOf("QuickVideo_%"), null)!!.use {
                while (it.moveToNext()) ids.add(it.getLong(0))
            }
            return ids
        }
        val beforeIds = outputIds()
        val missing = File(targetContext.cacheDir, "missing-${java.util.UUID.randomUUID()}.mp4")
        val save = VideoExporter::class.java.getDeclaredMethod("saveToMediaStore", android.content.Context::class.java, File::class.java).apply { isAccessible = true }
        check(save.invoke(VideoExporter, targetContext, missing) == null)
        check(outputIds() == beforeIds) { "Failed gallery copy leaked a pending MediaStore row" }
        check(sourceHash() == originalHash) { "Original input changed during output cleanup" }
        results.putString("cleanup", "PASS: cancel removes temporary output; failed copy removes new MediaStore URI; fixture SHA-256 unchanged")
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun verifySelectionUndo(source: Uri) {
        val editor = startActivitySync(Intent(targetContext, EditorActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putStringArrayListExtra(EditorActivity.EXTRA_VIDEO_URI_STRINGS, arrayListOf(source.toString()))) as EditorActivity
        fun field(name: String): Any? = EditorActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(editor)
        @Suppress("UNCHECKED_CAST") fun clips() = field("clips") as List<VideoClip>
        fun call(name: String) { EditorActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(editor) }
        val deadline = SystemClock.uptimeMillis() + 20_000L
        var ready = false
        while (!ready && SystemClock.uptimeMillis() < deadline) {
            runOnMainSync { ready = clips().isNotEmpty() }
            if (!ready) SystemClock.sleep(100)
        }
        check(ready) { "Fixture not loaded" }
        runOnMainSync {
            val overlay = field("transformOverlayView") as VlloTransformOverlayView
            overlay.onTransformChanged!!.invoke(0f, 1.6f, 0f, -0.15f)
            val timeline = field("timelineView") as VlloTimelineView
            timeline.setPlayheadPosition(4_000L)
            call("performSplitAtPlayhead")
        }
        waitForIdleSync()
        runOnMainSync {
            val timeline = field("timelineView") as VlloTimelineView
            val splitIds = clips().map { it.id }
            check(splitIds.size == 2)
            timeline.selectClip(0)
            check(field("selectedClipIndex") == 0)
            call("performDeleteSelectedClip")
            check(clips().single().id == splitIds[1]) { "Deleted a clip different from the highlighted selection" }
            call("performUndo")
            check(clips().map { it.id } == splitIds)
            check(field("selectedClipIndex") == 0 && timeline.selectedClipIndex == 0)
            check(timeline.getPlayheadPosition() == 4_000L)
            check(clips().all { abs(it.positionY + 0.15f) < 0.001f })
            timeline.showTimelineEdge(false)
            check(timeline.getPlayheadPosition() == 4_000L)
            timeline.showTimelineEdge(true)
            check(timeline.getPlayheadPosition() == 4_000L)
        }
        waitForIdleSync()
        runOnMainSync {
            val current = clips()
            EditorActivity::class.java.getDeclaredField("clips").apply { isAccessible = true }
                .set(editor, TimelineOperations.resetClipTransform(current, 1))
            EditorActivity::class.java.getDeclaredMethod("rebuildPlayerPlaylist", java.lang.Long.TYPE, java.lang.Boolean.TYPE)
                .apply { isAccessible = true }.invoke(editor, 6_000L, false)
        }
        waitForIdleSync()
        runOnMainSync {
            val timeline = field("timelineView") as VlloTimelineView
            val player = field("player") as androidx.media3.exoplayer.ExoPlayer
            val preview = field("playerView") as android.view.View
            check(player.currentMediaItemIndex == 1)
            timeline.selectClip(0)
            check(player.currentMediaItemIndex == 1 && timeline.getPlayheadPosition() == 6_000L)
            check(preview.scaleX == 1f && preview.translationY == 0f) { "Selection put clip 1's transform on clip 2's frame" }
            call("toggleTransformPanel")
            check(player.currentMediaItemIndex == 0 && timeline.getPlayheadPosition() == 0L)
            check(abs(preview.scaleX - 1.6f) < 0.001f)
            timeline.selectClip(1)
            check(player.currentMediaItemIndex == 0)
            call("performToggleMirror")
            check(player.currentMediaItemIndex == 1 && timeline.getPlayheadPosition() == 4_000L)
            check(preview.scaleX == -1f && preview.translationY == 0f)
            editor.finish()
        }
        waitForIdleSync()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun verifyExport(source: Uri, results: Bundle, rotation: Float = 0f, mirrored: Boolean = false, durationMs: Long = 12_000L): Pair<Uri, String> {
        val done = CountDownLatch(1)
        var saved: Pair<Uri, String>? = null
        var failure: String? = null
        val clip = VideoClip(uri = source, title = "QA fixture", sourceDurationMs = 12_000L,
            width = 540, height = 960, scaleFactor = 1.6f, positionY = -0.15f,
            trimEndMs = durationMs, rotationDegrees = rotation, isMirrored = mirrored)
        var cancel: (() -> Unit)? = null
        runOnMainSync {
            cancel = VideoExporter.exportProject(targetContext, listOf(clip), ExportResolution.ORIGINAL,
                ExportFps.FPS_30, AspectRatioOption.AUTO, object : VideoExporter.Callback {
                    override fun onProgress(percent: Int) {}
                    override fun onSuccess(savedUri: Uri, fileName: String) { saved = savedUri to fileName; done.countDown() }
                    override fun onError(message: String) { failure = message; done.countDown() }
                })
        }
        if (!done.await(120, TimeUnit.SECONDS)) {
            runOnMainSync { cancel?.invoke() }
            error("Export timed out")
        }
        check(failure == null) { failure ?: "Unknown export error" }
        val output = checkNotNull(saved)
        fun frame(uri: Uri): Bitmap = android.media.MediaMetadataRetriever().let { retriever ->
            try {
                retriever.setDataSource(targetContext, uri)
                checkNotNull(retriever.getFrameAtTime(1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST))
            } finally { retriever.release() }
        }
        val input = frame(source)
        val actual = frame(output.first)
        check(actual.width == 540 && actual.height == 960)
        val expected = Bitmap.createBitmap(540, 960, Bitmap.Config.ARGB_8888)
        Canvas(expected).apply {
            drawColor(android.graphics.Color.BLACK)
            val transform = android.graphics.Matrix().apply {
                setScale(if (mirrored) -1.6f else 1.6f, 1.6f, 270f, 480f)
                postRotate(rotation, 270f, 480f)
                postTranslate(0f, -0.15f * 960f)
            }
            drawBitmap(input, transform, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        var error = 0L
        var count = 0
        for (y in 16 until 944 step 8) for (x in 16 until 524 step 8) {
            val a = actual.getPixel(x, y)
            val e = expected.getPixel(x, y)
            for (shift in intArrayOf(0, 8, 16)) {
                error += abs(((a shr shift) and 255) - ((e shr shift) and 255))
                count++
            }
        }
        val meanError = error.toDouble() / count
        val suffix = if (rotation == 0f && !mirrored) "" else "_${rotation.toInt()}_${if (mirrored) "mirror" else "rotate"}"
        results.putString("exportFrameMeanRgbError$suffix", meanError.toString())
        input.recycle(); actual.recycle(); expected.recycle()
        check(meanError < 25.0) { "Saved frame differs from preview geometry: mean RGB error $meanError" }
        results.putString("export$suffix", "PASS: 540x960, 1.6x zoom, -15% upward pan, rotation=$rotation mirror=$mirrored; $output")
        return output
    }

    private fun testGestures() {
        val overlay = VlloTransformOverlayView(targetContext)
        overlay.layout(0, 0, 1000, 1600)
        overlay.setOutputFrame(100f, 100f, 800f, 1400f)
        overlay.updateTransformState(0f, 2f, false)
        var starts = 0
        var changes = floatArrayOf(0f, 2f, 0f, 0f)
        overlay.onGestureStart = { starts++ }
        overlay.onTransformChanged = { r, s, x, y -> changes = floatArrayOf(r, s, x, y) }
        var resets = 0
        overlay.onDoubleTapReset = { resets++ }
        fun event(action: Int, x: Float, y: Float) {
            val time = SystemClock.uptimeMillis()
            MotionEvent.obtain(time, time, action, x, y, 0).also { overlay.onTouchEvent(it); it.recycle() }
        }
        overlay.updateTransformState(0f, 1f, false)
        event(MotionEvent.ACTION_DOWN, 500f, 800f)
        event(MotionEvent.ACTION_MOVE, 500f, 520f)
        event(MotionEvent.ACTION_UP, 500f, 520f)
        check(starts == 0) { "Default 1x swipe must not move the image or create Undo" }
        overlay.updateTransformState(0f, 2f, false)
        event(MotionEvent.ACTION_DOWN, 500f, 800f)
        event(MotionEvent.ACTION_MOVE, 500f, 520f)
        event(MotionEvent.ACTION_MOVE, 500f, 380f)
        event(MotionEvent.ACTION_UP, 500f, 380f)
        check(starts == 1)
        check(abs(changes[3] + 0.3f) < 0.001f)
        check(changes[0] == 0f && changes[1] == 2f)

        overlay.updateTransformState(0f, 1f, true)
        event(MotionEvent.ACTION_DOWN, 500f, 800f)
        event(MotionEvent.ACTION_MOVE, 500f, 660f)
        event(MotionEvent.ACTION_UP, 500f, 660f)
        check(abs(changes[3] + 0.1f) < 0.001f) { "Transform mode must still permit a 1x pan" }

        // Real corner hit testing rotates/scales instead of panning.
        overlay.updateTransformState(0f, 1f, true)
        event(MotionEvent.ACTION_DOWN, 100f, 100f)
        event(MotionEvent.ACTION_MOVE, 200f, 100f)
        event(MotionEvent.ACTION_UP, 200f, 100f)
        check(changes[0] != 0f && changes[1] != 1f)
        check(changes[2] == 0f && changes[3] == 0f)

        overlay.updateTransformState(0f, 1f, false)
        fun multi(action: Int, x0: Float, y0: Float, x1: Float, y1: Float) {
            val properties = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coords = arrayOf(
                MotionEvent.PointerCoords().apply { x = x0; y = y0; pressure = 1f; size = 1f },
                MotionEvent.PointerCoords().apply { x = x1; y = y1; pressure = 1f; size = 1f })
            val time = SystemClock.uptimeMillis()
            MotionEvent.obtain(time, time, action, 2, properties, coords, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0).also { overlay.onTouchEvent(it); it.recycle() }
        }
        event(MotionEvent.ACTION_DOWN, 400f, 700f)
        multi(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 400f, 700f, 600f, 900f)
        multi(MotionEvent.ACTION_MOVE, 300f, 600f, 700f, 1000f)
        // State propagation is synchronous in EditorActivity as well.
        overlay.updateTransformState(changes[0], changes[1], false, changes[2], changes[3])
        multi(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 300f, 600f, 700f, 1000f)
        event(MotionEvent.ACTION_MOVE, 300f, 460f)
        event(MotionEvent.ACTION_UP, 300f, 460f)
        check(abs(changes[1] - 2f) < 0.001f)
        check(abs(changes[3] + 0.1f) < 0.001f)

        overlay.updateTransformState(0f, 1f, true)
        event(MotionEvent.ACTION_DOWN, 500f, 800f)
        event(MotionEvent.ACTION_UP, 500f, 800f)
        event(MotionEvent.ACTION_DOWN, 500f, 800f)
        event(MotionEvent.ACTION_UP, 500f, 800f)
        check(resets == 1)
    }
}
