package com.example.poolaimassist

import kotlin.math.*
import java.util.concurrent.Executors
import com.example.poolaimassist.TrainingEngine.V
import com.example.poolaimassist.TrainingEngine.Ball

/** Read-only connection from a captured table to the standalone physics model.
 * No input injection; rule eligibility is explicitly selected by the user.
 */
internal object LiveScene {
    data class Mapping(val table:TableGeometry){
        val sx=(TrainingEngine.W-2*TrainingEngine.R)/(table.right-table.left)
        val sy=(TrainingEngine.H-2*TrainingEngine.R)/(table.bottom-table.top)
        fun toModel(x:Float,y:Float)=V(TrainingEngine.R+(x-table.left)*sx,TrainingEngine.R+(y-table.top)*sy)
        fun toScreen(v:V)=V(table.left+(v.x-TrainingEngine.R)/sx,table.top+(v.y-TrainingEngine.R)/sy)
    }
    data class Scene(val map:Mapping,val balls:List<Ball>,val allowed:Set<Int>,val nine:Boolean=false){
        fun matches(other:Scene):Boolean{
            if(nine!=other.nine||allowed!=other.allowed||balls.size!=other.balls.size)return false
            if(!SceneStability.sameTable(map.table,other.map.table))return false
            return balls.zip(other.balls).all{(a,b)->a.id==b.id&&(a.p-b.p).len()<=3.0}
        }
    }
    // 0 open table, 1 solids, 2 stripes, 3 black only. This is a
    // rule selection, not a claim that HUD/turn state has been recognized.
    fun capture(p:IntArray,w:Int,h:Int,t:TableGeometry,balls:List<BallDot>,paths:AimPaths,group:Int,lowest:Int?=null):Scene?{
        if(!paths.whiteX.isFinite()||!paths.whiteY.isFinite()||t.radius<=0||p.size!=w*h)return null
        if(group !in 0..4||(group==4&&(lowest==null||lowest !in 1..9)))return null
        val map=Mapping(t)
        if(!map.sx.isFinite()||!map.sy.isFinite()||abs(map.sx/map.sy-1)>.08)return null
        if(abs(t.radius*(map.sx+map.sy)/2-TrainingEngine.R)>2.0)return null
        fun inTable(x:Float,y:Float)=x>=t.left-2&&x<=t.right+2&&y>=t.top-2&&y<=t.bottom+2
        if(!inTable(paths.whiteX,paths.whiteY))return null
        val white=map.toModel(paths.whiteX,paths.whiteY)
        val result=mutableListOf(Ball(0,white))
        val allowed=linkedSetOf<Int>()
        var id=1
        var blackSeen=false
        val ordered=balls.sortedWith(compareBy<BallDot>{it.x}.thenBy{it.y})
        for(b in ordered){
            if(!inTable(b.x,b.y)||hypot(b.x-paths.whiteX,b.y-paths.whiteY)<t.radius*1.4f)continue
            if(paths.ghostX.isFinite()&&hypot(b.x-paths.ghostX,b.y-paths.ghostY)<t.radius*1.4f)continue
            val v=map.toModel(b.x,b.y)
            if(result.any{(it.p-v).len()<2*TrainingEngine.R-1.5})return null
            var dark=0;var whiteCount=0;var saturated=0;var total=0
            var rs=0.0;var gs=0.0;var bs=0.0
            for(j in -7..7)for(i in -7..7){
                if(i*i+j*j>49)continue
                val x=(b.x+i*t.radius/10).roundToInt()
                val y=(b.y+j*t.radius/10).roundToInt()
                if(x !in 0 until w||y !in 0 until h)continue
                val c=p[y*w+x];val r=c shr 16 and 255;val g=c shr 8 and 255;val bl=c and 255
                val mx=maxOf(r,g,bl);val mn=minOf(r,g,bl)
                total++
                if(mx<65)dark++
                if(mn>145&&mx-mn<55)whiteCount++
                if(mx>65&&mx-mn>45){saturated++;rs+=r;gs+=g;bs+=bl}
            }
            if(total<80)return null
            val black=dark>total*.58&&saturated<total*.18
            if(black&&blackSeen)return null
            if(black)blackSeen=true
            val uncertain=!black&&saturated<total*.20
            if(id==8)id++
            val n=if(black)8 else id++
            result.add(Ball(n,v))
            var outerWhite=0;var outerTotal=0
            for(j in -9..9)for(i in -9..9){
                if(i*i+j*j !in 25..81)continue
                val x=(b.x+i*t.radius/10).roundToInt()
                val y=(b.y+j*t.radius/10).roundToInt()
                if(x !in 0 until w||y !in 0 until h)continue
                val c=p[y*w+x];val r=c shr 16 and 255;val g=c shr 8 and 255;val bl=c and 255
                val hi=maxOf(r,g,bl);val lo=minOf(r,g,bl)
                outerTotal++
                if(lo>135&&hi-lo<60)outerWhite++
            }
            if(outerTotal==0)return null
            val evidence=BallGroupEvidence.classify(whiteCount.toDouble()/total,
                outerWhite.toDouble()/outerTotal,saturated.toDouble()/total)
            val stripe=evidence==BallGroupEvidence.Group.STRIPE
            val solid=evidence==BallGroupEvidence.Group.SOLID
            val number=if(black)8 else if(saturated>0)MatchVisuals.number(rs/saturated,gs/saturated,bs/saturated,whiteCount.toDouble()/total) else null
            if(if(group==4)number==lowest else !uncertain&&when(group){0->!black;1->!black&&solid;2->!black&&stripe;else->black})allowed.add(n)
        }
        if(result.size<2||allowed.isEmpty()||(group==4&&allowed.size!=1))return null
        return Scene(map,result,allowed,group==4)
    }
}

/** A single bounded worker. Plans are discarded immediately after scene changes. */
internal class LivePlanner {
    data class Plan(val shot:TrainingEngine.Shot,val segments:List<BankGeometry.Segment>,val scene:LiveScene.Scene)
    private val worker=Executors.newSingleThreadExecutor()
    private var task:java.util.concurrent.Future<*>?=null
    private var scene:LiveScene.Scene?=null
    private var since=0L
    private var generation=0
    private var attempted=false
    private var attempts=0
    private var retryAt=0L
    private var plan:Plan?=null
    @Volatile var status="Plan: masa bekleniyor"
        private set
    @Synchronized fun offer(next:LiveScene.Scene?,now:Long):Plan?{
        if(next==null){clear();return null}
        val old=scene
        if(old==null||!old.matches(next)){
            clear();scene=next;since=now;return null
        }
        if(attempted&&plan==null&&task?.isDone==true&&attempts<2&&now>=retryAt){attempted=false}
        if(!attempted&&now-since>=220L){
            attempted=true;attempts++;retryAt=now+1500L;status="Plan: hesaplama $attempts/2"
            val g=generation
            task=worker.submit{
                val shot=TrainingEngine.choose(old.balls,1200L,allowed=old.allowed,allowSpin=false,nine=old.nine)
                    ?:TrainingEngine.safety(old.balls,old.allowed,600L)
                val computed=shot?.let{
                    val r=TrainingEngine.simulate(old.balls,it.direction,it.power,true,spin=it.spin)
                    if(!r.settled||r.firstHit!=it.first||r.pots.containsKey(0))null
                    else if(it.pocket>=0&&r.pots[it.target]!=it.pocket)null
                    else if(!old.nine&&it.target!=8&&r.pots.containsKey(8))null
                    else if(it.pocket<0&&r.pots.isNotEmpty())null
                    else {
                        val segments=ArrayList<BankGeometry.Segment>()
                        val ids=setOf(0,it.first,it.target)
                        for(id in ids){
                            var previous:V?=null
                            for(frame in r.frames){
                                val b=frame.firstOrNull{ball->ball.id==id}?:break
                                val point=old.map.toScreen(b.p)
                                val a=previous
                                if(a==null||hypot(point.x-a.x,point.y-a.y)>=5.0){
                                    if(a!=null)segments.add(BankGeometry.Segment(a.x.toFloat(),a.y.toFloat(),point.x.toFloat(),point.y.toFloat()))
                                    previous=point
                                }
                            }
                        }
                        Plan(it,segments,old)
                    }
                }
                synchronized(this){if(g==generation){plan=computed;status=if(computed==null)"Plan: dogrulanmis vurus yok ($attempts/2)" else "Plan: hazir"}}
            }
        }
        return plan
    }
    @Synchronized fun clear(){
        if(scene==null&&!attempted)return
        generation++;task?.cancel(true);task=null;scene=null;plan=null;attempted=false;attempts=0;retryAt=0L;status="Plan: masa bekleniyor"
    }
    @Synchronized fun close(){clear();worker.shutdownNow()}
}
