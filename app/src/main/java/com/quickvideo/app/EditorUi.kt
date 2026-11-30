package com.quickvideo.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.TextView

/** Shared editor/export surfaces, independent of the user's system theme. */
object EditorUi {
    val surface = Color.parseColor("#222427")
    val raised = Color.parseColor("#2C2E31")
    val text = Color.parseColor("#F0F2F4")
    val secondary = Color.parseColor("#B8BEC5")
    val primary = Color.parseColor("#014EEA")
    val accent = Color.parseColor("#02D3F1")
    val selected = Color.parseColor("#14334D")
    const val BUTTON_RADIUS_DP = 10

    fun background(activity: Activity, color: Int, radiusDp: Int = BUTTON_RADIUS_DP): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radiusDp * activity.resources.displayMetrics.density
            setColor(color)
        }

    fun button(view: TextView, activity: Activity, primary: Boolean = false) {
        val d = activity.resources.displayMetrics.density
        view.minHeight = (48 * d).toInt()
        view.gravity = android.view.Gravity.CENTER
        view.setTextColor(if (primary) Color.WHITE else text)
        view.background = background(activity, if (primary) this.primary else raised)
        view.isClickable = true
        view.isFocusable = true
    }

    fun show(dialog: AlertDialog, activity: Activity) {
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val d = activity.resources.displayMetrics.density
            setLayout(minOf(activity.resources.displayMetrics.widthPixels - (32 * d).toInt(), (480 * d).toInt()),
                ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }
}
