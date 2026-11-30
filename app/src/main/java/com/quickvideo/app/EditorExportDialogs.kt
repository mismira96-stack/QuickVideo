package com.quickvideo.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Dedicated Export UI Dialog Manager:
 * - Resolution and frame rate selection
 * - Live progress modal with cancel support
 * - Export complete modal with instant share support
 */
object EditorExportDialogs {

    fun showExportOptionsDialog(
        activity: Activity,
        clips: List<VideoClip>,
        aspectRatioOption: AspectRatioOption
    ) {
        var chosenRes = ExportResolution.FHD_1080P
        var chosenFps = ExportFps.FPS_30

        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

        val surface = EditorUi.surface
        val foreground = EditorUi.text
        val secondaryText = EditorUi.secondary
        val accent = EditorUi.accent
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
            background = EditorUi.background(activity, surface, 18)
        }
        val scroll = ScrollView(activity).apply { addView(container) }
        val dialog = AlertDialog.Builder(activity).setView(scroll).create()

        fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(activity).apply {
                this.text = text
                setTextColor(color)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
                if (bold) typeface = Typeface.DEFAULT_BOLD
            }

        container.addView(label("동영상 저장", 18f, foreground, bold = true))
        val summary = label("", 12f, secondaryText).apply {
            setPadding(0, dp(16), 0, dp(10))
            accessibilityLiveRegion = TextView.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val duration = TimelineOperations.formatDuration(TimelineOperations.totalDurationMs(clips), true)
        val muteInfo = when {
            clips.all { it.isMuted } -> " · 전체 음소거"
            clips.any { it.isMuted } -> " · 일부 음소거"
            else -> ""
        }

        fun updateSummary() {
            val (width, height) = VideoExporter.computeOutputDimensions(clips.firstOrNull(), chosenRes, aspectRatioOption)
            val detail = "${width}×${height} · ${chosenFps.fps}fps · $duration$muteInfo"
            summary.text = if (chosenRes == ExportResolution.ORIGINAL) {
                "$detail\n저장본은 새로 인코딩돼요."
            } else {
                detail
            }
        }

        fun <T> addOptions(
            heading: String,
            options: List<T>,
            initial: T,
            titleFor: (T) -> String,
            select: (T) -> Unit
        ) {
            container.addView(label(heading, 13f, secondaryText, bold = true).apply {
                setPadding(0, dp(14), 0, dp(6))
            })
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val buttons = options.mapIndexed { index, option ->
                label(titleFor(option), 13f, foreground).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    maxLines = 1
                    isFocusable = true
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT,
                        if (option == ExportResolution.ORIGINAL) 1.6f else 1f).apply {
                        if (index > 0) marginStart = dp(6)
                    }
                    row.addView(this)
                }
            }

            fun showSelection(selected: T) {
                buttons.forEachIndexed { index, button ->
                    val active = options[index] == selected
                    button.isSelected = active
                    button.background = GradientDrawable().apply {
                        cornerRadius = dp(EditorUi.BUTTON_RADIUS_DP).toFloat()
                        setColor(if (active) EditorUi.selected else EditorUi.raised)
                        if (active) setStroke(dp(1), accent)
                    }
                }
            }

            buttons.forEachIndexed { index, button ->
                button.setOnClickListener {
                    val option = options[index]
                    select(option)
                    showSelection(option)
                    updateSummary()
                }
            }
            showSelection(initial)
            container.addView(row)
        }

        addOptions("해상도", ExportResolution.entries, chosenRes, {
            it.shortSidePx?.let { height -> "${height}p" } ?: "원본 해상도"
        }) { chosenRes = it }
        addOptions("프레임 레이트", ExportFps.entries, chosenFps, { "${it.fps}fps" }) { chosenFps = it }
        updateSummary()
        container.addView(summary)

        val actionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        actionRow.addView(label("취소", 14f, secondaryText).apply {
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(18), 0, dp(18), 0)
            setOnClickListener { dialog.dismiss() }
            EditorUi.button(this, activity)
        })
        actionRow.addView(label("저장", 14f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(24), 0, dp(24), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(EditorUi.BUTTON_RADIUS_DP).toFloat()
                setColor(accent)
            }
            setOnClickListener {
                dialog.dismiss()
                startExportProcess(activity, clips, chosenRes, chosenFps, aspectRatioOption)
            }
            EditorUi.button(this, activity, primary = true)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
        })
        container.addView(actionRow)

        EditorUi.show(dialog, activity)
    }

    private fun startExportProcess(
        activity: Activity,
        clips: List<VideoClip>,
        resolution: ExportResolution,
        fps: ExportFps,
        aspectRatioOption: AspectRatioOption
    ) {
        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(24), dp(20), dp(16))
            background = EditorUi.background(activity, EditorUi.surface, 18)
        }

        val title = TextView(activity).apply {
            text = "동영상 저장 중"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        }
        box.addView(title)
        box.addView(TextView(activity).apply {
            text = "완료될 때까지 앱을 열어 두세요."
            setTextColor(EditorUi.secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8), 0, 0)
        })

        val percentView = TextView(activity).apply {
            text = "0%"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14), 0, dp(10))
        }
        box.addView(percentView)

        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(EditorUi.accent)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(EditorUi.raised)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(4)
            ).apply {
                bottomMargin = dp(18)
            }
        }
        box.addView(bar)

        var cancelExport: (() -> Unit)? = null
        val progressDialog = AlertDialog.Builder(activity)
            .setView(box)
            .setCancelable(false)
            .create()

        val cancelBtn = TextView(activity).apply {
            text = "취소"
            setTextColor(EditorUi.secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                cancelExport?.invoke()
                progressDialog.dismiss()
                Toast.makeText(activity, "저장이 취소되었습니다.", Toast.LENGTH_SHORT).show()
            }
            EditorUi.button(this, activity)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        box.addView(cancelBtn)
        EditorUi.show(progressDialog, activity)

        cancelExport = VideoExporter.exportProject(
            context = activity,
            clips = clips,
            resolution = resolution,
            fps = fps,
            aspectRatio = aspectRatioOption,
            callback = object : VideoExporter.Callback {
                override fun onProgress(percent: Int) {
                    percentView.text = "${percent}%"
                    bar.progress = percent
                }

                override fun onSuccess(savedUri: Uri, fileName: String) {
                    progressDialog.dismiss()
                    showExportCompleteDialog(activity, savedUri, fileName)
                }

                override fun onError(message: String) {
                    progressDialog.dismiss()
                    Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    internal fun showExportCompleteDialog(activity: Activity, savedUri: Uri, fileName: String): AlertDialog {
        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(20))
            background = EditorUi.background(activity, EditorUi.surface, 18)
        }

        val checkIcon = object : View(activity) {
            private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            override fun onDraw(canvas: Canvas) {
                val tick = Path().apply {
                    moveTo(width * 0.28f, height * 0.51f)
                    lineTo(width * 0.44f, height * 0.66f)
                    lineTo(width * 0.73f, height * 0.35f)
                }
                canvas.drawPath(tick, tickPaint)
            }
        }.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(EditorUi.primary)
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        }
        box.addView(checkIcon)

        val title = TextView(activity).apply {
            text = "저장 완료"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
        }
        box.addView(title)

        val sub = TextView(activity).apply {
            text = "갤러리 › QuickVideo 앨범\n$fileName"
            gravity = Gravity.CENTER
            setTextColor(EditorUi.secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(6), 0, dp(20))
        }
        box.addView(sub)

        box.addView(TextView(activity).apply {
            text = "영상 보기"
            setTextColor(EditorUi.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(EditorUi.BUTTON_RADIUS_DP).toFloat()
                setStroke(dp(1), Color.parseColor("#566775"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(16)
            }
            setOnClickListener {
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(savedUri, "video/mp4")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    activity.startActivity(viewIntent)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(activity, "갤러리의 QuickVideo 앨범에서 저장한 영상을 확인해 주세요.", Toast.LENGTH_LONG).show()
                }
            }
            EditorUi.button(this, activity, primary = true)
        })

        val dialog = AlertDialog.Builder(activity)
            .setView(ScrollView(activity).apply { addView(box) })
            .create()

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val shareBtn = TextView(activity).apply {
            text = "공유하기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(EditorUi.BUTTON_RADIUS_DP).toFloat()
                setColor(EditorUi.raised)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = dp(10)
            }
            setOnClickListener {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_STREAM, savedUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(Intent.createChooser(shareIntent, "동영상 공유"))
            }
            EditorUi.button(this, activity)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        }
        btnRow.addView(shareBtn)

        val doneBtn = TextView(activity).apply {
            text = "닫기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT
            setPadding(dp(24), dp(10), dp(24), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(EditorUi.BUTTON_RADIUS_DP).toFloat()
                setColor(EditorUi.primary)
            }
            setOnClickListener { dialog.dismiss() }
            EditorUi.button(this, activity)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnRow.addView(doneBtn)
        box.addView(btnRow)

        EditorUi.show(dialog, activity)
        return dialog
    }
}
