package com.quickvideo.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

data class EditorDraft(
    val savedAtMs: Long,
    val aspectRatio: AspectRatioOption,
    val selectedClipIndex: Int,
    val playheadMs: Long,
    val clips: List<VideoClip>,
    val selectedClipId: String? = clips.getOrNull(selectedClipIndex)?.id
) {
    val totalDurationMs: Long
        get() = TimelineOperations.totalDurationMs(clips)

    val distortionCount: Int
        get() = clips.sumOf { it.mosaics.size }
}

data class DraftResolution(
    val accessibleDraft: EditorDraft?,
    val missingCount: Int,
    val totalCount: Int
) {
    val hasMissing: Boolean get() = missingCount > 0
}

/**
 * Atomic JSON persistence for the latest edited project draft.
 * - Original videos are never modified; only lightweight timeline metadata is saved in filesDir.
 * - Uses a single serialized IO thread for background auto-saves and synchronous flush for lifecycle boundaries.
 * - Never deletes or overwrites the saved draft automatically when source clips are temporarily unreadable.
 */
object EditorDraftStore {
    private const val DRAFT_FILE_NAME = "quickcut_last_draft.json"
    private const val DRAFT_TMP_NAME = "quickcut_last_draft.json.tmp"
    private const val SCHEMA_VERSION = 2

    private val ioLock = Any()
    private val writeGeneration = AtomicLong(0L)
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "QuickCutDraftIO").apply { isDaemon = true }
    }

    private fun draftFile(context: Context) = File(context.applicationContext.filesDir, DRAFT_FILE_NAME)
    private fun tmpFile(context: Context) = File(context.applicationContext.filesDir, DRAFT_TMP_NAME)

    /** Pure check for monotonic write ordering: rejects stale tasks superseded by newer save/clear. */
    internal fun shouldCommitGeneration(taskGen: Long, currentGen: Long): Boolean = taskGen == currentGen

    /** Persist Photo Picker read permissions across app restarts whenever the URI provider supports it. */
    fun persistReadPermissions(context: Context, uris: List<Uri>) {
        val resolver = context.applicationContext.contentResolver
        uris.forEach { uri ->
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    fun saveAsync(context: Context, draft: EditorDraft) {
        if (draft.clips.isEmpty()) return
        val appContext = context.applicationContext
        val gen = writeGeneration.incrementAndGet()
        ioExecutor.execute { saveWithGeneration(appContext, draft, gen) }
    }

    fun save(context: Context, draft: EditorDraft): Boolean {
        if (draft.clips.isEmpty()) return false
        val appContext = context.applicationContext
        val gen = writeGeneration.incrementAndGet()
        return saveWithGeneration(appContext, draft, gen)
    }

    private fun saveWithGeneration(appContext: Context, draft: EditorDraft, gen: Long): Boolean {
        return synchronized(ioLock) {
            if (!shouldCommitGeneration(gen, writeGeneration.get())) return@synchronized false
            runCatching {
                val json = serialize(draft)
                val tmp = tmpFile(appContext)
                val target = draftFile(appContext)
                tmp.writeText(json, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(json, Charsets.UTF_8)
                    tmp.delete()
                }
                true
            }.getOrDefault(false)
        }
    }

    fun load(context: Context): EditorDraft? {
        val appContext = context.applicationContext
        return synchronized(ioLock) {
            val file = draftFile(appContext)
            if (!file.exists()) return@synchronized null
            runCatching {
                deserialize(file.readText(Charsets.UTF_8))
            }.getOrNull()
        }
    }

    fun clear(context: Context) {
        val appContext = context.applicationContext
        val gen = writeGeneration.incrementAndGet()
        synchronized(ioLock) {
            if (!shouldCommitGeneration(gen, writeGeneration.get())) return@synchronized
            runCatching { draftFile(appContext).delete() }
            runCatching { tmpFile(appContext).delete() }
        }
    }

    fun resolveAccessibleClips(context: Context, draft: EditorDraft): DraftResolution {
        val resolver = context.applicationContext.contentResolver
        return resolveAccessible(draft) { clip ->
            val uri = clip.uri ?: return@resolveAccessible false
            isUriReadable(resolver, uri)
        }
    }

    /**
     * Pure helper that filters unreadable clips while preserving exact clip-ID selection
     * and clip-local playhead offset on surviving clips.
     */
    internal fun resolveAccessible(
        draft: EditorDraft,
        isReadable: (VideoClip) -> Boolean
    ): DraftResolution {
        val total = draft.clips.size
        if (total == 0) return DraftResolution(null, 0, 0)

        val originalPlacements = TimelineOperations.placements(draft.clips)
        val originalPlayheadPlacement = TimelineOperations.findPlacementAt(draft.clips, draft.playheadMs)
        val playheadClipId = originalPlayheadPlacement?.clip?.id
        val playheadOffsetInClipMs = if (originalPlayheadPlacement != null) {
            (draft.playheadMs - originalPlayheadPlacement.timelineStartMs)
                .coerceIn(0L, originalPlayheadPlacement.clip.timelineDurationMs)
        } else {
            0L
        }
        val targetSelectedId = draft.selectedClipId ?: draft.clips.getOrNull(draft.selectedClipIndex)?.id

        val accessible = draft.clips.filter(isReadable)
        val missingCount = total - accessible.size
        if (accessible.isEmpty()) {
            return DraftResolution(null, missingCount, total)
        }

        val newPlacements = TimelineOperations.placements(accessible)
        val remappedSelectedIndex = accessible.indexOfFirst { it.id == targetSelectedId }
            .takeIf { it >= 0 }
            ?: draft.selectedClipIndex.coerceIn(0, accessible.lastIndex)

        val remappedPlayheadMs = if (playheadClipId != null) {
            val survivingPlacement = newPlacements.firstOrNull { it.clip.id == playheadClipId }
            if (survivingPlacement != null) {
                (survivingPlacement.timelineStartMs + playheadOffsetInClipMs)
                    .coerceIn(survivingPlacement.timelineStartMs, survivingPlacement.timelineEndMs)
            } else {
                // If the clip under the playhead was missing, jump to the start of the remapped selected clip
                newPlacements.getOrNull(remappedSelectedIndex)?.timelineStartMs ?: 0L
            }
        } else {
            draft.playheadMs.coerceIn(0L, TimelineOperations.totalDurationMs(accessible))
        }

        val remapped = draft.copy(
            clips = accessible,
            selectedClipIndex = remappedSelectedIndex,
            selectedClipId = accessible[remappedSelectedIndex].id,
            playheadMs = remappedPlayheadMs
        )
        return DraftResolution(remapped, missingCount, total)
    }

    private fun isUriReadable(resolver: android.content.ContentResolver, uri: Uri): Boolean {
        if (uri.scheme == "file") {
            val path = uri.path ?: return false
            return File(path).canRead()
        }
        return runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    internal fun serialize(draft: EditorDraft, uriToString: (Uri?) -> String? = { it?.toString() }): String {
        val root = JSONObject().apply {
            put("version", SCHEMA_VERSION)
            put("savedAtMs", draft.savedAtMs)
            put("aspectRatio", draft.aspectRatio.name)
            put("selectedClipIndex", draft.selectedClipIndex)
            draft.selectedClipId?.let { put("selectedClipId", it) }
            put("playheadMs", draft.playheadMs)
            val clipsArray = JSONArray()
            draft.clips.forEach { clip ->
                val uriStr = uriToString(clip.uri) ?: return@forEach
                val clipObj = JSONObject().apply {
                    put("id", clip.id)
                    put("uri", uriStr)
                    put("title", clip.title)
                    put("sourceDurationMs", clip.sourceDurationMs)
                    put("width", clip.width)
                    put("height", clip.height)
                    put("trimStartMs", clip.trimStartMs)
                    put("trimEndMs", clip.trimEndMs)
                    put("speed", clip.speed.toDouble())
                    put("rotationDegrees", clip.rotationDegrees.toDouble())
                    put("scaleFactor", clip.scaleFactor.toDouble())
                    put("positionX", clip.positionX.toDouble())
                    put("positionY", clip.positionY.toDouble())
                    put("isMirrored", clip.isMirrored)
                    put("isMuted", clip.isMuted)
                    val mosaicsArray = JSONArray()
                    clip.mosaics.forEach { m ->
                        mosaicsArray.put(JSONObject().apply {
                            put("id", m.id)
                            put("startMs", m.startMs)
                            put("endMs", m.endMs)
                            put("left", m.left.toDouble())
                            put("top", m.top.toDouble())
                            put("right", m.right.toDouble())
                            put("bottom", m.bottom.toDouble())
                            put("type", m.type.name)
                            put("strength", m.strength.toDouble())
                        })
                    }
                    put("mosaics", mosaicsArray)
                }
                clipsArray.put(clipObj)
            }
            put("clips", clipsArray)
        }
        return root.toString()
    }

    internal fun deserialize(raw: String, uriParser: (String) -> Uri? = { Uri.parse(it) }): EditorDraft? {
        if (raw.isBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            val clipsArray = root.optJSONArray("clips") ?: return null
            val clips = mutableListOf<VideoClip>()
            for (i in 0 until clipsArray.length()) {
                val obj = clipsArray.optJSONObject(i) ?: continue
                val uriStr = obj.optString("uri", "")
                if (uriStr.isBlank()) continue
                val sourceDurationMs = obj.optLong("sourceDurationMs", 0L).coerceAtLeast(100L)
                val trimStartMs = obj.optLong("trimStartMs", 0L).coerceIn(0L, sourceDurationMs)
                val trimEndMs = obj.optLong("trimEndMs", sourceDurationMs)
                    .coerceIn((trimStartMs + 100L).coerceAtMost(sourceDurationMs), sourceDurationMs)
                val speed = obj.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 2.0f)
                val mosaics = mutableListOf<MosaicRegion>()
                val mArr = obj.optJSONArray("mosaics")
                if (mArr != null) {
                    for (j in 0 until mArr.length()) {
                        val mObj = mArr.optJSONObject(j) ?: continue
                        val startMs = mObj.optLong("startMs", 0L).coerceAtLeast(0L)
                        val endMs = mObj.optLong("endMs", 0L)
                        if (endMs <= startMs) continue
                        val left = mObj.optDouble("left", 0.32).toFloat().coerceIn(0f, 0.96f)
                        val top = mObj.optDouble("top", 0.35).toFloat().coerceIn(0f, 0.96f)
                        val right = mObj.optDouble("right", 0.68).toFloat().coerceIn(left + 0.04f, 1f)
                        val bottom = mObj.optDouble("bottom", 0.65).toFloat().coerceIn(top + 0.04f, 1f)
                        val typeName = mObj.optString("type", DistortionType.BLUR.name)
                        val type = runCatching { DistortionType.valueOf(typeName) }.getOrDefault(DistortionType.BLUR)
                        val strength = mObj.optDouble("strength", 0.5).toFloat().coerceIn(0.01f, 1f)
                        mosaics.add(
                            MosaicRegion(
                                id = mObj.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                                startMs = startMs,
                                endMs = endMs,
                                left = left,
                                top = top,
                                right = right,
                                bottom = bottom,
                                type = type,
                                strength = strength
                            )
                        )
                    }
                }
                clips.add(
                    VideoClip(
                        id = obj.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                        uri = uriParser(uriStr),
                        title = obj.optString("title", "동영상"),
                        sourceDurationMs = sourceDurationMs,
                        width = obj.optInt("width", 1080).coerceAtLeast(16),
                        height = obj.optInt("height", 1920).coerceAtLeast(16),
                        trimStartMs = trimStartMs,
                        trimEndMs = trimEndMs,
                        speed = speed,
                        rotationDegrees = obj.optDouble("rotationDegrees", 0.0).toFloat(),
                        scaleFactor = obj.optDouble("scaleFactor", 1.0).toFloat()
                            .coerceIn(TimelineOperations.MIN_SCALE_FACTOR, TimelineOperations.MAX_SCALE_FACTOR),
                        positionX = obj.optDouble("positionX", 0.0).toFloat()
                            .coerceIn(TimelineOperations.MIN_POSITION, TimelineOperations.MAX_POSITION),
                        positionY = obj.optDouble("positionY", 0.0).toFloat()
                            .coerceIn(TimelineOperations.MIN_POSITION, TimelineOperations.MAX_POSITION),
                        isMirrored = obj.optBoolean("isMirrored", false),
                        isMuted = obj.optBoolean("isMuted", false),
                        mosaics = mosaics
                    )
                )
            }
            if (clips.isEmpty()) return null
            val aspectName = root.optString("aspectRatio", AspectRatioOption.AUTO.name)
            val aspect = runCatching { AspectRatioOption.valueOf(aspectName) }.getOrDefault(AspectRatioOption.AUTO)
            val savedId = root.optString("selectedClipId", "").ifBlank { null }
            val selectedIndex = if (savedId != null) {
                clips.indexOfFirst { it.id == savedId }.takeIf { it >= 0 }
                    ?: root.optInt("selectedClipIndex", 0).coerceIn(0, clips.lastIndex)
            } else {
                root.optInt("selectedClipIndex", 0).coerceIn(0, clips.lastIndex)
            }
            val playheadMs = root.optLong("playheadMs", 0L).coerceIn(0L, TimelineOperations.totalDurationMs(clips))
            EditorDraft(
                savedAtMs = root.optLong("savedAtMs", 0L),
                aspectRatio = aspect,
                selectedClipIndex = selectedIndex,
                playheadMs = playheadMs,
                clips = clips,
                selectedClipId = clips[selectedIndex].id
            )
        }.getOrNull()
    }
}
