package com.quickvideo.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper

/**
 * Application-scoped export coordinator so switching apps or Activity recreation
 * never crashes completion dialogs or loses an in-progress / completed export result.
 */
object VideoExportManager {
    sealed class State {
        data object Idle : State()
        data class Running(val percent: Int) : State()
        data class Completed(val savedUri: Uri, val fileName: String) : State()
        data class Failed(val message: String) : State()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<(State) -> Unit>()
    private var cancelAction: (() -> Unit)? = null

    @Volatile
    var state: State = State.Idle
        private set

    fun addListener(listener: (State) -> Unit) {
        listeners.add(listener)
        listener(state)
    }

    fun removeListener(listener: (State) -> Unit) {
        listeners.remove(listener)
    }

    fun isRunning(): Boolean = state is State.Running

    fun start(
        context: Context,
        clips: List<VideoClip>,
        resolution: ExportResolution,
        fps: ExportFps,
        aspectRatio: AspectRatioOption
    ) {
        if (state is State.Running) return
        val appContext = context.applicationContext
        updateState(State.Running(0))
        cancelAction = VideoExporter.exportProject(
            context = appContext,
            clips = clips,
            resolution = resolution,
            fps = fps,
            aspectRatio = aspectRatio,
            callback = object : VideoExporter.Callback {
                override fun onProgress(percent: Int) {
                    if (state is State.Running) {
                        updateState(State.Running(percent))
                    }
                }

                override fun onSuccess(savedUri: Uri, fileName: String) {
                    cancelAction = null
                    updateState(State.Completed(savedUri, fileName))
                }

                override fun onError(message: String) {
                    cancelAction = null
                    updateState(State.Failed(message))
                }
            }
        )
    }

    fun cancel() {
        val action = cancelAction
        cancelAction = null
        action?.invoke()
        updateState(State.Idle)
    }

    fun consumeTerminalState(): State? {
        val current = state
        return if (current is State.Completed || current is State.Failed) {
            updateState(State.Idle)
            current
        } else {
            null
        }
    }

    private fun updateState(newState: State) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            state = newState
            listeners.toList().forEach { it(newState) }
        } else {
            mainHandler.post {
                state = newState
                listeners.toList().forEach { it(newState) }
            }
        }
    }
}
