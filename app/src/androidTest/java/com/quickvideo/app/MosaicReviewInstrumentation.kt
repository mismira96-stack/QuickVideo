package com.quickvideo.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MosaicReview(private val runner: Instrumentation, private val previewOnly: Boolean = false, private val exportOnly: Boolean = false) {
    private val targetContext get() = runner.targetContext
    private val context get() = runner.context
    private fun runOnMainSync(block: () -> Unit) = runner.runOnMainSync(block)
    private fun startActivitySync(intent: Intent) = runner.startActivitySync(intent)
    private fun finish(code: Int, results: Bundle) = runner.finish(code, results)
    fun run() {
        val results=Bundle()
        try {
            runOnMainSync { verifyNarrowRanges() }
            results.putString("narrowRanges","PASS: 20dp interval independently resizes left/right and moves its body")
            val file=File(targetContext.filesDir,"mosaic-fixture.mp4")
            context.assets.open("quickcut-review-source.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
            val source=Uri.fromFile(file)
            val regions=listOf(
                MosaicRegion(startMs=1000,endMs=2000,left=.05f,top=.1f,right=.9f,bottom=.8f,type=DistortionType.MOSAIC,strength=0.6f),
                MosaicRegion(startMs=4000,endMs=5000,left=.1f,top=.2f,right=.95f,bottom=.9f,type=DistortionType.BLUR,strength=0.7f)
            )
            val clip=VideoClip(uri=source,title="Mosaic QA",sourceDurationMs=12000,width=540,height=960,trimEndMs=6000,mosaics=regions)
            fun export(clips:List<VideoClip>):Uri {
                val done=CountDownLatch(1); var output:Uri?=null; var failure:String?=null
                var cancel:(()->Unit)?=null
                runOnMainSync { cancel=VideoExporter.exportProject(targetContext,clips,ExportResolution.ORIGINAL,ExportFps.FPS_30,AspectRatioOption.AUTO,object:VideoExporter.Callback {
                    override fun onProgress(percent:Int){}
                    override fun onSuccess(savedUri:Uri,fileName:String){output=savedUri;done.countDown()}
                    override fun onError(message:String){failure=message;done.countDown()}
                }) }
                if(!done.await(150,TimeUnit.SECONDS)){runOnMainSync { cancel?.invoke() };error("Export timeout")}
                check(failure==null){failure!!};return checkNotNull(output)
            }
            val edited=clip.copy(trimStartMs=1000,trimEndMs=6000,speed=2f)
            val split=TimelineOperations.splitAt(listOf(edited),1500)!!.first
            if (!previewOnly) {
            val baseline=export(listOf(clip.copy(mosaics=emptyList())))
            val mosaic=export(listOf(clip))
            fun frame(uri:Uri,time:Long):Bitmap = MediaMetadataRetriever().let { r ->
                try {r.setDataSource(targetContext,uri);checkNotNull(r.getFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST))} finally {r.release()}
            }
            fun compare(a:Bitmap,b:Bitmap):Double {
                var error=0L;var n=0
                for(y in 0 until a.height step 3) for(x in 0 until a.width step 3) for(s in intArrayOf(0,8,16)) {
                    error+=abs(((a.getPixel(x,y) shr s) and 255)-((b.getPixel(x,y) shr s) and 255));n++
                };return error.toDouble()/n
            }
            val errors=mutableListOf<Double>()
            for(t in listOf(500L,1500L,2500L,4500L,5500L)) {
                val a=frame(baseline,t);val b=frame(mosaic,t);val diff=compare(a,b);errors+=diff
                if(t==1500L||t==4500L)check(diff>1.5){"No pixelation at $t: $diff"} else check(diff<2.0){"Gap incorrectly masked at $t: $diff"}
                a.recycle();b.recycle()
            }
            results.putString("exportIntervals","PASS: two intervals, three clear gaps; RGB errors=$errors")
            val editedBase=export(split.map{it.copy(mosaics=emptyList())})
            val editedOut=export(split)
            for((t,active) in listOf(200L to true,800L to false,1700L to true,2200L to false)) {
                val a=frame(editedBase,t);val b=frame(editedOut,t);val diff=compare(a,b)
                check(if(active)diff>1.5 else diff<2.0){"Trim/split/speed at $t active=$active diff=$diff"}
                a.recycle();b.recycle()
            }
            results.putString("editedExport","PASS: source intervals after trim, split and 2x speed")
            if (exportOnly) { finish(Activity.RESULT_OK,results); return }
            }
            val editor=startActivitySync(Intent(targetContext,EditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putStringArrayListExtra(EditorActivity.EXTRA_VIDEO_URI_STRINGS,arrayListOf(source.toString()))) as EditorActivity
            fun field(name:String)=EditorActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.get(editor)
            val deadline=SystemClock.uptimeMillis()+20000
            while(editor.mosaicClips.isEmpty() && SystemClock.uptimeMillis()<deadline)SystemClock.sleep(100)
            check(editor.mosaicClips.isNotEmpty())
            fun awaitReady() {
                val until=SystemClock.uptimeMillis()+20000
                var ready=false
                while(!ready && SystemClock.uptimeMillis()<until) {
                    runOnMainSync {
                        val p=field("player") as androidx.media3.exoplayer.ExoPlayer
                        val view=(field("playerView") as androidx.media3.ui.PlayerView).videoSurfaceView
                        ready=p.playbackState==androidx.media3.common.Player.STATE_READY && view is android.view.TextureView && view.isAvailable && view.width>0 && view.height>0
                    }
                    if(!ready)SystemClock.sleep(100)
                }
                check(ready){"TextureView/decoder not ready"}
            }
            awaitReady()
            runOnMainSync {
                editor.mosaicCheckpoint();editor.mosaicCommit(split,false)
                EditorActivity::class.java.getDeclaredMethod("rebuildPlayerPlaylist",java.lang.Long.TYPE,java.lang.Boolean.TYPE).apply{isAccessible=true}.invoke(editor,0L,false)
            }
            awaitReady()
            val state=field("mosaicPreview") as MosaicPreviewState
            state.observeFrames=true
            for((t,count) in listOf(200L to 1,800L to 0,1700L to 1,2200L to 0)) {
                state.clearObservation()
                runOnMainSync {editor.mosaicSeek(t)}
                val sourceTime=1000+t*2
                val clipId=split[if(t<1500)0 else 1].id
                val until=SystemClock.uptimeMillis()+10000
                while(SystemClock.uptimeMillis()<until && !state.processed(sourceTime,clipId,count))SystemClock.sleep(100)
                check(state.processed(sourceTime,clipId,count)){
                    var status=""
                    runOnMainSync { val p=field("player") as androidx.media3.exoplayer.ExoPlayer; status="player=${p.playbackState}/${p.currentMediaItemIndex}/${p.currentPosition}/${p.playerError}" }
                    "Preview at $t expected=$sourceTime/$count actual=${state.lastResolvedSourceMs}/${state.lastResolvedCount} ${state.describe()} $status"
                }
            }
            results.putString("previewClock","PASS: seek across split clips uses original timestamps and exact interval gating")
            runOnMainSync { editor.mosaicSeek(1700) }
            SystemClock.sleep(700)
            state.clearObservation()
            runOnMainSync {
                editor.mosaicCheckpoint()
                editor.mosaicCommit(MosaicOperations.update(editor.mosaicClips,1,MosaicRegion(startMs=4000,endMs=5000)),true)
            }
            val pausedUntil=SystemClock.uptimeMillis()+7000
            while(!state.processed(4400,split[1].id,2) && SystemClock.uptimeMillis()<pausedUntil)SystemClock.sleep(100)
            check(state.processed(4400,split[1].id,2)){"Paused mosaic edit did not redraw GPU preview: ${state.lastResolvedCount}"}
            runOnMainSync { EditorActivity::class.java.getDeclaredMethod("performUndo").apply{isAccessible=true}.invoke(editor) }
            results.putString("pausedEdit","PASS: effect refreshes while paused without moving timeline")
            val controller=field("mosaicEditor") as MosaicEditor
            lateinit var before:List<VideoClip>
            lateinit var r:MosaicRegion
            runner.waitForIdleSync()
            runOnMainSync {
                editor.mosaicSeek(1700)
                editor.mosaicSelect(1)
                controller.ranges.onSelect?.invoke(MosaicOperations.placements(editor.mosaicClips).last())
                editor.mosaicSeek(1700)
                before=editor.mosaicClips
                editor.mosaicSelect(0) // Adding must use the playhead, not an off-playhead clip selection.
                controller.button.performClick()
                check(editor.mosaicClips.sumOf{it.mosaics.size}==before.sumOf{it.mosaics.size}+1)
                val added=editor.mosaicClips[1].mosaics.last()
                check(added.type==DistortionType.BLUR && added.startMs==4400L){"One tap must add a blur at the current playhead"}
                check(controller.panel.orientation==android.widget.LinearLayout.HORIZONTAL)
                check(controller.panel.childCount==3){"Only strength label, slider and done belong in the compact row"}
                EditorActivity::class.java.getDeclaredMethod("performUndo").apply{isAccessible=true}.invoke(editor)
                check(editor.mosaicClips==before){"Mosaic add undo failed"}
            }
            runner.waitForIdleSync();SystemClock.sleep(300)
            runOnMainSync {
                val overlay=controller.overlay
                r=editor.mosaicClips[1].mosaics.last()
                editor.mosaicSelect(0) // Off-playhead selection must never receive the visible clip's box.
                val matrix=editor.mosaicSourceToView(editor.mosaicClips[1])
                val point=floatArrayOf((r.left+r.right)/2,(r.top+r.bottom)/2).also{matrix.mapPoints(it)}
                fun touch(action:Int,x:Float,y:Float) {
                    val now=SystemClock.uptimeMillis()
                    android.view.MotionEvent.obtain(now,now,action,x,y,0).also{overlay.onTouchEvent(it);it.recycle()}
                }
                touch(0,point[0],point[1]);touch(2,point[0]+45,point[1]-50);touch(1,point[0]+45,point[1]-50)
                check(editor.mosaicClips[1].mosaics.last()!=r){"Mosaic box drag did not move"}
                check(editor.mosaicClips[0]==before[0]){"Visible clip's box was incorrectly saved to off-playhead selection"}
                EditorActivity::class.java.getDeclaredMethod("performUndo").apply{isAccessible=true}.invoke(editor)
                check(editor.mosaicClips==before){"Mosaic drag undo failed"}
            }
            runner.waitForIdleSync();SystemClock.sleep(300)
            runOnMainSync {
                controller.deleteButton.performClick()
                check(editor.mosaicClips[1].mosaics.size==before[1].mosaics.size-1)
                check(editor.mosaicClips[0]==before[0])
                EditorActivity::class.java.getDeclaredMethod("performUndo").apply{isAccessible=true}.invoke(editor)
                check(editor.mosaicClips==before){"Blur-track delete undo failed"}
            }
            runner.waitForIdleSync();SystemClock.sleep(300)
            runOnMainSync {
                controller.ranges.onSelect?.invoke(MosaicOperations.placements(editor.mosaicClips).last())
                val slider=controller.strengthSlider
                fun slide(action:Int,x:Float){val now=SystemClock.uptimeMillis();android.view.MotionEvent.obtain(now,now,action,x,slider.height/2f,0).also{slider.onTouchEvent(it);it.recycle()}}
                slide(0,slider.width*.4f);slide(2,slider.width*.85f);slide(1,slider.width*.85f)
                check(editor.mosaicClips[1].mosaics.last().strength!=r.strength){"Strength slider did not update the selected blur"}
                EditorActivity::class.java.getDeclaredMethod("performUndo").apply{isAccessible=true}.invoke(editor)
                check(editor.mosaicClips==before){"Strength gesture must undo in one step"}
                controller.ranges.onSelect?.invoke(MosaicOperations.placements(editor.mosaicClips).last())
            }
            results.putString("mosaicUndo","PASS: one-tap blur, off-playhead add, box drag, track delete and strength gesture Undo")
            awaitReady()
            runOnMainSync { editor.mosaicSeek(1700) }
            awaitReady()
            SystemClock.sleep(1000)
            val reference=MediaMetadataRetriever().let { r ->
                try { r.setDataSource(targetContext,source);checkNotNull(r.getFrameAtTime(4400000,MediaMetadataRetriever.OPTION_CLOSEST)) } finally {r.release()}
            }
            File(targetContext.getExternalFilesDir(null),"mosaic-source.png").outputStream().use {reference.compress(Bitmap.CompressFormat.PNG,100,it)}
            runOnMainSync {
                val texture=(field("playerView") as androidx.media3.ui.PlayerView).videoSurfaceView as android.view.TextureView
                texture.bitmap?.let { b ->
                    val colors=mutableSetOf<Int>()
                    for(y in 0 until b.height step 16)for(x in 0 until b.width step 16)colors.add(b.getPixel(x,y))
                    results.putString("previewPixels", "TextureView sampled colors=${colors.size}")
                    var outError=0L;var outCount=0;var inError=0L;var inCount=0
                    val active=MosaicOperations.active(editor.mosaicClips[1],4400)
                    for(y in 0 until b.height step 8)for(x in 0 until b.width step 8) {
                        val nx=x.toFloat()/b.width;val ny=y.toFloat()/b.height
                        val a=b.getPixel(x,y);val e=reference.getPixel((nx*reference.width).toInt(),(ny*reference.height).toInt())
                        var diff=0L
                        for(s in intArrayOf(0,8,16)){diff+=abs(((a shr s)and 255)-((e shr s)and 255))}
                        if(active.none{nx>=it.left&&nx<=it.right&&ny>=it.top&&ny<=it.bottom}) {
                            outError+=diff;outCount+=3
                        } else {
                            inError+=diff;inCount+=3
                        }
                    }
                    val meanOutError=outError.toDouble()/outCount.coerceAtLeast(1)
                    val meanInError=inError.toDouble()/inCount.coerceAtLeast(1)
                    results.putString("previewOutsideRegionRgbError",meanOutError.toString())
                    results.putString("previewInsideRegionRgbError",meanInError.toString())
                    check(meanOutError<3.5){"Preview canvas differs from source outside masked region (possible fallback): $meanOutError"}
                    check(meanInError>1.5){"Preview distortion not visible inside masked region: $meanInError"}
                    b.recycle()
                }
            }
            reference.recycle()
            runner.uiAutomation.takeScreenshot()?.let { bitmap ->
                File(targetContext.getExternalFilesDir(null),"mosaic-qa.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                bitmap.recycle()
            }
            // Leave actual fixture UI open for screenshot/large-font inspection.
            finish(Activity.RESULT_OK,results)
        } catch(e:Throwable){results.putString("failure",e.stackTraceToString());finish(Activity.RESULT_CANCELED,results)}
    }
    private fun verifyNarrowRanges() {
        val d=targetContext.resources.displayMetrics.density
        val view=MosaicRangeView(targetContext)
        view.layout(0,0,600,100)
        val p=MosaicPlacement(0,MosaicRegion(startMs=1000,endMs=2000),1000,2000)
        view.placements=listOf(p)
        view.timeToX={it/1000f*20*d};view.xToTime={(it/(20*d)*1000).toLong()}
        var start=0L;var end=0L
        view.onChange={_,s,e,_->start=s;end=e}
        fun touch(action:Int,x:Float){val now=SystemClock.uptimeMillis();android.view.MotionEvent.obtain(now,now,action,x,6*d,0).also{view.onTouchEvent(it);it.recycle()}}
        for(mode in -1..1) {
            val x=(if(mode==-1)21 else if(mode==1)39 else 30)*d
            touch(0,x);touch(2,x+12*d);touch(1,x+12*d)
            check(if(mode==-1)start>1000&&end==2000L else if(mode==1)start==1000L&&end>2000 else start>1000&&end>2000){"Narrow bar mode $mode incorrectly moved $start-$end"}
        }
    }
}
