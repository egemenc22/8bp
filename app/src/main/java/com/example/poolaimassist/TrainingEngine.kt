package com.example.poolaimassist

import kotlin.math.*

/** Standalone training physics. Parameters are illustrative, not Miniclip calibration. */
internal object TrainingEngine {
    const val W=900.0
    const val H=450.0
    const val R=14.0
    const val DT=1.0/240.0
    private const val FRICTION=100.0 // provisional rolling deceleration, table units/s²
    private const val SLIDING_FRICTION=240.0 // provisional sliding deceleration
    private const val CUSHION=.85
    private const val SPEED=1200.0
    private const val BALL_RESTITUTION=.97
    private const val EPS=1e-8
    // Values are provisional for this offline simulator, not measurements
    // from another game. Explicit profiles allow reproducible calibration.
    data class Profile(
        val rolling:Double=FRICTION,val sliding:Double=SLIDING_FRICTION,
        val cushion:Double=CUSHION,val ballRestitution:Double=BALL_RESTITUTION,
        val maxSpeed:Double=SPEED,val cushionFriction:Double=.035,
        val ballFriction:Double=.012,val sideDecay:Double=60.0,
        val sideMouth:Double=17.0,val cornerMouth:Double=19.0
    ){
        init{
            require(rolling.isFinite()&&rolling>0&&sliding.isFinite()&&sliding>0)
            require(cushion in .1..1.0&&ballRestitution in .1..1.0)
            require(maxSpeed.isFinite()&&maxSpeed in 100.0..3000.0)
            require(cushionFriction in 0.0..0.2&&ballFriction in 0.0..0.1)
            require(sideDecay.isFinite()&&sideDecay>0)
            require(sideMouth in 4.0..30.0&&cornerMouth in 4.0..30.0)
        }
    }
    val DEFAULT=Profile()
    data class Spin(val top:Double=0.0,val side:Double=0.0){
        init{require(top in -1.0..1.0&&side in -1.0..1.0)}
    }
    data class V(val x:Double,val y:Double){
        operator fun plus(o:V)=V(x+o.x,y+o.y)
        operator fun minus(o:V)=V(x-o.x,y-o.y)
        operator fun times(k:Double)=V(x*k,y*k)
        fun dot(o:V)=x*o.x+y*o.y
        fun len()=hypot(x,y)
        fun unit():V?=len().let{if(!it.isFinite()||it<1e-8)null else this*(1/it)}
    }
    data class Ball(val id:Int,val p:V)
    data class Shot(val kind:String,val first:Int,val target:Int,val pocket:Int,
        val direction:V,val power:Int,val path:List<V>,val score:Double,
        val verifiedVariants:Int=0,val testedVariants:Int=0,val spin:Spin=Spin())
    data class Result(val balls:List<Ball>,val pots:Map<Int,Int>,val firstHit:Int?,
        val frames:List<List<Ball>>,val settled:Boolean)
    private data class Body(val id:Int,var p:V,var v:V=V(0.0,0.0),var active:Boolean=true,
        var roll:V=V(0.0,0.0),var side:Double=0.0)
    internal data class Motion(val v:V,val roll:V)
    val pockets=listOf(V(R,R),V(W/2,R),V(W-R,R),V(R,H-R),V(W/2,H-R),V(W-R,H-R))
    private fun inside(v:V)=v.x in R..W-R&&v.y in R..H-R
    private fun distance(p:V,a:V,b:V):Double{
        val d=b-a;val l=d.dot(d)
        return if(l<1e-8)(p-a).len() else (p-(a+d*((p-a).dot(d)/l).coerceIn(0.0,1.0))).len()
    }
    private fun clear(path:List<V>,balls:List<Ball>,ignore:Set<Int>)=
        path.zipWithNext().all{(a,b)->balls.all{it.id in ignore||distance(it.p,a,b)>=2*R+.4}}
    private fun virtualPocket(b:V,wall:Int,p:Profile):V{
        val edge=when(wall){0,2->R;1->W-R;else->H-R}
        return if(wall>=2)V(b.x,edge-(b.y-edge)/p.cushion)
            else V(edge-(b.x-edge)/p.cushion,b.y)
    }
    private fun bank(a:V,b:V,wall:Int,p:Profile=DEFAULT):V?{
        val horizontal=wall>=2
        val edge=when(wall){0,2->R;1->W-R;else->H-R}
        val image=virtualPocket(b,wall,p)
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
    internal fun slow(v:V,dt:Double,p:Profile=DEFAULT):V {
        val speed=v.len()
        return if(speed<=p.rolling*dt)V(0.0,0.0)else v*(1-p.rolling*dt/speed)
    }

    /** roll is the horizontal velocity equivalent of angular velocity:
     * at pure rolling roll == v. For a uniform solid sphere I=2mr²/5,
     * cloth friction changes roll 2.5 times as fast as translation.
     * Spin about the vertical axis is intentionally not modeled here.
     */
    internal fun cloth(v:V,roll:V,dt:Double,p:Profile=DEFAULT):Motion {
        if(dt<=0.0)return Motion(v,roll)
        val slip=v-roll
        val slipSpeed=slip.len()
        if(slipSpeed<=EPS){
            val next=slow(v,dt,p)
            return Motion(next,next)
        }
        val direction=slip*(1/slipSpeed)
        val transition=slipSpeed/(3.5*p.sliding)
        val t=min(dt,transition)
        val dv=direction*(p.sliding*t)
        val nextV=v-dv
        val nextRoll=roll+dv*2.5
        if(dt<transition)return Motion(nextV,nextRoll)
        val rolled=slow(nextV,dt-transition,p)
        return Motion(rolled,rolled)
    }
    private fun clothStep(b:Body,dt:Double,p:Profile){
        b.side=sign(b.side)*max(0.0,abs(b.side)-p.sideDecay*dt)
        if(b.v.x==0.0&&b.v.y==0.0&&b.roll.x==0.0&&b.roll.y==0.0)return
        val m=cloth(b.v,b.roll,dt,p)
        b.v=m.v;b.roll=m.roll
    }
    internal data class RailMotion(val v:V,val side:Double)
    /** Coulomb-limited tangential impulse, with side spin in speed units.
     * Normal restitution decreases mildly at high speed; provisional curve.
     */
    internal fun rail(v:V,side:Double,wall:Int,p:Profile=DEFAULT):RailMotion{
        val n=when(wall){0->V(1.0,0.0);1->V(-1.0,0.0);2->V(0.0,1.0);else->V(0.0,-1.0)}
        val t=V(-n.y,n.x)
        val vn=v.dot(n)
        if(vn>=0.0)return RailMotion(v,side)
        val restitution=(p.cushion-.045*(abs(vn)/p.maxSpeed).coerceIn(0.0,1.0)).coerceAtLeast(.1)
        val slip=v.dot(t)-side
        val limit=p.cushionFriction*(1+restitution)*abs(vn)
        val impulse=(-slip/3.5).coerceIn(-limit,limit)
        return RailMotion(v+n*(-(1+restitution)*vn)+t*impulse,side-2.5*impulse)
    }
    /** Finite pocket mouth: central entries accepted; fast grazing entries
     * use a smaller effective opening. Jaw rebound remains approximate. */
    internal fun pocketAccept(offset:Double,v:V,wall:Int,pocket:Int,p:Profile=DEFAULT):Boolean{
        val speed=v.len()
        if(speed<EPS)return false
        val mouth=if(pocket==1||pocket==4)p.sideMouth else p.cornerMouth
        val normal=abs(if(wall<2)v.x else v.y)/speed
        val fast=(speed/p.maxSpeed).coerceIn(0.0,1.0)
        val effective=mouth*(1-.30*fast*(1-normal)-.12*fast)
        return offset<=effective
    }

    /** Continuous equal-radius contact under constant relative velocity. */
    internal fun contactTime(pa:V,va:V,pb:V,vb:V,maxTime:Double):Double?{
        val dx=pb.x-pa.x;val dy=pb.y-pa.y
        val vx=vb.x-va.x;val vy=vb.y-va.y
        val speed2=vx*vx+vy*vy
        if(speed2<EPS)return null
        val approach=dx*vx+dy*vy
        if(approach>=-EPS)return null
        val c=dx*dx+dy*dy-4*R*R
        if(c<=0.0)return 0.0
        val discriminant=approach*approach-speed2*c
        if(discriminant<=EPS)return null
        // Stable form of the smaller quadratic root.
        val t=c/(-approach+sqrt(discriminant))
        return if(t<=maxTime+EPS)t.coerceIn(0.0,maxTime)else null
    }
    internal fun collisionVelocities(a:V,b:V,n:V,p:Profile=DEFAULT):Pair<V,V>{
        val approach=(a-b).dot(n)
        if(approach<=0.0)return a to b
        val impulse=n*(approach*(1+p.ballRestitution)*.5)
        return (a-impulse) to (b+impulse)
    }

    fun simulate(balls:List<Ball>,direction:V,power:Int,record:Boolean=false,deadlineNanos:Long=Long.MAX_VALUE,expectedFirst:Int?=null,profile:Profile=DEFAULT,spin:Spin=Spin()):Result{
        val bodies=balls.map{Body(it.id,it.p)}
        val cue=bodies.firstOrNull{it.id==0}
        val dir=direction.unit()
        if(cue==null||dir==null||power !in 1..100)
            return Result(balls,emptyMap(),null,emptyList(),true)
        cue.v=dir*(profile.maxSpeed*power/100.0)
        cue.roll=cue.v*(spin.top*.85)
        cue.side=cue.v.len()*spin.side*.65
        val pots=linkedMapOf<Int,Int>()
        val frames=ArrayList<List<Ball>>()
        var firstHit:Int?=null
        fun snapshot()=bodies.filter{it.active}.map{Ball(it.id,it.p)}
        if(record)frames.add(snapshot())
        var settled=false
        for(tick in 0 until 3600){
            if(tick%32==0&&(Thread.currentThread().isInterrupted||System.nanoTime()>=deadlineNanos))break
            // Midpoint friction integration: velocities used during this step
            // approximate the mean velocity over the interval. Moving contacts
            // are resolved in chronological order within that interval.
            for(b in bodies)if(b.active)clothStep(b,DT*.5,profile)
            var remaining=DT
            var events=0
            while(remaining>EPS&&events<24){
                var time=remaining
                var ai=-1;var bi=-1;var wall=-1
                fun offer(t:Double,a:Int,b:Int,rail:Int){
                    if(t>=-EPS&&t<=time&&(ai<0||t<time-EPS)){
                        time=t.coerceAtLeast(0.0);ai=a;bi=b;wall=rail
                    }
                }
                for(i in bodies.indices){
                    val a=bodies[i]
                    if(!a.active)continue
                    if(a.v.x < -EPS)offer((R-a.p.x)/a.v.x,i,-1,0)
                    if(a.v.x > EPS)offer((W-R-a.p.x)/a.v.x,i,-1,1)
                    if(a.v.y < -EPS)offer((R-a.p.y)/a.v.y,i,-1,2)
                    if(a.v.y > EPS)offer((H-R-a.p.y)/a.v.y,i,-1,3)
                    for(j in i+1 until bodies.size){
                        val b=bodies[j]
                        if(!b.active)continue
                        val t=contactTime(a.p,a.v,b.p,b.v,time)?:continue
                        offer(t,i,j,-1)
                    }
                }
                for(b in bodies)if(b.active)b.p=b.p+b.v*time
                remaining-=time
                if(ai<0)break
                events++
                val a=bodies[ai]
                if(wall>=0){
                    a.p=V(a.p.x.coerceIn(R,W-R),a.p.y.coerceIn(R,H-R))
                    val pocket=pockets.indices.minByOrNull{(a.p-pockets[it]).len()}!!
                    if(pocketAccept((a.p-pockets[pocket]).len(),a.v,wall,pocket,profile)){
                        a.active=false;pots[a.id]=pocket
                    }else{
                        val rebound=rail(a.v,a.side,wall,profile)
                        a.v=rebound.v;a.side=rebound.side
                    }
                }else{
                    val b=bodies[bi]
                    val n=(b.p-a.p).unit()?:continue
                    val approach=(a.v-b.v).dot(n)
                    if(approach>EPS){
                        if(firstHit==null&&(a.id==0||b.id==0))firstHit=if(a.id==0)b.id else a.id
                        val velocities=collisionVelocities(a.v,b.v,n,profile)
                        a.v=velocities.first;b.v=velocities.second
                        val tangent=V(-n.y,n.x)
                        val slip=(a.v-b.v).dot(tangent)+a.side+b.side
                        val cap=profile.ballFriction*approach*(1+profile.ballRestitution)*.5
                        val impulse=(-slip/7.0).coerceIn(-cap,cap)
                        a.v=a.v+tangent*impulse;b.v=b.v-tangent*impulse
                        a.side+=2.5*impulse;b.side+=2.5*impulse
                    }
                    // A tiny separation removes repeat zero-time contacts
                    // due to floating point error, not visible displacement.
                    val overlap=(2*R-(b.p-a.p).len()).coerceAtLeast(0.0)
                    val correction=n*((overlap+1e-6)*.5)
                    fun clamp(p:V)=V(p.x.coerceIn(R,W-R),p.y.coerceIn(R,H-R))
                    a.p=clamp(a.p-correction);b.p=clamp(b.p+correction)
                }
            }
            // A dense, unresolved contact cluster must not be presented as
            // a validated shot. Never silently advance through other balls.
            if(remaining>EPS&&events>=24)break
            for(b in bodies)if(b.active)clothStep(b,DT*.5,profile)
            if(expectedFirst!=null&&(pots.containsKey(0)||(firstHit!=null&&firstHit!=expectedFirst)))break
            if(record&&tick%8==7)frames.add(snapshot())
            if(bodies.none{it.active&&(it.v.len()>.01||it.roll.len()>.01)}){settled=true;break}
        }
        val end=snapshot()
        if(record)frames.add(end)
        return Result(end,pots,firstHit,frames,settled)
    }

    /** A cheap one-ply estimate of the best available next straight shot. */
    fun nextPosition(balls:List<Ball>):Double{
        val cue=balls.firstOrNull{it.id==0}?:return -30.0
        val objects=balls.filter{it.id!=0}
        if(objects.isEmpty())return 20.0
        val legal=if(objects.any{it.id!=8})objects.filter{it.id!=8}else objects
        var best=0.0
        for(b in legal)for(p in pockets){
            val out=(p-b.p).unit()?:continue
            val ghost=b.p-out*(2*R)
            if(!inside(ghost))continue
            val incoming=(ghost-cue.p).unit()?:continue
            val transfer=incoming.dot(out)
            if(transfer<.35)continue
            if(!clear(listOf(cue.p,ghost),balls,setOf(0,b.id)))continue
            if(!clear(listOf(b.p,p),balls,setOf(0,b.id)))continue
            val length=(ghost-cue.p).len()+(p-b.p).len()
            best=max(best,transfer*18-length*.009)
        }
        val pocketRisk=pockets.minOf{(it-cue.p).len()}
        return best-(if(pocketRisk<3*R)6.0 else 0.0)
    }
    fun choose(balls:List<Ball>,budgetMs:Long=1200L,profile:Profile=DEFAULT,allowed:Set<Int>?=null,allowSpin:Boolean=true,nine:Boolean=false):Shot?{
        if(budgetMs<=0)return null
        val deadline=System.nanoTime()+budgetMs.coerceAtMost(5000L)*1_000_000L
        fun expired()=Thread.currentThread().isInterrupted||System.nanoTime()>=deadline
        val cue=balls.firstOrNull{it.id==0}?:return null
        val objects=balls.filter{it.id!=0}
        val legal=if(allowed!=null)objects.filter{it.id in allowed}else if(objects.any{it.id!=8})objects.filter{it.id!=8}else objects
        val searchDeadline=deadline-budgetMs.coerceAtMost(5000L)*220_000L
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
            // A centre-ball stroke initially slides. Estimate required speed
            // conservatively; the simulation validates the final power.
            val slideRangeFactor=(5.0/7)*(5.0/7)+
                (2*profile.rolling/profile.sliding)*(1/3.5)*(6.0/7)
            val speed=sqrt(2*profile.rolling*(cueTravel+objectTravel/(transfer*transfer))/slideRangeFactor)
            val power=if(kind.contains("Bant"))100 else (speed/profile.maxSpeed*100+8).roundToInt().coerceIn(20,100)
            val rank=transfer*100-(cueTravel+objectTravel)*.025-(if(kind=="Çift Bant")24 else if(kind=="Bant")12 else if(kind=="Kombinasyon")18 else 0)
            candidates.add(Shot(kind,first.id,target.id,pi,dir,power,listOf(cue.p,ghost)+path+tail,rank))
        }
        candidatesLoop@ for(first in legal)for((pi,pocket) in pockets.withIndex()){
            if(expired()||System.nanoTime()>=searchDeadline)break@candidatesLoop
            if((pocket-first.p).len()<R)continue
            propose(first,first,pi,listOf(first.p,pocket),emptyList(),"Düz")
            for(wall in 0..3){
                val q=bank(first.p,pocket,wall,profile)
                if(q!=null)propose(first,first,pi,listOf(first.p,q,pocket),emptyList(),"Bant")
                for(secondWall in 0..3){
                    if(secondWall==wall)continue
                    val image=virtualPocket(pocket,secondWall,profile)
                    val q1=bank(first.p,image,wall,profile)?:continue
                    val q2=bank(q1,pocket,secondWall,profile)?:continue
                    propose(first,first,pi,listOf(first.p,q1,q2,pocket),emptyList(),"Çift Bant")
                }
            }
            for(target in (if(nine)objects else legal).filter{it.id!=first.id}){
                val d=(pocket-target.p).unit()?:continue
                val hit=target.p-d*(2*R)
                if(!inside(hit)||(hit-first.p).len()<1)continue
                propose(first,target,pi,listOf(first.p,hit),listOf(target.p,pocket),"Kombinasyon")
            }
        }
        // Stage 1: collect nominal successes. Stage 2: compare sensitivity
        // to small angle and power errors, always respecting the time budget.
        val ranked=candidates.sortedByDescending{it.score}.take(24)
        val successes=ArrayList<Shot>()
        var attempts=0
        fun valid(c:Shot,r:Result)=r.settled&&r.firstHit==c.first&&
            !r.pots.containsKey(0)&&r.pots[c.target]==c.pocket&&
            (nine||c.target==8||!r.pots.containsKey(8))
        fun check(c:Shot,power:Int,offset:Double,spin:Spin=Spin()){
            if(expired()||System.nanoTime()>=searchDeadline||attempts>=64||successes.size>=8)return
            attempts++
            val theta=atan2(c.direction.y,c.direction.x)+offset
            val d=V(cos(theta),sin(theta))
            val r=simulate(balls,d,power,deadlineNanos=searchDeadline,expectedFirst=c.first,profile=profile,spin=spin)
            if(!valid(c,r))return
            val value=c.score-power*.035-abs(offset)*300+nextPosition(r.balls)
            successes.add(c.copy(direction=d,power=power,score=value,spin=spin))
        }
        // Reserve part of the time for checking sensitivity once a pot exists.
        val nominalDeadline=deadline-budgetMs.coerceAtMost(5000L)*350_000L
        for(c in ranked){
            if(expired()||System.nanoTime()>=searchDeadline||(successes.isNotEmpty()&&(successes.size>=6||System.nanoTime()>=nominalDeadline)))break
            check(c,c.power,0.0)
        }
        if(successes.isEmpty()){
            search@ for(offset in listOf(0.0,-.003,.003,-.006,.006)){
                for(c in ranked){
                    if(expired()||System.nanoTime()>=searchDeadline||attempts>=64||successes.size>=4)break@search
                    val powers=if(c.kind.contains("Bant"))listOf(100)else listOf(c.power+10,c.power-8,100,c.power)
                        .map{it.coerceIn(20,100)}.distinct()
                    for(power in powers){
                        if(offset==0.0&&power==c.power)continue
                        check(c,power,offset)
                        if(allowSpin&&successes.isEmpty()&&offset==0.0&&c.kind=="Düz")
                            check(c,power,offset,Spin(top=-.45))
                        if(System.nanoTime()>=searchDeadline||(successes.isNotEmpty()&&System.nanoTime()>=nominalDeadline))break@search
                    }
                }
            }
        }
        val shortlist=successes.sortedByDescending{it.score}
            .distinctBy{Triple(it.first,it.target,it.pocket)}.take(4)
        var best=shortlist.firstOrNull()
        var robustBest:Shot?=null
        for(c in shortlist){
            if(expired())break
            val theta=atan2(c.direction.y,c.direction.x)
            val variants=listOf(-.0035 to c.power,.0035 to c.power,
                0.0 to (c.power-3).coerceAtLeast(1),0.0 to (c.power+3).coerceAtMost(100))
                .filterNot{it.first==0.0&&it.second==c.power}
            var passed=0;var tested=0
            for((offset,power) in variants){
                if(expired())break
                val d=V(cos(theta+offset),sin(theta+offset))
                val r=simulate(balls,d,power,deadlineNanos=deadline,expectedFirst=c.first,profile=profile,spin=c.spin)
                if(expired()&&!r.settled)break
                tested++
                if(valid(c,r))passed++
            }
            if(tested==0)continue
            // Untested variants never count as successes. Prioritize stability
            // over a narrow, nominally perfect path.
            val adjusted=c.copy(score=c.score+40.0*passed/variants.size-12.0*(variants.size-passed),
                verifiedVariants=passed,testedVariants=tested)
            if(robustBest==null||adjusted.verifiedVariants>robustBest.verifiedVariants||
                (adjusted.verifiedVariants==robustBest.verifiedVariants&&adjusted.score>robustBest.score))robustBest=adjusted
        }
        best=robustBest?:best
        if(best!=null)return best
        // Standalone practice fallback: only a validated legal contact with
        // no scratch or premature black pot. No guarantee of opponent safety.
        for(b in legal.sortedBy{(it.p-cue.p).len()}){
            if(expired())break
            val dir=(b.p-cue.p).unit()?:continue
            if(!clear(listOf(cue.p,b.p-dir*(2*R)),balls,setOf(0,b.id)))continue
            for(power in listOf(25,40)){
                if(expired())break
                val r=simulate(balls,dir,power,deadlineNanos=deadline,expectedFirst=b.id,profile=profile)
                if(r.settled&&r.firstHit==b.id&&r.pots.isEmpty())
                    return Shot("Emniyet",b.id,b.id,-1,dir,power,listOf(cue.p,b.p),-100.0)
            }
        }
        return best
    }

    /** A separate time budget for a simulated legal safety, not a blind shot. */
    fun safety(balls:List<Ball>,allowed:Set<Int>,budgetMs:Long=600L,profile:Profile=DEFAULT):Shot?{
        if(budgetMs<=0)return null
        val deadline=System.nanoTime()+budgetMs.coerceAtMost(2000L)*1_000_000L
        val cue=balls.firstOrNull{it.id==0}?:return null
        for(b in balls.filter{it.id!=0&&it.id in allowed}.sortedBy{(it.p-cue.p).len()}){
            val center=(b.p-cue.p).unit()?:continue
            val angle=atan2(center.y,center.x)
            for(offset in listOf(0.0,-.025,.025,-.06,.06)){
                val dir=V(cos(angle+offset),sin(angle+offset))
                for(power in listOf(30,45,60,80)){
                    if(Thread.currentThread().isInterrupted||System.nanoTime()>=deadline)return null
                    val r=simulate(balls,dir,power,deadlineNanos=deadline,expectedFirst=b.id,profile=profile)
                    if(r.settled&&r.firstHit==b.id&&r.pots.isEmpty())
                        return Shot("Emniyet",b.id,b.id,-1,dir,power,listOf(cue.p,b.p),-100.0)
                }
            }
        }
        return null
    }
}
