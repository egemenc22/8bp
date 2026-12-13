package com.example.poolaimassist

import kotlin.math.*

/** Standalone training physics. Parameters are illustrative, not Miniclip calibration. */
internal object TrainingEngine {
    const val W=900.0
    const val H=450.0
    const val R=14.0
    const val DT=1.0/240.0
    private const val FRICTION=100.0
    private const val CUSHION=.85
    private const val SPEED=1200.0
    data class V(val x:Double,val y:Double){
        operator fun plus(o:V)=V(x+o.x,y+o.y)
        operator fun minus(o:V)=V(x-o.x,y-o.y)
        operator fun times(k:Double)=V(x*k,y*k)
        fun dot(o:V)=x*o.x+y*o.y
        fun len()=hypot(x,y)
        fun unit():V?=len().let{if(it<1e-8)null else this*(1/it)}
    }
    data class Ball(val id:Int,val p:V)
    data class Shot(val kind:String,val first:Int,val target:Int,val pocket:Int,
        val direction:V,val power:Int,val path:List<V>,val score:Double)
    data class Result(val balls:List<Ball>,val pots:Map<Int,Int>,val firstHit:Int?,
        val frames:List<List<Ball>>,val settled:Boolean)
    private data class Body(val id:Int,var p:V,var v:V=V(0.0,0.0),var active:Boolean=true)
    val pockets=listOf(V(R,R),V(W/2,R),V(W-R,R),V(R,H-R),V(W/2,H-R),V(W-R,H-R))
    private fun inside(v:V)=v.x in R..W-R&&v.y in R..H-R
    private fun distance(p:V,a:V,b:V):Double{
        val d=b-a;val l=d.dot(d)
        return if(l<1e-8)(p-a).len() else (p-(a+d*((p-a).dot(d)/l).coerceIn(0.0,1.0))).len()
    }
    private fun clear(path:List<V>,balls:List<Ball>,ignore:Set<Int>)=
        path.zipWithNext().all{(a,b)->balls.all{it.id in ignore||distance(it.p,a,b)>=2*R+.4}}
    private fun bank(a:V,b:V,wall:Int):V?{
        val horizontal=wall>=2
        val edge=when(wall){0,2->R;1->W-R;else->H-R}
        val image=if(horizontal)V(b.x,edge-(b.y-edge)/CUSHION)
            else V(edge-(b.x-edge)/CUSHION,b.y)
        val d=image-a
        val normal=if(horizontal)d.y else d.x
        if(abs(normal)<1e-8)return null
        val t=(edge-(if(horizontal)a.y else a.x))/normal
        if(t<=.001||t>=.999)return null
        val p=a+d*t
        val q=if(horizontal)V(p.x,edge)else V(edge,p.y)
        if(!inside(q)||pockets.any{(it-q).len()<2.3*R})return null
        return q
    }
    fun simulate(balls:List<Ball>,direction:V,power:Int,record:Boolean=false,deadlineNanos:Long=Long.MAX_VALUE,expectedFirst:Int?=null):Result{
        val bodies=balls.map{Body(it.id,it.p)}
        val cue=bodies.firstOrNull{it.id==0}
        val dir=direction.unit()
        if(cue==null||dir==null||power !in 1..100)
            return Result(balls,emptyMap(),null,emptyList(),true)
        cue.v=dir*(SPEED*power/100.0)
        val pots=linkedMapOf<Int,Int>()
        val frames=ArrayList<List<Ball>>()
        var firstHit:Int?=null
        fun snapshot()=bodies.filter{it.active}.map{Ball(it.id,it.p)}
        if(record)frames.add(snapshot())
        var settled=false
        for(tick in 0 until 3600){
            if(tick%32==0&&(Thread.currentThread().isInterrupted||System.nanoTime()>=deadlineNanos))break
            for(b in bodies){
                if(!b.active||(b.v.x==0.0&&b.v.y==0.0))continue
                b.p=b.p+b.v*DT
                val speed=b.v.len()
                b.v=if(speed<=FRICTION*DT)V(0.0,0.0)else b.v*(1-FRICTION*DT/speed)
                val hitX=b.p.x<R||b.p.x>W-R
                val hitY=b.p.y<R||b.p.y>H-R
                if(hitX||hitY){
                    val at=V(b.p.x.coerceIn(R,W-R),b.p.y.coerceIn(R,H-R))
                    val pocket=pockets.indices.minByOrNull{(at-pockets[it]).len()}!!
                    val mouth=if(pocket==1||pocket==4)17.0 else 19.0
                    if((at-pockets[pocket]).len()<=mouth){
                        b.active=false;pots[b.id]=pocket;continue
                    }
                    b.p=at
                    b.v=V(if(hitX)-b.v.x*CUSHION else b.v.x,if(hitY)-b.v.y*CUSHION else b.v.y)
                }
            }
            repeat(2){
                for(i in bodies.indices)for(j in i+1 until bodies.size){
                    val a=bodies[i];val b=bodies[j]
                    if(!a.active||!b.active)continue
                    val dx=b.p.x-a.p.x;val dy=b.p.y-a.p.y
                    val squared=dx*dx+dy*dy
                    if(squared>=4*R*R||squared<1e-16)continue
                    val delta=V(dx,dy);val d=sqrt(squared)
                    val n=delta*(1/d)
                    val approach=(a.v-b.v).dot(n)
                    val correction=n*((2*R-d)*.5)
                    fun clamp(v:V)=V(v.x.coerceIn(R,W-R),v.y.coerceIn(R,H-R))
                    a.p=clamp(a.p-correction);b.p=clamp(b.p+correction)
                    if(approach>0){
                        if(firstHit==null&&(a.id==0||b.id==0))firstHit=if(a.id==0)b.id else a.id
                        val impulse=n*(approach*.985)
                        a.v=a.v-impulse;b.v=b.v+impulse
                    }
                }
            }
            if(expectedFirst!=null&&(pots.containsKey(0)||(firstHit!=null&&firstHit!=expectedFirst)))break
            if(record&&tick%8==7)frames.add(snapshot())
            if(bodies.none{it.active&&it.v.len()>.01}){settled=true;break}
        }
        val end=snapshot()
        if(record)frames.add(end)
        return Result(end,pots,firstHit,frames,settled)
    }

    fun choose(balls:List<Ball>,budgetMs:Long=1200L):Shot?{
        if(budgetMs<=0)return null
        val deadline=System.nanoTime()+budgetMs.coerceAtMost(5000L)*1_000_000L
        fun expired()=Thread.currentThread().isInterrupted||System.nanoTime()>=deadline
        val cue=balls.firstOrNull{it.id==0}?:return null
        val objects=balls.filter{it.id!=0}
        val legal=if(objects.any{it.id!=8})objects.filter{it.id!=8}else objects
        val candidates=ArrayList<Shot>()
        fun propose(first:Ball,target:Ball,pi:Int,path:List<V>,tail:List<V>,kind:String){
            val out=(path[1]-first.p).unit()?:return
            val ghost=first.p-out*(2*R)
            if(!inside(ghost))return
            val dir=(ghost-cue.p).unit()?:return
            var transfer=dir.dot(out)
            if(transfer<.25)return
            if(!clear(listOf(cue.p,ghost),balls,setOf(0,first.id)))return
            if(!clear(path,balls,setOf(0,first.id,target.id)))return
            if(first.id!=target.id){
                val tailDir=(tail[1]-tail[0]).unit()?:return
                val pathDir=(path.last()-path[path.lastIndex-1]).unit()?:return
                val t=pathDir.dot(tailDir)
                if(t<.3||!clear(tail,balls,setOf(0,first.id,target.id)))return
                transfer*=t
            }
            val objectTravel=path.zipWithNext().sumOf{(a,b)->(b-a).len()}+
                tail.zipWithNext().sumOf{(a,b)->(b-a).len()}
            val cueTravel=(ghost-cue.p).len()
            val speed=sqrt(2*FRICTION*(cueTravel+objectTravel/(transfer*transfer)))
            val power=if(kind=="Bant")100 else (speed/SPEED*100+8).roundToInt().coerceIn(20,100)
            val rank=transfer*100-(cueTravel+objectTravel)*.025-(if(kind=="Bant")12 else if(kind=="Kombinasyon")18 else 0)
            candidates.add(Shot(kind,first.id,target.id,pi,dir,power,listOf(cue.p,ghost)+path+tail,rank))
        }
        for(first in legal)for((pi,pocket) in pockets.withIndex()){
            if(expired())return null
            if((pocket-first.p).len()<R)continue
            propose(first,first,pi,listOf(first.p,pocket),emptyList(),"Düz")
            for(wall in 0..3){
                val q=bank(first.p,pocket,wall)?:continue
                propose(first,first,pi,listOf(first.p,q,pocket),emptyList(),"Bant")
            }
            for(target in legal.filter{it.id!=first.id}){
                val d=(pocket-target.p).unit()?:continue
                val hit=target.p-d*(2*R)
                if(!inside(hit)||(hit-first.p).len()<1)continue
                propose(first,target,pi,listOf(first.p,hit),listOf(target.p,pocket),"Kombinasyon")
            }
        }
        // Breadth before depth: try each promising baseline before spending
        // time on small offsets. Return the best validated shot at the deadline.
        val ranked=candidates.sortedByDescending{it.score}.take(24)
        var best:Shot?=null
        var attempts=0
        fun check(c:Shot,power:Int,offset:Double){
            if(expired()||attempts>=96)return
            attempts++
            val theta=atan2(c.direction.y,c.direction.x)+offset
            val d=V(cos(theta),sin(theta))
            val r=simulate(balls,d,power,deadlineNanos=deadline,expectedFirst=c.first)
            if(!r.settled||r.firstHit!=c.first||r.pots.containsKey(0)||r.pots[c.target]!=c.pocket)return
            if(c.target!=8&&r.pots.containsKey(8))return
            val value=c.score-power*.035-abs(offset)*300
            val prev=best
            if(prev==null||value>prev.score)best=c.copy(direction=d,power=power,score=value)
        }
        for(c in ranked){
            if(expired())return best
            val prev=best
            // Score can only decrease during validation, so lower-ranked
            // candidates cannot displace this result.
            if(prev!=null&&c.score<=prev.score)return prev
            check(c,c.power,0.0)
            if(best!=null&&c.kind=="Düz")return best
        }
        for(offset in listOf(0.0,-.003,.003,-.006,.006)){
            for(c in ranked){
                if(expired()||attempts>=96)return best
                if(best?.let{c.score<=it.score}==true)continue
                val powers=if(c.kind=="Bant")listOf(100)else listOf(c.power+10,c.power-8,100,c.power)
                    .map{it.coerceIn(20,100)}.distinct()
                for(power in powers){
                    if(offset==0.0&&power==c.power)continue
                    check(c,power,offset)
                    if(best?.let{it.kind=="Düz"}==true)return best
                }
            }
        }
        return best
    }
}
