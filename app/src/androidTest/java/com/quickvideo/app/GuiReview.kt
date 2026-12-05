package com.quickvideo.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File

/** Captures real app screens with synthetic media. Does not modify production UI or user media. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class GuiReview(private val runner: Instrumentation) {
    fun run() {
        val result=Bundle()
        val context=runner.targetContext
        val scale=context.resources.configuration.fontScale
        val directory=File(context.getExternalFilesDir(null),"gui-review-${(scale*100).toInt()}").apply{mkdirs()}
        val findings=mutableListOf<String>()
        fun main(block:()->Unit)=runner.runOnMainSync(block)
        fun capture(name:String, activity:Activity) {
            runner.waitForIdleSync();SystemClock.sleep(400)
            runner.uiAutomation.takeScreenshot()?.let { image ->
                File(directory,"$name.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}
                image.recycle()
            }
            main {
                fun inspect(view:View) {
                    if(view.visibility!=View.VISIBLE)return
                    if(view is TextView && view.text.isNotEmpty() && view.width>0 && view.height>0) {
                        val layout=view.layout
                        if(layout!=null && layout.height>view.height-view.compoundPaddingTop-view.compoundPaddingBottom+2) {
                            findings.add("$name: text height clipped: '${view.text}' size=${view.textSize/context.resources.displayMetrics.scaledDensity}sp")
                        }
                    }
                    if(view is ViewGroup)for(i in 0 until view.childCount)inspect(view.getChildAt(i))
                }
                inspect(activity.window.decorView)
            }
        }
        try {
            val home=runner.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            SystemClock.sleep(1000);capture("01-gallery",home)
            var selected=false
            main {
                val gallery=MainActivity::class.java.getDeclaredField("recyclerView").apply{isAccessible=true}.get(home) as androidx.recyclerview.widget.RecyclerView
                selected=gallery.findViewHolderForAdapterPosition(1)?.itemView?.performClick()==true
            }
            if(selected)capture("01b-gallery-selection",home)
            val file=File(context.filesDir,"gui-review-fixture.mp4")
            runner.context.assets.open("quickcut-review-source.mp4").use{input->file.outputStream().use{input.copyTo(it)}}
            val source=Uri.fromFile(file)
            val sourceReader=android.media.MediaMetadataRetriever()
            try {
                sourceReader.setDataSource(context,source)
                sourceReader.getFrameAtTime(0,android.media.MediaMetadataRetriever.OPTION_CLOSEST)?.let { bitmap ->
                    File(directory,"source-frame-zero.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
                    val colors=mutableSetOf<Int>()
                    for(y in 0 until bitmap.height step 32)for(x in 0 until bitmap.width step 32)colors.add(bitmap.getPixel(x,y))
                    result.putInt("sourceFrameZeroColors",colors.size);bitmap.recycle()
                }
            } finally { sourceReader.release() }
            val editor=runner.startActivitySync(Intent(context,EditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putStringArrayListExtra(EditorActivity.EXTRA_VIDEO_URI_STRINGS,arrayListOf(source.toString()))) as EditorActivity
            fun field(name:String)=EditorActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.get(editor)
            fun call(name:String)=EditorActivity::class.java.getDeclaredMethod(name).apply{isAccessible=true}.invoke(editor)
            val until=SystemClock.uptimeMillis()+20000
            var loaded=false
            while(!loaded&&SystemClock.uptimeMillis()<until){main{loaded=editor.mosaicClips.isNotEmpty()};if(!loaded)SystemClock.sleep(100)}
            check(loaded)
            // The synthetic fixture's zero frame is black. Use a known colored frame for GUI review.
            main { editor.mosaicSeek(1500) }
            val frameUntil=SystemClock.uptimeMillis()+15000
            var rendered=false
            while(!rendered && SystemClock.uptimeMillis()<frameUntil) {
                main {
                    val texture=(field("playerView") as androidx.media3.ui.PlayerView).videoSurfaceView as? android.view.TextureView
                    texture?.getBitmap(16,16)?.let { bitmap ->
                        val colors=mutableSetOf<Int>()
                        for(y in 0..15)for(x in 0..15)colors.add(bitmap.getPixel(x,y))
                        rendered=colors.size>4;bitmap.recycle()
                    }
                }
                if(!rendered)SystemClock.sleep(100)
            }
            result.putBoolean("fixturePreviewAt1500Rendered",rendered)
            SystemClock.sleep(600);capture("02-editor",editor)
            main{call("toggleSpeedPanel")};capture("03-speed",editor)
            main{call("toggleSpeedPanel");EditorActivity::class.java.getDeclaredMethod("setTransformMode",java.lang.Boolean.TYPE).apply{isAccessible=true}.invoke(editor,true)}
            capture("04-transform",editor)
            val controller=field("mosaicEditor") as MosaicEditor
            lateinit var baseline:List<VideoClip>
            lateinit var addedId:String
            main {
                EditorActivity::class.java.getDeclaredMethod("setTransformMode",java.lang.Boolean.TYPE).apply{isAccessible=true}.invoke(editor,false)
                editor.mosaicSeek(1500);baseline=editor.mosaicClips
                controller.button.performClick()
                check(editor.mosaicClips[0].mosaics.size==baseline[0].mosaics.size+1)
                val added=editor.mosaicClips[0].mosaics.last();addedId=added.id
                check(added.type==DistortionType.BLUR && added.startMs==1500L)
                check(controller.overlay.visibility==View.VISIBLE && controller.panel.visibility==View.VISIBLE)
                check(controller.panel.orientation==android.widget.LinearLayout.HORIZONTAL && controller.panel.childCount==3)
            }
            capture("04b-blur-one-tap",editor)
            var editHeight=0
            main {
                editHeight=(field("playerView") as View).height
                controller.doneButton.performClick()
                check(controller.panel.visibility==View.GONE && controller.overlay.visibility==View.GONE)
                check(editor.mosaicClips[0].mosaics.any{it.id==addedId})
            }
            capture("04c-blur-done",editor)
            main {
                check((field("playerView") as View).height>=editHeight)
                editor.mosaicSeek(7000);controller.button.performClick()
                check(editor.mosaicClips[0].mosaics.size==baseline[0].mosaics.size+2)
                controller.ranges.onSelect?.invoke(MosaicOperations.placements(editor.mosaicClips).first{it.region.id==addedId})
            }
            capture("04d-blur-range-selected",editor)
            lateinit var beforeStrength:List<VideoClip>
            main {
                beforeStrength=editor.mosaicClips
                val slider=controller.strengthSlider
                fun touch(action:Int,x:Float){val now=SystemClock.uptimeMillis();android.view.MotionEvent.obtain(now,now,action,x,slider.height/2f,0).also{slider.onTouchEvent(it);it.recycle()}}
                touch(0,slider.width*.4f);touch(2,slider.width*.85f);touch(1,slider.width*.85f)
                check(editor.mosaicClips[0].mosaics.first{it.id==addedId}.strength!=beforeStrength[0].mosaics.first{it.id==addedId}.strength)
                call("performUndo");check(editor.mosaicClips==beforeStrength)
            }
            runner.waitForIdleSync();SystemClock.sleep(250)
            main {
                controller.deleteButton.performClick()
                check(editor.mosaicClips.size==baseline.size)
                check(editor.mosaicClips[0].mosaics.none{it.id==addedId})
                check(editor.mosaicClips[0].mosaics.size==beforeStrength[0].mosaics.size-1)
                call("performUndo");check(editor.mosaicClips==beforeStrength)
            }
            runner.waitForIdleSync();SystemClock.sleep(250)
            main {
                val p=MosaicOperations.placements(editor.mosaicClips).first{it.region.id==addedId}
                controller.ranges.onGestureStart?.invoke()
                controller.ranges.onChange?.invoke(p,2000,4000,true)
                val trimmed=editor.mosaicClips[0].mosaics.first{it.id==addedId}
                check(trimmed.startMs==2000L && trimmed.endMs==4000L)
                call("performUndo");check(editor.mosaicClips==beforeStrength)
                controller.close();editor.mosaicCommit(baseline,true)
            }
            result.putString("compactBlur","PASS: one-tap BLUR at playhead, repeat add, range selection, 3-control strength row, done retains effect, track delete/strength/time-range Undo")
            main {
                EditorActivity::class.java.getDeclaredMethod("setTransformMode",java.lang.Boolean.TYPE).apply{isAccessible=true}.invoke(editor,false)
                val before=editor.mosaicClips
                val first=MosaicOperations.update(before,0,MosaicRegion(startMs=1000,endMs=3000,type=DistortionType.BLUR))
                val both=MosaicOperations.update(first,0,MosaicRegion(startMs=5000,endMs=8000,type=DistortionType.BLUR,strength=.7f))
                editor.mosaicCommit(both,true);editor.mosaicSeek(6000)
                val controller=field("mosaicEditor") as MosaicEditor
                controller.ranges.onSelect?.invoke(MosaicOperations.placements(both).last())
                editor.mosaicSeek(6000)
            }
            SystemClock.sleep(600);capture("05-distortion",editor)
            main{(field("mosaicEditor") as MosaicEditor).doneButton.performClick()}
            capture("05b-blur-done",editor)
            main{(field("mosaicEditor") as MosaicEditor).close();EditorExportDialogs.showExportOptionsDialog(editor,editor.mosaicClips,AspectRatioOption.AUTO)}
            capture("06-export-options",editor)
            runner.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            var dialog:android.app.AlertDialog?=null
            main{dialog=EditorExportDialogs.showExportCompleteDialog(editor,source,"GUI 확인용 합성 영상.mp4")}
            capture("07-export-complete-UI-fixture",editor)
            main{dialog?.dismiss();editor.finish();home.finish()}
            File(directory,"text-findings.txt").writeText(findings.distinct().joinToString("\n").ifEmpty{"No vertically clipped TextViews detected in activity content; dialog text checked in screenshots."})
            result.putString("screenshots",directory.absolutePath)
            result.putString("textFindings",findings.distinct().joinToString("; "))
            runner.finish(Activity.RESULT_OK,result)
        } catch(error:Throwable){result.putString("failure",error.stackTraceToString());runner.finish(Activity.RESULT_CANCELED,result)}
    }
}
