package com.example.poolaimassist

import kotlin.math.*

/** Experimental calibrated-screen control. A completed Android gesture does
 * not imply game acceptance; the next visible aim must be measured again.
 */
internal class MatchTouchController {
    data class Observation(val plan:LivePlanner.Plan,val paths:AimPaths,
        val table:TableGeometry,val scene:LiveScene.Scene,val sx:Float,val sy:Float,
        val w:Int,val h:Int,val now:Long,val ownTurn:Boolean,val knownOtherTurn:Boolean=false,val slider:MatchVisuals.Slider?=null,val pocketMarks:List<Int> = emptyList(),val wheel:FineAim.Wheel?=null)
    private enum class Phase { IDLE,CALL,AIM,WAIT,SHOT }
    @Volatile private var enabled=false
    @Volatile private var generation=0
    @Volatile private var observation:Observation?=null
    private var phase=Phase.IDLE
    private var busy=false
    private var called=false
    private var calledRule:ShotChecklist.CallRule?=null
    private var callBefore:List<Int>?=null
    private var callDeadline=0L
    private var stableAim=0
    private var corrections=0
    private var previousError:Double?=null
    private var previousStep=0.0
    private var gain=1.0
    private var fine=FineAim.Response()
    private var fineError:Double?=null
    private var finePixels=0.0
    private var resumeAt=0L
    private val shotCycle=ShotCycle()
    private var shotAt=0L
    private var shotScene:LiveScene.Scene?=null
    private var plan:LivePlanner.Plan?=null
    @Volatile var status="Oto: kapali"
        private set
    @Volatile var lastFailure:String?=null
        private set
    @Synchronized fun arm(on:Boolean){
        generation++;enabled=on;reset()
        if(on)lastFailure=null
        status=if(on)"Oto: masa bekleniyor" else "Oto: kapali"
    }
    private fun fail(reason:String){
        arm(false);lastFailure=reason;status=reason
    }
    @Synchronized fun isArmed()=enabled
    @Synchronized fun invalidate(){
        observation=null;stableAim=0
        if(!busy&&phase!=Phase.WAIT&&phase!=Phase.SHOT){generation++;phase=Phase.IDLE;plan=null;called=false;calledRule=null;callBefore=null}
    }
    private fun reset(){
        observation=null;phase=Phase.IDLE;busy=false;plan=null;called=false;calledRule=null;callBefore=null;callDeadline=0L
        stableAim=0;corrections=0;previousError=null;previousStep=0.0;gain=1.0;fine=FineAim.Response();fineError=null;finePixels=0.0
        resumeAt=0L;shotScene=null;shotCycle.clear()
    }
    @Synchronized private fun permitted(g:Int,old:Observation):Boolean{
        val latest=observation?:return false
        return enabled&&g==generation&&latest.ownTurn&&
            android.os.SystemClock.elapsedRealtime()-latest.now<=450L&&
            latest.plan===old.plan&&old.scene.matches(latest.scene)
    }
    @Synchronized fun update(o:Observation?,rule:ShotChecklist.CallRule){
        if(!enabled)return
        observation=o
        if(phase==Phase.WAIT){
            val now=o?.now?:android.os.SystemClock.elapsedRealtime()
            when(shotCycle.observe(now,if(o?.ownTurn==true)true else if(o?.knownOtherTurn==true)false else null,o!=null&&shotScene?.matches(o.scene)==false,o!=null)){
                ShotCycle.Decision.READY->{reset();status="Oto: yeni masa"}
                ShotCycle.Decision.TIMEOUT->{fail("Oto: vurus dogrulanamadi")}
                ShotCycle.Decision.WAIT->{status="Oto: vurus sonucu bekleniyor"}
            }
            return
        }
        if(o==null||!o.ownTurn){invalidate();status="Oto: sira/masa belirsiz";return}
        val transport=PoolTouchService.current
        if(transport==null){status="Oto: erisilebilirlik izni gerekli";return}
        if(phase==Phase.SHOT&&busy)return
        if(plan!==o.plan){
            if(busy)return
            plan=o.plan;called=false;callBefore=null;callDeadline=0L;corrections=0;stableAim=0;previousError=null;gain=1.0;fineError=null;phase=Phase.CALL
        }
        if(busy||o.now<resumeAt)return
        if(calledRule!=rule){called=false;calledRule=rule;callBefore=null;stableAim=0}
        if(o.plan.shot.spin!=TrainingEngine.Spin()){fail("Oto: falso desteklenmiyor");return}
        if(!called&&ShotChecklist.needsCall(rule,o.plan.shot.target,o.plan.shot.pocket)){
            val before=callBefore
            if(before!=null){
                if(MatchVisuals.confirmed(before,o.pocketMarks,o.plan.shot.pocket)){
                    called=true;phase=Phase.AIM
                }else{
                    if(o.now>=callDeadline){fail("Oto: cep secimi dogrulanamadi")}
                    else status="Oto: cep dogrulaniyor"
                    return
                }
            }else{
                val p=ShotChecklist.pocket(o.table,o.plan.shot.pocket)?:return
                if(o.pocketMarks.size!=6)return
                callBefore=o.pocketMarks.toList()
                send(transport,o,listOf(Pair(p.first*o.sx,p.second*o.sy)),90L){
                    phase=Phase.CALL;resumeAt=android.os.SystemClock.elapsedRealtime()+280
                    callDeadline=resumeAt+1700
                }
                status="Oto: cep seciliyor";return
            }
        }
        phase=Phase.AIM
        val error=ShotChecklist.angleError(o.paths,o.plan)
        if(error==null){stableAim=0;status="Oto: aci olculuyor";return}
        fineError?.let{fine.observe(it,error,finePixels)}
        fineError=null
        val prev=previousError
        if(prev!=null&&abs(previousStep)>.15){
            val actual=ShotChecklist.difference(TrainingEngine.V(cos(Math.toRadians(error)),sin(Math.toRadians(error))),
                TrainingEngine.V(cos(Math.toRadians(prev)),sin(Math.toRadians(prev))))
            if(abs(actual)>.08)gain=(actual/previousStep).coerceIn(-4.0,4.0).let{if(abs(it)<.12)gain else it}
            previousError=null
        }
        if(abs(error)>.25){
            stableAim=0
            if(corrections++>=22){fail("Oto: aci kalibrasyonu basarisiz");return}
            val wheel=o.wheel
            if(wheel!=null&&abs(error)<=8.0&&fine.misses<3){
                val drag=fine.pixels(error)*o.w/1536.0
                val path=wheel.stroke(drag)
                finePixels=(path.last().second-path.first().second)*1536.0/o.w
                fineError=error
                send(transport,o,path.map{Pair(it.first*o.sx,it.second*o.sy)},160L){
                    resumeAt=android.os.SystemClock.elapsedRealtime()+120
                }
                status="Oto: ince nisan ayari";return
            }
            val direction=ShotChecklist.screenDirection(o.paths)?:return
            val theta=atan2(direction.y,direction.x)
            val radius=90.0*o.w/1536.0
            val start=theta+PI
            val step=(error/gain).coerceIn(-30.0,30.0)
            val arc=(0..8).map{i->
                val a=start+Math.toRadians(step)*i/8
                Pair(((o.paths.whiteX+cos(a)*radius)*o.sx).toFloat(),
                    ((o.paths.whiteY+sin(a)*radius)*o.sy).toFloat())
            }
            if(arc.any{it.first<o.table.left*o.sx||it.first>o.table.right*o.sx||
                    it.second<o.table.top*o.sy||it.second>o.table.bottom*o.sy}){
                // Use the opposite arc when the cue ball is close to a rail.
                val other=(0..8).map{i->
                    val a=start+PI+Math.toRadians(step)*i/8
                    Pair(((o.paths.whiteX+cos(a)*radius)*o.sx).toFloat(),
                        ((o.paths.whiteY+sin(a)*radius)*o.sy).toFloat())
                }
                if(other.any{it.first<o.table.left*o.sx||it.first>o.table.right*o.sx||
                        it.second<o.table.top*o.sy||it.second>o.table.bottom*o.sy}){
                    fail("Oto: guvenli aci hareketi yok");return
                }
                previousError=error;previousStep=step
                send(transport,o,other,180L){resumeAt=android.os.SystemClock.elapsedRealtime()+180}
            }else{
                previousError=error;previousStep=step
                send(transport,o,arc,180L){resumeAt=android.os.SystemClock.elapsedRealtime()+180}
            }
            status="Oto: aci duzeltiliyor";return
        }
        if(++stableAim<3){status="Oto: aci dogrulaniyor";return}
        // Screen-relative provisional slider endpoints from supplied 1536x691
        // screenshots. These are NOT a measured power-to-speed calibration.
        val slider=o.slider
        if(slider==null){stableAim=0;status="Oto: guc cubugu gorunmuyor";return}
        val points=slider.stroke(o.plan.shot.power).map{Pair(it.first*o.sx,it.second*o.sy)}
        phase=Phase.SHOT
        send(transport,o,points,360L){
            phase=Phase.WAIT;shotAt=android.os.SystemClock.elapsedRealtime();shotScene=o.scene;shotCycle.start(shotAt)
            status="Oto: vurus sonucu bekleniyor"
        }
    }
    private fun send(t:PoolTouchService,o:Observation,points:List<Pair<Float,Float>>,ms:Long,next:()->Unit){
        val g=generation;busy=true
        t.gesture(points,ms,{permitted(g,o)}){ok->
            synchronized(this){
                if(g==generation){busy=false;if(ok)next()else{fail("Oto: dokunma reddedildi / eski kare")}}
            }
        }
    }
    companion object {
        /** Conservative green timer-frame check for the supplied 8-ball layout.
         * Other HUD layouts must be calibrated separately. */
        fun ownTurn(p:IntArray,w:Int,h:Int):Boolean{
            if(p.size!=w*h||abs(w.toDouble()/h-1536.0/691)>.12)return false
            fun green(x:Float,y:Float):Boolean{
                val i=(x*w/1536).roundToInt().coerceIn(0,w-1)
                val j=(y*h/691).roundToInt().coerceIn(0,h-1)
                val c=p[j*w+i];val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                return g>150&&g-r>75&&g-b>75
            }
            fun frame(left:Float):Int{
                var n=0
                for(i in 0..11){
                    val d=i*5f
                    if((18..24).any{green(left+d,it.toFloat())})n++
                    if((90..97).any{green(left+d,it.toFloat())})n++
                    if((-3..3).any{green(left+it,26+d)})n++
                    if((-3..3).any{green(left+74+it,26+d)})n++
                }
                return n
            }
            return frame(623f)>=10&&frame(839f)<8
        }
    }
}
