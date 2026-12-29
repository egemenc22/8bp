package com.example.poolaimassist

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.app.NotificationCompat
import kotlin.math.*
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.CvType
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

class OverlayService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "pool_aim_assist_channel"
        private const val NOTIFICATION_ID = 1
    }
    private var projection: MediaProjection? = null
    private var capture: CaptureEngine? = null
    private var windowManager: WindowManager? = null
    private var guide: ExtensionView? = null
    private var controlPanel: LinearLayout? = null
    @Volatile private var aimMode = 1
    @Volatile private var planGroup = 4
    private var autoGroup:Int?=null
    private var autoGroupCandidate:Int?=null
    private var autoGroupFrames=0
    private var lastHudLowest:Int?=null
    private var lowestFrames=0
    @Volatile private var callRule=ShotChecklist.CallRule.NONE
    @Volatile private var confirmedPlan:LivePlanner.Plan?=null
    @Volatile private var displayedPlan:LivePlanner.Plan?=null
    @Volatile private var autoButton:Button?=null
    private val livePlanner=LivePlanner()
    private val touch=MatchTouchController()
    private var table: TableGeometry? = null
    private var tableTime = 0L
    private var ballTime = 0L
    private var lastW = 0
    private var lastH = 0
    private var ballCache: List<BallDot> = emptyList()
    private var ballStamp: List<IntArray> = emptyList()
    private var previous: AimPaths? = null
    private var pixelsCache = IntArray(0)
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        if (projection != null) return START_NOT_STICKY
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = manager.getMediaProjection(resultCode, resultData)
            projection = p
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
            addWindows()
            capture = CaptureEngine(this, p) { bitmap -> processFrame(bitmap) }
            capture?.start()
        } catch (e: Exception) {
            android.util.Log.e("LineExtender", "Could not start screen capture", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun frameStatus(message:String){
        if(aimMode==3&&touch.isArmed())autoButton?.post{autoButton?.text=message}
    }
    private fun processFrame(bitmap: Bitmap) {
        var sampled = bitmap
        val mode=aimMode
        if(mode!=3){livePlanner.clear();confirmedPlan=null;displayedPlan=null;touch.invalidate()}
        try {
            if (bitmap.width <= bitmap.height) {
                touch.invalidate();livePlanner.clear()
                guide?.update(null, 0, 0)
                return
            }
            if (bitmap.width > 1536) {
                val h = (bitmap.height * 1536.0 / bitmap.width).roundToInt().coerceAtLeast(1)
                sampled = Bitmap.createScaledBitmap(bitmap, 1536, h, true)
            }
            val w = sampled.width
            val h = sampled.height
            if (pixelsCache.size != w*h) pixelsCache=IntArray(w*h)
            val pixels=pixelsCache
            sampled.getPixels(pixels, 0, w, 0, 0, w, h)
            val now=android.os.SystemClock.elapsedRealtime()
            if(w!=lastW||h!=lastH){
                table=null;tableTime=0;ballTime=0;previous=null;ballCache=emptyList();ballStamp=emptyList()
                lastW=w;lastH=h
                autoGroup=null;autoGroupCandidate=null;autoGroupFrames=0
            }
            if(table==null || now-tableTime>=1000L){
                val old=table
                val fresh=TableGeometry.detect(pixels,w,h)
                // Pocket votes can jitter by a pixel between otherwise identical
                // frames. Keep the prior bounds if the change is negligible.
                table=if(old!=null&&fresh!=null&&SceneStability.sameTable(old,fresh))old else fresh
                tableTime=now
                if(old!=table){ballTime=0;previous=null;ballCache=emptyList();ballStamp=emptyList()}
            }
            val bounds=table
            if(bounds==null){frameStatus("Oto: masa bulunamadi");touch.invalidate();livePlanner.clear();previous=null;guide?.update(null,0,0);return}
            // Check cached ball interiors on every captured frame. Small
            // overlaid line changes are ignored; widespread changes invalidate
            // the old geometry immediately. Heavy scans remain rate-limited.
            val changed=ballCache.indices.any { i ->
                i>=ballStamp.size || SceneStability.changed(ballStamp[i],
                    SceneStability.sample(pixels,w,h,ballCache[i],bounds.radius))
            }
            val age=now-ballTime
            if(ballTime==0L||age>=150L||(changed&&age>=65L)){
                ballCache=CollisionGeometry.scan(pixels,w,h,bounds)
                ballStamp=ballCache.map { SceneStability.sample(pixels,w,h,it,bounds.radius) }
                ballTime=android.os.SystemClock.elapsedRealtime()
            }else if(changed){
                // Do not show a trajectory using ball positions from before a shot.
                touch.invalidate();livePlanner.clear();previous=null;guide?.update(null,0,0);return
            }
            // Auto: measured game guide is the highest-confidence observation.
            // If it disappears, use the independently measured cue shaft.
            val guided=if(mode==1||mode==3) LineDetector.find(pixels,w,h,bounds,ballCache) else null
            val noGuide=if(guided==null) CueOnlyDetector.find(pixels,w,h,bounds,ballCache) else null
            val detected=guided ?: noGuide?.paths ?: if(mode==3)ForbiddenGuide.find(pixels,w,h,bounds) else null
            if(detected==null){
                frameStatus("Oto: beyaz top / nisan bulunamadi")
                touch.invalidate();livePlanner.clear();previous=null;guide?.update(null,0,0);return
            }
            // Do not rotate the measured guideline towards an earlier frame.
            val paths=detected
            previous=paths
            val sx = bitmap.width.toFloat() / w
            val sy = bitmap.height.toFloat() / h
            if(mode==3){
                val hud=MatchHud.read(pixels,w,h)
                if(hud.group!=autoGroupCandidate){autoGroupCandidate=hud.group;autoGroupFrames=1}
                else autoGroupFrames=(autoGroupFrames+1).coerceAtMost(3)
                if(autoGroupFrames>=3)autoGroup=autoGroupCandidate
                if(hud.lowest!=lastHudLowest){lastHudLowest=hud.lowest;lowestFrames=1}
                else lowestFrames=(lowestFrames+1).coerceAtMost(3)
                val nine=hud.layout==MatchHud.Layout.NINE
                val resolvedGroup=if(nine)4 else if(planGroup==4)autoGroup.takeIf{autoGroupFrames>=3&&hud.group==it} else planGroup
                val scene=if(resolvedGroup==null||(nine&&lowestFrames<3))null
                    else LiveScene.capture(pixels,w,h,bounds,ballCache,paths,resolvedGroup,if(nine)hud.lowest else null)
                val plan=livePlanner.offer(scene,now)
                if(plan!==displayedPlan){confirmedPlan=null;displayedPlan=plan}
                touch.update(if(plan!=null&&scene!=null)MatchTouchController.Observation(plan,paths,bounds,scene,sx,sy,w,h,now,hud.turn==MatchHud.Turn.OWN,hud.turn==MatchHud.Turn.OTHER,MatchVisuals.slider(pixels,w,h),MatchVisuals.pocketMarks(pixels,w,h,bounds),FineAim.detect(pixels,w,h)) else null,callRule)
                val segments=plan?.segments.orEmpty().map{BankGeometry.Segment(it.x1*sx,it.y1*sy,it.x2*sx,it.y2*sy)}
                val armed=touch.isArmed()
                val diagnostic=when{
                    !armed->touch.lastFailure?:"Oto vur: kapali"
                    hud.turn==MatchHud.Turn.OTHER->"Oto: rakip sirasi"
                    hud.turn!=MatchHud.Turn.OWN->"Oto: sira belirsiz"
                    resolvedGroup==null->"Oto: grup belirsiz"
                    scene==null->"Oto: masa belirsiz"
                    plan==null->livePlanner.status
                    else->touch.status
                }
                autoButton?.post{autoButton?.text=diagnostic}
                val label=when{
                    touch.lastFailure!=null->touch.lastFailure!!
                    nine&&scene==null->"9 top: siradaki top dogrulaniyor"
                    !nine&&planGroup<0->"Plan: choose group"
                    resolvedGroup==null->"Plan: top grubu belirsiz"
                    scene==null->"Plan: masa/top konumlari belirsiz"
                    plan==null->livePlanner.status
                    else->ShotChecklist.label(plan,paths,callRule,confirmedPlan===plan)
                }
                val pocket=plan?.let{ShotChecklist.pocket(bounds,it.shot.pocket)}?.let{Pair(it.first*sx,it.second*sy)}
                if(mode==aimMode)guide?.update(null,bitmap.width,bitmap.height,table=bounds.scaled(sx,sy),incoming=if(armed)emptyList() else segments,planLabel=if(armed)null else label,planPocket=if(armed)null else pocket)
                return
            }
            fun scaled(line: AimLine) = AimLine(line.x*sx, line.y*sy, line.dx*sx, line.dy*sy, line.centerX*sx, line.centerY*sy)
            // A real stationary ball cannot overlap the cue-ball contact disk.
            // Also exclude the cue ball at its pre-shot position: it will move.
            // Remove the ghost centre only, not real balls touching its contact disk.
            val balls = ballCache.filter { b ->
                (!paths.ghostX.isFinite() || hypot(b.x-paths.ghostX,b.y-paths.ghostY)>bounds.radius*.75f) &&
                (!paths.whiteX.isFinite() || hypot(b.x-paths.whiteX,b.y-paths.whiteY)>bounds.radius*1.25f)
            }.map { BallDot(it.x*sx,it.y*sy) }
            val incoming=noGuide?.incoming.orEmpty().map { BankGeometry.Segment(it.x1*sx,it.y1*sy,it.x2*sx,it.y2*sy) }
            if(mode==aimMode)guide?.update(paths.copy(target=paths.target?.let { scaled(it) },cue=paths.cue?.let { scaled(it) },whiteX=paths.whiteX*sx,whiteY=paths.whiteY*sy,ghostX=paths.ghostX*sx,ghostY=paths.ghostY*sy,aimX=paths.aimX*sx,aimY=paths.aimY*sy),
                bitmap.width,bitmap.height,balls,bounds.scaled(sx,sy),incoming)
        } catch (e: Exception) {
            touch.invalidate();livePlanner.clear();previous=null;ballTime=0;ballStamp=emptyList();guide?.update(null, 0, 0)
            android.util.Log.e("LineExtender", "Frame processing failed", e)
        } finally {
            if (sampled !== bitmap && !sampled.isRecycled) sampled.recycle()
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun addWindows() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val v = ExtensionView(this)
        guide = v
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.alpha = 0.75f
        if (Build.VERSION.SDK_INT >= 28) params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        wm.addView(v, params)
        val panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        val button=Button(this).apply {
            text="Stop"
            setOnClickListener { stopSelf() }
        }
        panel.addView(button,LinearLayout.LayoutParams(-1,-2))
        val modes=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        val one=Button(this).apply { text="Auto"; minWidth=0; minimumWidth=0 }
        val two=Button(this).apply { text="Cue"; minWidth=0; minimumWidth=0 }
        val three=Button(this).apply { text="Plan"; minWidth=0; minimumWidth=0 }
        val group=Button(this).apply { text="Auto group"; visibility=View.GONE }
        val call=Button(this).apply { text="Cep: Kapali"; visibility=View.GONE }
        val confirm=Button(this).apply { text="Cep secildi"; visibility=View.GONE }
        val autoPlay=Button(this).apply { text="Oto vur: kapali"; visibility=View.GONE; maxLines=3; textSize=12f }
        autoButton=autoPlay
        val dp=resources.displayMetrics.density
        val modeWidth=(66*dp).roundToInt()
        val modeHeight=(42*dp).roundToInt()
        modes.addView(one,LinearLayout.LayoutParams(modeWidth,modeHeight))
        modes.addView(two,LinearLayout.LayoutParams(modeWidth,modeHeight))
        modes.addView(three,LinearLayout.LayoutParams(modeWidth,modeHeight))
        panel.addView(modes)
        panel.addView(group,LinearLayout.LayoutParams(-1,-2))
        panel.addView(call,LinearLayout.LayoutParams(-1,-2))
        panel.addView(confirm,LinearLayout.LayoutParams(-1,-2))
        panel.addView(autoPlay,LinearLayout.LayoutParams(3*modeWidth,-2))
        fun compact(on:Boolean){
            button.visibility=View.VISIBLE
            autoPlay.layoutParams=LinearLayout.LayoutParams(if(on)(140*dp).roundToInt() else 3*modeWidth,-2)
            modes.visibility=if(on)View.GONE else View.VISIBLE
            group.visibility=if(on||aimMode!=3)View.GONE else View.VISIBLE
            call.visibility=group.visibility;confirm.visibility=group.visibility
            autoPlay.visibility=if(aimMode==3)View.VISIBLE else View.GONE
        }
        autoPlay.setOnClickListener{
            touch.arm(!touch.isArmed())
            autoPlay.text=if(touch.isArmed())"Oto vur: acik" else "Oto vur: kapali"
            compact(touch.isArmed())
        }
        call.setOnClickListener {
            touch.arm(false)
            callRule=ShotChecklist.CallRule.values()[(callRule.ordinal+1)%3]
            confirmedPlan=null
            call.text=listOf("Cep: Kapali","Cep: Siyah","Cep: Her vurus")[callRule.ordinal]
        }
        confirm.setOnClickListener { confirmedPlan=displayedPlan }
        group.setOnClickListener {
            touch.arm(false)
            planGroup=(planGroup+1)%5
            autoGroup=null;autoGroupCandidate=null;autoGroupFrames=0
            group.text=listOf("Open table","Solids","Stripes","Black only","Auto group (beta)")[planGroup]
            livePlanner.clear()
        }
        fun choose(m:Int){
            aimMode=m
            one.alpha=if(m==1)1f else .55f
            two.alpha=if(m==2)1f else .55f
            three.alpha=if(m==3)1f else .55f
            group.visibility=if(m==3)View.VISIBLE else View.GONE
            call.visibility=group.visibility;confirm.visibility=group.visibility;autoPlay.visibility=group.visibility
            touch.arm(false);autoPlay.text="Oto vur: kapali"
            confirmedPlan=null;displayedPlan=null
            one.isSelected=m==1;two.isSelected=m==2;three.isSelected=m==3
            livePlanner.clear()
            guide?.update(null,0,0)
        }
        one.setOnClickListener{choose(1)}
        two.setOnClickListener{choose(2)}
        three.setOnClickListener{choose(3)}
        choose(1)
        controlPanel=panel
        val controls = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        )
        controls.gravity = Gravity.TOP or Gravity.START
        controls.x = 24
        controls.y = 0
        wm.addView(panel, controls)
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Line Extender", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Line Extender")
            .setContentText("Automatic guide and cue geometry")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        capture?.stop()
        capture = null
        touch.arm(false)
        livePlanner.close()
        guide?.let { runCatching { windowManager?.removeView(it) } }
        controlPanel?.let { runCatching { windowManager?.removeView(it) } }
        controlPanel=null;autoButton=null
        projection?.stop()
        projection = null
        super.onDestroy()
    }
}

private class ExtensionView(context: Context) : View(context) {
    private data class Frame(val paths: AimPaths?, val w: Int, val h: Int, val balls: List<BallDot> = emptyList(), val table:TableGeometry?=null,val incoming:List<BankGeometry.Segment> = emptyList(),val planLabel:String?=null,val planPocket:Pair<Float,Float>?=null)
    @Volatile private var frame = Frame(null, 0, 0)
    private val origin = IntArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 230, 30)
        style = Paint.Style.STROKE
    }

    fun update(paths: AimPaths?, w: Int, h: Int, balls: List<BallDot> = emptyList(), table:TableGeometry?=null, incoming:List<BankGeometry.Segment> = emptyList(),planLabel:String?=null,planPocket:Pair<Float,Float>?=null) {
        frame = Frame(paths, w, h, balls, table, incoming,planLabel,planPocket)
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame
        val table=f.table?:return
        if (f.w == 0 || f.h == 0) return
        getLocationOnScreen(origin)
        val s = f.w / 1536f
        paint.strokeWidth = max(2.0f, 2.6f * s)
        if(f.planLabel!=null){
            paint.color=Color.rgb(80,235,160)
            paint.pathEffect=null
            for(seg in f.incoming)canvas.drawLine(seg.x1-origin[0],seg.y1-origin[1],seg.x2-origin[0],seg.y2-origin[1],paint)
            f.planPocket?.let{p->
                paint.color=Color.rgb(255,210,35)
                canvas.drawCircle(p.first-origin[0],p.second-origin[1],max(10f,20*s),paint)
            }
            paint.style=Paint.Style.FILL
            paint.textSize=max(16f,20*s)
            canvas.drawText(f.planLabel,table.left-origin[0]+24*s,table.top-origin[1]+28*s,paint)
            paint.style=Paint.Style.STROKE
            return
        }
        val paths=f.paths?:return
        val ranges=CollisionGeometry.ranges(paths,table,f.incoming)
        val target = paths.target?.let { CollisionGeometry.trace(it, table, f.balls,ranges.first) }
        canvas.save()
        canvas.clipRect(table.left-50*s-origin[0],table.top-50*s-origin[1],
            table.right+50*s-origin[0],table.bottom+50*s-origin[1])
        paint.color=Color.rgb(80,235,160)
        paint.pathEffect=null
        for(segment in f.incoming)canvas.drawLine(segment.x1-origin[0],segment.y1-origin[1],
            segment.x2-origin[0],segment.y2-origin[1],paint)
        paint.color = Color.rgb(255, 230, 30)
        paint.pathEffect = null
        for (segment in target?.primary?.segments.orEmpty()) {
            canvas.drawLine(segment.x1-origin[0], segment.y1-origin[1],
                segment.x2-origin[0], segment.y2-origin[1], paint)
        }
        drawPocketWarning(canvas,target?.primary,s)
        var cuePrediction:CollisionGeometry.Prediction?=null
        paths.cue?.let { cue ->
            val obstacles = f.balls.filter { b -> paths.target?.let { hypot(b.x-it.centerX,b.y-it.centerY)>18*s } ?: true }
            val prediction = CollisionGeometry.trace(cue, table, obstacles,ranges.second,false)
            cuePrediction=prediction
            val route = prediction.primary
            paint.color = if (route.pocket && !route.marginalPocket) Color.rgb(255,65,65) else if(route.marginalPocket) Color.rgb(255,155,35) else Color.rgb(60,200,255)
            paint.strokeWidth = max(1.8f, 2.2f*s)
            paint.pathEffect = DashPathEffect(floatArrayOf(10f*s, 7f*s), 0f)
            for (segment in route.segments) {
                canvas.drawLine(segment.x1-origin[0], segment.y1-origin[1],
                    segment.x2-origin[0], segment.y2-origin[1], paint)
            }
            paint.pathEffect = null
            drawPocketWarning(canvas,route,s)
        }
        // If both branches claim the same stationary ball, the collision
        // sequence is ambiguous without speeds. Suppress conflicting routes.
        val shared=target?.hit!=null && target.hit==cuePrediction?.hit
        if(!shared && target!=null){
            val colors=intArrayOf(Color.rgb(246,95,255),Color.rgb(255,145,35),Color.rgb(103,255,139),Color.rgb(255,123,161))
            for((i,route) in target.chain.withIndex()){
                paint.color=colors[i%colors.size]
                paint.strokeWidth=max(1.8f,2.5f*s)
                paint.pathEffect=null
                val start=route.segments.firstOrNull()?:continue
                canvas.drawCircle(start.x1-origin[0],start.y1-origin[1],3.6f*s,paint)
                for(seg in route.segments)canvas.drawLine(seg.x1-origin[0],seg.y1-origin[1],seg.x2-origin[0],seg.y2-origin[1],paint)
                drawPocketWarning(canvas,route,s)
            }
        }
        canvas.restore()
    }

    // Orange hollow marker = geometrically possible pocket, not guaranteed.
    private fun drawPocketWarning(canvas:Canvas,route:BankGeometry.Route?,s:Float){
        if(route?.marginalPocket!=true)return
        val end=route.segments.lastOrNull()?:return
        paint.color=Color.rgb(255,155,35)
        paint.pathEffect=null
        paint.strokeWidth=max(2f,2.5f*s)
        canvas.drawCircle(end.x2-origin[0],end.y2-origin[1],7*s,paint)
    }
}

internal data class BallDot(val x: Float,val y: Float)

/** Lightweight circular-edge detector; no dependence on cloth hue. */
internal object CollisionGeometry {
    private val dirs=Array(16){i -> Pair(cos(i*PI/8),sin(i*PI/8))}
    private data class Candidate(val x:Int,val y:Int,val score:Float)
    data class Prediction(val primary:BankGeometry.Route,val secondary:BankGeometry.Route?,val hit:BallDot?=null,
        val continuations:List<BankGeometry.Route> = emptyList(),
        val chain:List<BankGeometry.Route> = emptyList())
    private data class Cut(val route:BankGeometry.Route,val hit:BallDot?,val nx:Float=0f,val ny:Float=0f,
        val ux:Float=0f,val uy:Float=0f)

    fun scan(p:IntArray,w:Int,h:Int,table:TableGeometry):List<BallDot> {
        val s=w/1536f
        val left=(table.left-table.radius).toInt().coerceIn(0,w-1);val right=(table.right+table.radius).toInt().coerceIn(left+1,w)
        val top=(table.top-table.radius).toInt().coerceIn(0,h-1);val bottom=(table.bottom+table.radius).toInt().coerceIn(top+1,h)
        val margin=max(3,(8*s).roundToInt())
        val step=max(2,(4*s).roundToInt())
        if(w<400||h<200||p.size!=w*h)return emptyList()
        fun delta(a:Int,b:Int):Int = (abs((a shr 16 and 255)-(b shr 16 and 255))+abs((a shr 8 and 255)-(b shr 8 and 255))+abs((a and 255)-(b and 255)))/3
        val offsets=dirs.map { (ux,uy) -> intArrayOf((ux*10*s).roundToInt(),(uy*10*s).roundToInt(),(ux*17*s).roundToInt(),(uy*17*s).roundToInt()) }
        fun score(x:Int,y:Int):Float {
            if(x<left+margin||x>=right-margin||y<top+margin||y>=bottom-margin)return 0f
            val c=p[y*w+x]
            var edges=0;var total=0;var filled=0;var quadrants=0
            for((i,o) in offsets.withIndex()){
                val ai=(y+o[1])*w+x+o[0];val bi=(y+o[3])*w+x+o[2]
                if(ai !in p.indices||bi !in p.indices)return 0f
                val a=p[ai]
                val b=p[bi]
                val d=delta(a,b)
                if(d>23){edges++;quadrants=quadrants or (1 shl (i/4))}
                total+=min(100,d)
                if(delta(c,b)>19)filled++
            }
            if(edges<10||Integer.bitCount(quadrants)<3||filled<10)return 0f
            return total/16f+edges*1.6f+filled*.6f
        }
        val candidates=ArrayList<Candidate>()
        for(y in top+margin until bottom-margin step step)for(x in left+margin until right-margin step step){
            val q=score(x,y)
            if(q>=48f)candidates.add(Candidate(x,y,q))
        }
        // Refine candidate centres using the radial edge at the known radius.
        // Require an approximately circular boundary, not an isolated highlight.
        fun refine(x0:Int,y0:Int):BallDot?{
            var cx=x0.toDouble();var cy=y0.toDouble()
            val radius=table.radius.toDouble()
            repeat(2){
                var sx0=0.0;var sy0=0.0;var n=0;var error=0.0
                for((ux,uy) in dirs){
                    var best=0;var rBest=radius
                    for(j in -4..4){
                        val r=radius+j*s
                        val ax=(cx+ux*(r-2*s)).roundToInt();val ay=(cy+uy*(r-2*s)).roundToInt()
                        val bx=(cx+ux*(r+2*s)).roundToInt();val by=(cy+uy*(r+2*s)).roundToInt()
                        if(ax !in 0 until w||bx !in 0 until w||ay !in 0 until h||by !in 0 until h)continue
                        val q=delta(p[ay*w+ax],p[by*w+bx])
                        if(q>best){best=q;rBest=r}
                    }
                    if(best<23)continue
                    val e=rBest-radius
                    sx0+=ux*e;sy0+=uy*e;error+=abs(e);n++
                }
                if(n<10||error/n>3.1*s)return null
                cx+=(2*sx0/n).coerceIn(-2.5*s.toDouble(),2.5*s.toDouble())
                cy+=(2*sy0/n).coerceIn(-2.5*s.toDouble(),2.5*s.toDouble())
            }
            if(hypot(cx-x0,cy-y0)>5*s)return null
            return BallDot(cx.toFloat(),cy.toFloat())
        }
        val result=ArrayList<BallDot>()
        val sep=23*s
        for(c in candidates.sortedByDescending { it.score }){
            if(result.any { hypot(it.x-c.x,it.y-c.y)<sep })continue
            var bx=c.x;var by=c.y;var bs=c.score
            for(y in c.y-step..c.y+step)for(x in c.x-step..c.x+step){
                val q=score(x,y);if(q>bs){bs=q;bx=x;by=y}
            }
            val refined=refine(bx,by)?:continue
            if(result.none{hypot(it.x-refined.x,it.y-refined.y)<sep})result.add(refined)
            if(result.size>=16)break
        }
        // Hough circles complement the radial detector on difficult cloth colours.
        // Only merge circles with a locally verified solid interior.
        val verified=CircleVision.detect(p,w,h,table)
        if(verified.isNotEmpty()){
            val merged=ArrayList<BallDot>(verified)
            for(ball in result){
                if(merged.size>=16)break
                if(merged.none{hypot(it.x-ball.x,it.y-ball.y)<23*s} &&
                    CircleVision.valid(p,w,h,ball.x.toDouble(),ball.y.toDouble(),s.toDouble()))
                    merged.add(ball)
            }
            return merged
        }
        DarkBallGeometry.find(p,w,h,table)?.let { black ->
            result.removeAll{hypot(it.x-black.x,it.y-black.y)<19*s}
            if(result.size>=16)result.removeAt(result.lastIndex)
            result.add(black)
        }
        return result
    }

    // Range is proportional to kinetic energy under constant rolling resistance.
    // Nominal medium-firm preview, not a measurement of the power slider.
    fun ranges(paths:AimPaths,t:TableGeometry,incoming:List<BankGeometry.Segment>):Pair<Float,Float>{
        val width=t.right-t.left
        var budget=1.38f*width
        var dx=paths.aimX;var dy=paths.aimY
        if(incoming.isNotEmpty()){
            for((i,seg) in incoming.withIndex()){
                if(i>0)budget*=.73f
                dx=seg.x2-seg.x1;dy=seg.y2-seg.y1
                budget-=hypot(dx,dy)
            }
        }else{
            val travel=hypot(paths.ghostX-paths.whiteX,paths.ghostY-paths.whiteY)
            if(travel.isFinite())budget-=travel
        }
        budget=max(0f,budget)
        val obj=paths.target?:return 0f to budget
        val norm=hypot(dx,dy)*hypot(obj.dx,obj.dy)
        val cosA=if(norm.isFinite()&&norm>.0001f)((dx*obj.dx+dy*obj.dy)/norm).coerceIn(0f,1f) else 1f
        return budget*.94f*cosA*cosA to budget*(1f-cosA*cosA)
    }

    private fun limited(line:AimLine,table:TableGeometry,balls:List<BallDot>,range:Float):Pair<Cut,Float>{
        val c=cut(BankGeometry.trace(line,table),balls,2*table.radius)
        var left=range.coerceAtLeast(0f)
        val parts=ArrayList<BankGeometry.Segment>()
        for((i,seg) in c.route.segments.withIndex()){
            val dx=seg.x2-seg.x1;val dy=seg.y2-seg.y1
            val length=hypot(dx,dy)
            if(i>0 || (i==0 && length>0f && (dx*line.dx+dy*line.dy)<.999f*length*hypot(line.dx,line.dy)))left*=.73f
            if(left<length || left<=0f){
                if(left>0f && length>0f)parts.add(seg.copy(x2=seg.x1+dx*left/length,y2=seg.y1+dy*left/length))
                return Cut(BankGeometry.Route(parts,false),null) to 0f
            }
            parts.add(seg)
            left-=length
        }
        return c to left
    }

    fun trace(line:AimLine,table:TableGeometry,balls:List<BallDot>,range:Float=(table.right-table.left)*1.38f,follow:Boolean=true):Prediction {
        val s=table.radius/14f
        val active=balls.filter { hypot(it.x-line.centerX,it.y-line.centerY)>table.radius*.90f }
        val from=line.copy(x=line.centerX,y=line.centerY)
        val (cut,energy)=limited(from,table,active,range)
        // Keep the original visual start when it lies before the first event.
        val segs=cut.route.segments.toMutableList()
        if(segs.isNotEmpty()){
            val first=segs[0];val dx=first.x2-first.x1;val dy=first.y2-first.y1
            val len=hypot(dx,dy)
            if(len>0.01f){
                val d=((line.x-first.x1)*dx+(line.y-first.y1)*dy)/len
                val lineNorm=hypot(line.dx,line.dy)
                val alignment=if(lineNorm>.001f)(dx*line.dx+dy*line.dy)/(len*lineNorm)else 0f
                // Never trim the reflected leg when a ball starts against the cushion.
                if(alignment>.999f&&d>0f&&d<len-3*s)segs[0]=first.copy(x1=first.x1+dx*d/len,y1=first.y1+dy*d/len)
            }
        }
        val primary=cut.route.copy(segments=segs)
        val hit=cut.hit?:return Prediction(primary,null)
        if(!follow)return Prediction(primary,null,hit)
        val chain=ArrayList<BankGeometry.Route>()
        val remaining=active.toMutableList()
        var current=cut
        var left=energy
        // Only follow transfer to the next stationary ball. Removing each hit
        // bounds the loop by the number of actual objects, including frozen clusters.
        while(remaining.isNotEmpty()){
            val ball=current.hit?:break
            if(!remaining.remove(ball))break
            val normal=(current.ux*current.nx+current.uy*current.ny).coerceIn(0f,1f)
            left*=.94f*normal*normal
            if(left<table.radius*.3f)break
            val (next,rest)=limited(AimLine(ball.x,ball.y,current.nx,current.ny),table,remaining,left)
            if(next.route.segments.isEmpty())break
            chain.add(if(next.route.pocket)next.route.copy(marginalPocket=true)else next.route)
            left=rest
            current=next
        }
        // Retain the first deflection for geometry checks, never fan it out on screen.
        val extra=chain.drop(1).toMutableList()
        val normal=(cut.ux*cut.nx+cut.uy*cut.ny).coerceIn(0f,1f)
        val tx=cut.ux-normal*cut.nx;val ty=cut.uy-normal*cut.ny
        val end=cut.route.segments.lastOrNull()
        if(end!=null&&hypot(tx,ty)>.14f){
            val tangent=limited(AimLine(end.x2,end.y2,tx,ty),table,active.filter{it!=hit},energy*(1-normal*normal)).first.route
            if(tangent.segments.isNotEmpty())extra.add(tangent)
        }
        return Prediction(primary,chain.firstOrNull(),hit,extra,chain)
    }

    private fun cut(route:BankGeometry.Route,balls:List<BallDot>,diameter:Float):Cut {
        val out=ArrayList<BankGeometry.Segment>()
        for(seg in route.segments){
            val vx=seg.x2-seg.x1;val vy=seg.y2-seg.y1
            val len=hypot(vx,vy)
            if(len<.001f)continue
            val dx=vx/len;val dy=vy/len
            var nearest=len;var hit:BallDot?=null
            for(b in balls){
                val bx=b.x-seg.x1;val by=b.y-seg.y1
                val d=ContactGeometry.entry(bx,by,dx,dy,diameter)?:continue
                if(d<=nearest&&(hit==null||d<nearest)){nearest=d;hit=b}
            }
            val b=hit
            if(b!=null){
                val x=seg.x1+dx*nearest;val y=seg.y1+dy*nearest
                out.add(seg.copy(x2=x,y2=y))
                val nx=b.x-x;val ny=b.y-y;val norm=hypot(nx,ny)
                if(norm>.001f && (nx*dx+ny*dy)/norm>0f)return Cut(BankGeometry.Route(out,false),b,nx/norm,ny/norm,dx,dy)
                return Cut(BankGeometry.Route(out,false),null)
            }
            out.add(seg)
        }
        return Cut(route,null)
    }
}


/** Experimental guideline-free mode. Reads the rendered cue shaft behind
 * the white ball and computes the first contact with equal-radius balls. */
internal object CueOnlyDetector {
    data class Result(val paths:AimPaths,val incoming:List<BankGeometry.Segment>)
    private data class Ray(val ball:BallDot,val angle:Double,val score:Double)

    fun find(p:IntArray,w:Int,h:Int,table:TableGeometry,balls:List<BallDot>):Result?{
        if(w<400||h<200||p.size!=w*h)return null
        val s=table.radius/14.0
        fun pix(x:Double,y:Double):Int?{
            val xx=x.roundToInt();val yy=y.roundToInt()
            return if(xx in 0 until w&&yy in 0 until h)p[yy*w+xx] else null
        }
        fun delta(a:Int,b:Int):Double=(abs((a shr 16 and 255)-(b shr 16 and 255))+
            abs((a shr 8 and 255)-(b shr 8 and 255))+abs((a and 255)-(b and 255)))/3.0
        fun white(c:Int):Boolean{
            val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
            return r>158&&g>150&&b>110&&abs(r-g)<45&&abs(g-b)<65
        }
        fun whiteScore(x:Double,y:Double):Double{
            var n=0;var good=0
            for(j in -2..2)for(i in -2..2)if(i*i+j*j<=5){
                val c=pix(x+i*4*s,y+j*4*s)?:continue
                n++;if(white(c))good++
            }
            return if(n>=18)good.toDouble()/n else 0.0
        }
        val candidates=ArrayList<BallDot>()
        for(b in balls)if(whiteScore(b.x.toDouble(),b.y.toDouble())>=.85)candidates.add(b)
        // A cue ball near a rail can be missed by the ordinary circle scan.
        val step=max(2,(5*s).roundToInt())
        for(y in table.top.roundToInt()..table.bottom.roundToInt() step step)
            for(x in table.left.roundToInt()..table.right.roundToInt() step step){
                val c=pix(x.toDouble(),y.toDouble())?:continue
                if(!white(c)||whiteScore(x.toDouble(),y.toDouble())<.96)continue
                if(candidates.any{hypot(it.x-x,it.y-y)<20*s})continue
                var sx=0.0;var sy=0.0;var n=0
                for(j in -14..14 step 2)for(i in -14..14 step 2){
                    val xx=x+i*s;val yy=y+j*s
                    val q=pix(xx,yy)?:continue
                    if(white(q)){sx+=xx;sy+=yy;n++}
                }
                if(n>=70)candidates.add(BallDot((sx/n).toFloat(),(sy/n).toFloat()))
            }
        if(candidates.isEmpty())return null
        // Hough line segments are geometric shaft candidates. Do not scan
        // arbitrary contrast rays: both edges of a real shaft must agree.
        val axes=CueAxisVision.detect(p,w,h,s)
        if(axes.isEmpty())return null
        fun wrap(a:Double)=atan2(sin(a),cos(a))
        fun score(ball:BallDot,a:Double):Double{
            val ux=cos(a);val uy=sin(a)
            var hits=0;var near=0;var run=0;var longest=0;var sum=0.0
            var first=-1;var last=-1;var total=0
            for(j in 0..52){
                val d=(20+j*4)*s
                val x=ball.x+ux*d;val y=ball.y+uy*d
                val c=pix(x,y)?:break
                var leftEdge=0.0;var rightEdge=0.0
                var leftWidth=0;var rightWidth=0
                for(k in 2..7){
                    val d0=k*s;val d1=(k+2)*s
                    val la=pix(x-uy*d0,y+ux*d0);val lb=pix(x-uy*d1,y+ux*d1)
                    val ra=pix(x+uy*d0,y-ux*d0);val rb=pix(x+uy*d1,y-ux*d1)
                    if(la!=null&&lb!=null){val e=delta(la,lb);if(e>leftEdge){leftEdge=e;leftWidth=k}}
                    if(ra!=null&&rb!=null){val e=delta(ra,rb);if(e>rightEdge){rightEdge=e;rightWidth=k}}
                }
                val l=pix(x-uy*9*s,y+ux*9*s)?:break
                val r=pix(x+uy*9*s,y-ux*9*s)?:break
                val v=min(delta(c,l),delta(c,r))
                // Validate a shaft using its cross-section and relative
                // edge strength, not the hue of the cue or the table.
                val localNoise=delta(l,r)
                val threshold=max(9.0,min(22.0,7.0+localNoise*.35))
                val width=leftWidth+rightWidth+2
                val symmetric=abs(leftWidth-rightWidth)<=3
                val on=min(leftEdge,rightEdge)>threshold &&
                    v>max(8.0,threshold*.7) && width in 6..16 && symmetric
                total++
                if(on){
                    hits++;run++;longest=max(longest,run)
                    if(first<0)first=j
                    last=j
                    sum+=min(100.0,min(leftEdge,rightEdge))
                    if(j<15)near++
                }else run=0
            }
            if(total<12||hits<10||near<3||first>10||last-first<14||longest<3||hits.toDouble()/(last-first+1)<.55)return 0.0
            return hits*2.0+near*2+longest+sum/100
        }
        var best:Ray?=null
        for(ball in candidates)for(axis in axes){
            val ax=axis.x1-ball.x;val ay=axis.y1-ball.y
            val bx=axis.x2-ball.x;val by=axis.y2-ball.y
            val vx=bx-ax;val vy=by-ay;val len=hypot(vx,vy)
            if(len<35*s)continue
            var ux=vx/len;var uy=vy/len
            if((ax+bx)*ux+(ay+by)*uy<0){ux=-ux;uy=-uy}
            val cross=abs(ax*uy-ay*ux)
            val start=min(ax*ux+ay*uy,bx*ux+by*uy)
            val end=max(ax*ux+ay*uy,bx*ux+by*uy)
            if(cross>9*s||start< -6*s||start>155*s||end<65*s)continue
            val a=atan2(uy,ux)
            for(k in -8..8){
                val angle=a+k*PI/1800
                val q=score(ball,angle)
                if(q>(best?.score?:0.0))best=Ray(ball,angle,q)
            }
        }
        val coarse=best?:return null
        var fine=coarse
        // Refine the angular maximum around a real line, not a full-circle guess.
        for(k in -12..12){
            val a=coarse.angle+k*PI/3600
            val q=score(coarse.ball,a)
            if(q>fine.score)fine=Ray(coarse.ball,a,q)
        }
        // The shaft points away from the shot, so reverse it.
        val wx=fine.ball.x;val wy=fine.ball.y
        val dx=-cos(fine.angle).toFloat();val dy=-sin(fine.angle).toFloat()
        val ray=BankGeometry.trace(AimLine(wx,wy,dx,dy),table)
        val obstacles=balls.filter{hypot(it.x-wx,it.y-wy)>table.radius*1.4f}
        val incoming=ArrayList<BankGeometry.Segment>()
        val diameter=2*table.radius
        for(seg in ray.segments){
            val vx=seg.x2-seg.x1;val vy=seg.y2-seg.y1
            val len=hypot(vx,vy)
            if(len<.001f)continue
            val ux=vx/len;val uy=vy/len
            var bestD=len;var hit:BallDot?=null
            for(b in obstacles){
                val bx=b.x-seg.x1;val by=b.y-seg.y1
                val d=ContactGeometry.entry(bx,by,ux,uy,diameter)?:continue
                if(d<bestD){bestD=d;hit=b}
            }
            val ball=hit
            if(ball==null){incoming.add(seg);continue}
            val gx=seg.x1+ux*bestD;val gy=seg.y1+uy*bestD
            incoming.add(seg.copy(x2=gx,y2=gy))
            val nx=ball.x-gx;val ny=ball.y-gy
            val n=hypot(nx,ny)
            if(n<.001f)return null
            val tx=nx/n;val ty=ny/n
            val target=AimLine(ball.x,ball.y,tx,ty)
            val dot=ux*tx+uy*ty
            val cx=ux-dot*tx;val cy=uy-dot*ty
            val speed=hypot(cx,cy)
            val cue=if(speed>.15f)AimLine(gx,gy,cx/speed,cy/speed)else null
            return Result(AimPaths(target,cue,gx,gy,wx,wy,dx,dy),incoming)
        }
        return Result(AimPaths(null,null,whiteX=wx,whiteY=wy,aimX=dx,aimY=dy),incoming)
    }
}


/** Hough-gradient circle proposals plus independent local RGB verification.
 * See OpenCV Hough Circle Transform documentation. No global cloth hue
 * requirement and no need to classify the ball's number or stripe pattern.
 */
internal object CircleVision {
    private val dirs=Array(32){i->Pair(cos(i*PI/16),sin(i*PI/16))}
    private val ready:Boolean by lazy {
        try { OpenCVLoader.initLocal() }
        catch(e:Throwable){android.util.Log.w("LineExtender","OpenCV unavailable",e);false}
    }
    fun valid(p:IntArray,w:Int,h:Int,x:Double,y:Double,s:Double):Boolean {
        fun pixel(ux:Double,uy:Double,r:Double):Int? {
            val xx=(x+ux*r*s).roundToInt();val yy=(y+uy*r*s).roundToInt()
            return if(xx in 0 until w&&yy in 0 until h)p[yy*w+xx] else null
        }
        fun diff(a:Int,b:Int):Int =
            (abs((a shr 16 and 255)-(b shr 16 and 255))+
             abs((a shr 8 and 255)-(b shr 8 and 255))+
             abs((a and 255)-(b and 255)))/3
        val outside=dirs.mapNotNull{(ux,uy)->pixel(ux,uy,19.0)}
        if(outside.size<24)return false
        fun med(shift:Int)=outside.map{it shr shift and 255}.sorted()[outside.size/2]
        val bg=(med(16) shl 16) or (med(8) shl 8) or med(0)
        var interior=0;var edges=0;var valid=0
        for((ux,uy) in dirs){
            val inside=pixel(ux,uy,7.0)?:continue
            val a=pixel(ux,uy,10.0)?:continue
            val b=pixel(ux,uy,17.0)?:continue
            valid++
            if(diff(inside,bg)>16)interior++
            if(diff(a,b)>16)edges++
        }
        // Keep the solid-interior requirement; adjacent balls and rail edges
        // can remove a quarter of the visible circular perimeter.
        return valid>=24&&interior>=valid*.75&&edges>=valid*.53
    }
    fun detect(p:IntArray,w:Int,h:Int,table:TableGeometry):List<BallDot> {
        if(!ready)return emptyList()
        val s=table.radius/14.0
        val left=(table.left-table.radius-8*s).roundToInt().coerceIn(0,w-1)
        val right=(table.right+table.radius+8*s).roundToInt().coerceIn(left+1,w)
        val top=(table.top-table.radius-8*s).roundToInt().coerceIn(0,h-1)
        val bottom=(table.bottom+table.radius+8*s).roundToInt().coerceIn(top+1,h)
        val width=right-left;val height=bottom-top
        if(width<100||height<60)return emptyList()
        val gray=Mat(height,width,CvType.CV_8UC1)
        val blurred=Mat();val circles=Mat()
        try{
            val bytes=ByteArray(width*height)
            var n=0
            for(y in top until bottom)for(x in left until right){
                val c=p[y*w+x]
                bytes[n++]=((77*(c shr 16 and 255)+150*(c shr 8 and 255)+29*(c and 255)) shr 8).toByte()
            }
            gray.put(0,0,bytes)
            val kernel=max(3,(5*s).roundToInt() or 1).toDouble()
            Imgproc.GaussianBlur(gray,blurred,Size(kernel,kernel),.8*s)
            Imgproc.HoughCircles(blurred,circles,Imgproc.HOUGH_GRADIENT,1.0,23*s,65.0,18.0,
                max(3,(11*s).roundToInt()),max(4,(16*s).roundToInt()))
            val result=ArrayList<BallDot>()
            for(i in 0 until circles.cols()){
                val c=circles.get(0,i)?:continue
                if(c.size<3)continue
                val x=c[0]+left;val y=c[1]+top
                if((x<table.left-3*s||x>table.right+3*s||y<table.top-3*s||y>table.bottom+3*s)&&
                    table.pockets.none{hypot(x-it.first,y-it.second)<42*s})continue
                if(!valid(p,w,h,x,y,s))continue
                val refined=RadialCentre.refine(p,w,h,x,y,table.radius.toDouble())
                val cx=refined?.first?:x;val cy=refined?.second?:y
                if(result.none{hypot(it.x-cx,it.y-cy)<23*s})result.add(BallDot(cx.toFloat(),cy.toFloat()))
                if(result.size==16)break
            }
            return result
        }catch(e:Exception){
            android.util.Log.w("LineExtender","Circle scan fallback",e)
            return emptyList()
        }finally{gray.release();blurred.release();circles.release()}
    }
}


/** Canny + probabilistic Hough shaft proposals. The ray scorer independently
 * verifies paired edges and the connection to the cue ball. */
internal object CueAxisVision {
    data class Axis(val x1:Double,val y1:Double,val x2:Double,val y2:Double)
    private val ready:Boolean by lazy { try { OpenCVLoader.initLocal() } catch(e:Throwable){false} }
    fun detect(p:IntArray,w:Int,h:Int,s:Double):List<Axis>{
        if(!ready)return emptyList()
        val gray=Mat(h,w,CvType.CV_8UC1);val edges=Mat();val lines=Mat();val channelEdges=Mat()
        try{
            val bytes=ByteArray(p.size)
            // Equal-luminance colours may still have strong channel boundaries.
            // Merge gradients from all three channels. No cloth or shaft palette.
            for(shift in intArrayOf(16,8,0)){
                for(i in p.indices)bytes[i]=(p[i] shr shift and 255).toByte()
                gray.put(0,0,bytes)
                Imgproc.Canny(gray,channelEdges,22.0,65.0)
                if(edges.empty())channelEdges.copyTo(edges) else Core.bitwise_or(edges,channelEdges,edges)
            }
            Imgproc.HoughLinesP(edges,lines,1.0,PI/720,max(18,(28*s).roundToInt()),35*s,12*s)
            val out=ArrayList<Axis>()
            for(i in 0 until lines.rows()){
                val v=lines.get(i,0)?:continue
                if(v.size>=4)out.add(Axis(v[0],v[1],v[2],v[3]))
            }
            return out.sortedByDescending{hypot(it.x2-it.x1,it.y2-it.y1)}.take(180)
        }catch(e:Exception){return emptyList()}
        finally{gray.release();edges.release();lines.release();channelEdges.release()}
    }
}


/** Local ball interior signatures; no table colour assumptions. */
internal object SceneStability {
    private val offsets=arrayOf(0f to 0f,-.48f to 0f,.48f to 0f,0f to -.48f,0f to .48f,
        -.34f to -.34f,.34f to -.34f,-.34f to .34f,.34f to .34f)
    fun sample(p:IntArray,w:Int,h:Int,b:BallDot,radius:Float):IntArray =
        IntArray(offsets.size){i->
            val x=(b.x+offsets[i].first*radius).roundToInt().coerceIn(0,w-1)
            val y=(b.y+offsets[i].second*radius).roundToInt().coerceIn(0,h-1)
            p[y*w+x]
        }
    fun changed(old:IntArray,new:IntArray):Boolean{
        if(old.size!=9||new.size!=9)return true
        var different=0
        for(i in old.indices){
            val a=old[i];val b=new[i]
            val delta=(abs((a shr 16 and 255)-(b shr 16 and 255))+
                abs((a shr 8 and 255)-(b shr 8 and 255))+
                abs((a and 255)-(b and 255)))/3
            if(delta>30)different++
        }
        return different>=5
    }
    fun sameTable(a:TableGeometry,b:TableGeometry):Boolean{
        val e=a.radius*.16f
        return abs(a.left-b.left)<=e&&abs(a.right-b.right)<=e&&
            abs(a.top-b.top)<=e&&abs(a.bottom-b.bottom)<=e&&abs(a.radius-b.radius)<=e
            &&a.pockets.size==b.pockets.size&&a.pockets.indices.all{
                hypot(a.pockets[it].first-b.pockets[it].first,a.pockets[it].second-b.pockets[it].second)<=e
            }
    }
}
