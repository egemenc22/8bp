package com.example.poolaimassist

import kotlin.math.*

internal data class AimLine(val x: Float, val y: Float, val dx: Float, val dy: Float, val centerX: Float = x, val centerY: Float = y)
internal data class AimPaths(val target: AimLine?, val cue: AimLine?)

/** Locate the contact ring, then follow the short, dark-bordered guide away from it. */
internal object LineDetector {
    fun find(p: IntArray, w: Int, h: Int, table: TableGeometry): AimPaths? {
        if (w < 400 || w < h || p.size != w*h) return null
        val s=w/1536.0
        val l=(table.left-table.radius).toInt().coerceIn(0,w-1); val r=(table.right+table.radius).toInt().coerceIn(l+1,w)
        val t=(table.top-table.radius).toInt().coerceIn(0,h-1); val b=(table.bottom+table.radius).toInt().coerceIn(t+1,h)
        val hist=IntArray(4096)
        for(y in t until b step 9) for(x in l until r step 9) {
            val c=p[y*w+x]
            hist[((c shr 20 and 15) shl 8) or ((c shr 12 and 15) shl 4) or (c shr 4 and 15)]++
        }
        val mode=hist.indices.maxByOrNull { hist[it] } ?: return null
        val fr=(mode shr 8 and 15)*16+8; val fg=(mode shr 4 and 15)*16+8; val fb=(mode and 15)*16+8
        val fl=(fr+fg+fb)/3
        val mask=ByteArray(p.size)
        val cloth=ByteArray(p.size)
        val light=ByteArray(p.size)
        var count=0; var matches=0
        for(y in t until b) for(x in l until r) {
            val i=y*w+x; val c=p[i]
            val rr=c shr 16 and 255; val gg=c shr 8 and 255; val bb=c and 255
            val ll=(rr+gg+bb)/3
            light[i]=ll.toByte()
            val same=abs((rr-gg)-(fr-fg))<=38 && abs((gg-bb)-(fg-fb))<=38 && abs(ll-fl)<=62
            if(same) {cloth[i]=1; matches++}
            if(ll>125 && maxOf(rr,gg,bb)-minOf(rr,gg,bb)<42 && (!same || ll>fl+30)) {mask[i]=1;count++}
        }
        if(matches < (r-l)*(b-t)*.55 || count<20 || count>(r-l)*(b-t)*.15) return null
        fun index(x:Double,y:Double):Int {
            val xx=x.roundToInt();val yy=y.roundToInt()
            return if(xx in l until r && yy in t until b) yy*w+xx else -1
        }
        fun at(a:ByteArray,x:Double,y:Double):Int {val i=index(x,y);return if(i<0) 0 else a[i].toInt() and 255}
        val offsets=mutableSetOf<Pair<Int,Int>>()
        for(k in 0 until 32) {
            val a=k*2*PI/32
            for(rad in 13..15) offsets.add(Pair((cos(a)*rad*s).roundToInt(),(sin(a)*rad*s).roundToInt()))
        }
        val votes=IntArray(p.size)
        var bestVotes=0;var gx=0;var gy=0
        for(y in t until b) for(x in l until r) if(mask[y*w+x].toInt()==1) {
            for(o in offsets) {
                val xx=x-o.first; val yy=y-o.second
                if(xx !in l until r || yy !in t until b) continue
                val v=++votes[yy*w+xx]
                if(v>bestVotes){bestVotes=v;gx=xx;gy=yy}
            }
        }
        if(bestVotes<offsets.size*.38) return null
        // A true contact ring has a hollow interior; solid white balls and
        // numbered stripes should not win the circle vote.
        var ringScore=Double.NEGATIVE_INFINITY
        val minVotes=max(8,(offsets.size*.38).toInt())
        val peakRadius=max(2,(3*s).roundToInt())
        for(yy in t until b) for(xx in l until r) {
            val v=votes[yy*w+xx]
            if(v<minVotes)continue
            var peak=true
            for(j in max(t,yy-peakRadius)..min(b-1,yy+peakRadius)) {
                for(i in max(l,xx-peakRadius)..min(r-1,xx+peakRadius)) {
                    if(votes[j*w+i]>v){peak=false;break}
                }
                if(!peak)break
            }
            if(!peak)continue
            var filled=0;var inner=0
            for(j in -8..8 step 2)for(i in -8..8 step 2)if(i*i+j*j<=64) {
                inner++;if(at(mask,xx+i*s,yy+j*s)>0)filled++
            }
            if(filled>inner*.48)continue
            var ring=0;var visible=0
            for(k in 0 until 32) {
                val a=k*2*PI/32
                var on=false
                for(rad in 12..16) {
                    val i=index(xx+cos(a)*rad*s,yy+sin(a)*rad*s)
                    if(i>=0){if(mask[i].toInt()!=0)on=true}
                }
                if(on)ring++
                visible++
            }
            if(ring<visible*.45)continue
            val score=v.toDouble()/offsets.size+ring/32.0-filled.toDouble()/inner
            if(score>ringScore){ringScore=score;gx=xx;gy=yy}
        }
        if(!ringScore.isFinite())return null
        fun contrast(x:Double,y:Double,dx:Double,dy:Double):Boolean {
            if(at(mask,x,y)==0) return false
            val m=at(light,x,y)
            val a=min(at(light,x-dy*3*s,y+dx*3*s),at(light,x-dy*4*s,y+dx*4*s))
            val b0=min(at(light,x+dy*3*s,y-dx*3*s),at(light,x+dy*4*s,y-dx*4*s))
            return m-max(a,b0)>35
        }
        // Identify the actual white ball, then validate its connecting guide.
        // A close shot can have a shorter incoming guide than the target guide.
        val stride=w+1
        val integral=IntArray(stride*(h+1))
        for(y in t until b){
            var row=0
            for(x in l until r){
                val c=p[y*w+x]
                val rr=c shr 16 and 255;val gg=c shr 8 and 255;val bb=c and 255
                if(rr>155 && gg>145 && bb>105 && rr-bb<100 && abs(rr-gg)<55)row++
                val i=(y+1)*stride+x+1
                integral[i]=integral[i-stride]+row
            }
        }
        val cr=max(4,(8*s).roundToInt())
        val step=max(2,(3*s).roundToInt())
        fun whiteness(x:Int,y:Int):Double {
            val x0=x-cr;val x1=x+cr+1;val y0=y-cr;val y1=y+cr+1
            if(x0<l||x1>r||y0<t||y1>b)return 0.0
            return (integral[y1*stride+x1]-integral[y0*stride+x1]-
                integral[y1*stride+x0]+integral[y0*stride+x0]).toDouble()/((2*cr+1)*(2*cr+1))
        }
        fun nearContrast(x:Double,y:Double,ux:Double,uy:Double):Boolean {
            for(q in -1..1)if(contrast(x-uy*q*s,y+ux*q*s,ux,uy))return true
            return false
        }
        var incomingAngle=0.0;var incomingScore=0.0;var incomingHits=0
        for(y in t+cr until b-cr step step)for(x in l+cr until r-cr step step){
            val white=whiteness(x,y)
            if(white<.56)continue
            val dist=hypot((x-gx).toDouble(),(y-gy).toDouble())
            if(dist<29*s)continue
            val ux=(x-gx)/dist;val uy=(y-gy)/dist
            var d=17*s;var hits=0;var total=0
            while(d<dist-10*s){
                if(nearContrast(gx+ux*d,gy+uy*d,ux,uy))hits++
                total++;d+=4*s
            }
            if(total<2||hits.toDouble()/total<.5)continue
            val score=2.0*hits/total+white+min(total,12)*.025
            if(score>incomingScore){
                incomingScore=score;incomingAngle=atan2(uy,ux);incomingHits=hits
            }
        }
        if(incomingHits<2 || incomingScore<1.8)return null
        val inX=-cos(incomingAngle);val inY=-sin(incomingAngle)
        val railLeft=table.left.toDouble();val railRight=table.right.toDouble()
        val railTop=table.top.toDouble();val railBottom=table.bottom.toDouble()
        val atRail=(gx-railLeft<4*s && inX<0)||(railRight-gx<4*s && inX>0)||
            (gy-railTop<4*s && inY<0)||(railBottom-gy<4*s && inY>0)
        val scores=DoubleArray(720){-100.0}
        var best=-100.0;var bestAngle=0
        for(k in scores.indices){
            val a=k*PI/360;val dx=cos(a);val dy=sin(a)
            if(dx*inX+dy*inY<-.02)continue
            val cx=gx+dx*28*s;val cy=gy+dy*28*s
            if(cx<railLeft-3*s||cx>railRight+3*s||cy<railTop-3*s||cy>railBottom+3*s)continue
            var disk=0;var total=0
            for(yy in -12..12 step 2) for(xx in -12..12 step 2) if(xx*xx+yy*yy<=144){
                val i=index(cx+xx*s,cy+yy*s);if(i<0)continue
                total++;if(cloth[i].toInt()==0)disk++
            }
            if(total<30 || disk.toDouble()/total<.78)continue
            var sides=0;var nside=0
            for(q in intArrayOf(-18,-16,16,18)) for(z in -6..6 step 3) {
                val i=index(cx-dy*q*s+dx*z*s,cy+dx*q*s+dy*z*s)
                if(i<0)continue
                nside++;if(cloth[i].toInt()==1)sides++
            }
            if(nside==0 || sides.toDouble()/nside<.30)continue
            var score=0.0;var hits=0
            for(j in 0 until 50){
                val d=(31+j*1.5)*s
                if(contrast(gx+dx*d,gy+dy*d,dx,dy)){hits++;score+=if(d<43*s)1.3 else .9}
            }
            if(hits<3)continue
            score+=20.0*disk/total+8.0*sides/nside
            scores[k]=score
            if(score>best){best=score;bestAngle=k}
        }
        if(best<0) {
            // For a very short or absent object guide, use the contact-ring and
            // adjacent ball centres, but only if the incoming guideline is visible.
            // Independently read the short outgoing cue guide. This works even
            // when the object-ball guide is only a point or hidden by a ball.
            var visibleCue: AimLine?=null
            var cueEvidence=0.0
            for(k in 0 until 720) {
                val a=k*PI/360;val ux=cos(a);val uy=sin(a)
                val relation=cos(a-incomingAngle)
                if(relation>.10)continue
                var hits=0;var near=0;var end=15*s
                for(j in 0..22) {
                    val d=(16+j*1.6)*s
                    if(contrast(gx+ux*d,gy+uy*d,ux,uy)){
                        hits++;end=d;if(j<8)near++
                    }
                }
                if(hits<3||near<1)continue
                val evidence=hits+near*.6
                if(evidence>cueEvidence){
                    cueEvidence=evidence
                    visibleCue=AimLine(gx.toFloat(),gy.toFloat(),ux.toFloat(),uy.toFloat())
                }
            }
            val ix=-cos(incomingAngle);val iy=-sin(incomingAngle)
            var bestCircle=0.0;var cx=0.0;var cy=0.0
            fun edge(x:Double,y:Double):Double {
                var total=0;var strong=0;var value=0.0
                for(k in 0 until 24){
                    val a=k*2*PI/24;val ux=cos(a);val uy=sin(a)
                    val i=index(x+ux*11*s,y+uy*11*s)
                    val j=index(x+ux*17*s,y+uy*17*s)
                    if(i<0||j<0)continue
                    val c=p[i];val q=p[j]
                    val dr=(c shr 16 and 255)-(q shr 16 and 255)
                    val dg=(c shr 8 and 255)-(q shr 8 and 255)
                    val db=(c and 255)-(q and 255)
                    val d=sqrt((dr*dr+dg*dg+db*db).toDouble())
                    total++;if(d>30)strong++
                    value+=min(d,100.0)
                }
                if(total<12||strong<total*.42)return 0.0
                return value/total
            }
            for(k in 0 until 180) {
                val a=k*PI/90;val ux=cos(a);val uy=sin(a)
                if(ux*ix+uy*iy<-.025)continue
                for(rad in 27..31 step 2){
                    val x=gx+ux*rad*s;val y=gy+uy*rad*s
                    if(x<railLeft-3*s||x>railRight+3*s||y<railTop-3*s||y>railBottom+3*s)continue
                    val q=edge(x,y)
                    if(q>bestCircle){bestCircle=q;cx=x;cy=y}
                }
            }
            if(bestCircle<29){
                // No object ball: the ring itself marks a direct cushion hit.
                if(atRail)return AimPaths(null,AimLine((gx-inX*2*s).toFloat(),(gy-inY*2*s).toFloat(),inX.toFloat(),inY.toFloat()))
                return null
            }
            val norm=hypot(cx-gx,cy-gy)
            if(norm<1)return visibleCue?.let { AimPaths(null,it) }
            val tx=(cx-gx)/norm;val ty=(cy-gy)/norm
            val target=AimLine((cx+tx*15*s).toFloat(),(cy+ty*15*s).toFloat(),tx.toFloat(),ty.toFloat(),cx.toFloat(),cy.toFloat())
            val dot=ix*tx+iy*ty
            val ux=ix-dot*tx;val uy=iy-dot*ty
            val speed=hypot(ux,uy)
            // No cue path for a nearly straight collision.
            val cue=if(speed>.15) AimLine(gx.toFloat(),gy.toFloat(),(ux/speed).toFloat(),(uy/speed).toFloat()) else null
            return AimPaths(target,cue)
        }
        // Average neighbouring equal scores to reduce pixel-grid jitter.
        var aa=0.0;var weight=0.0
        for(d in -5..5){val k=(bestAngle+d+720)%720;val v=scores[k];if(v>=best-1.5){val q=1+v-(best-1.5);aa+=d*q;weight+=q}}
        val angle=(bestAngle+if(weight>0)aa/weight else 0.0)*PI/360
        val dx=cos(angle);val dy=sin(angle)
        // Measure the actual white guide's centre at successive cross-sections.
        // Fit a line through those pixels rather than forcing it through the
        // rounded contact-ring centre, which can bias the extrapolated angle.
        data class Sample(val t:Double,val u:Double)
        val samples=ArrayList<Sample>()
        var gap=0
        for(j in 0..43){
            val d=(42+j*1.5)*s
            val x=gx+dx*d;val y=gy+dy*d
            var sum=0.0;var mass=0.0
            for(q in -12..12){
                val u=q*.5*s
                val px=x-dy*u;val py=y+dx*u
                if(!contrast(px,py,dx,dy))continue
                val value=max(1,at(light,px,py)-115).toDouble()
                val weight=value/(1+.025*q*q)
                sum+=u*weight;mass+=weight
            }
            if(mass==0.0){
                gap++
                if(samples.size>=4&&gap>=3)break
                if(samples.isEmpty()&&gap>=7)break
                continue
            }
            gap=0
            samples.add(Sample(d,sum/mass))
        }
        fun regress(points:List<Sample>):Pair<Double,Double>?{
            if(points.size<4)return null
            val mt=points.map{it.t}.average();val mu=points.map{it.u}.average()
            val variance=points.sumOf{(it.t-mt)*(it.t-mt)}
            if(variance<25*s*s)return null
            val slope=points.sumOf{(it.t-mt)*(it.u-mu)}/variance
            if(abs(slope)>.25)return null
            return Pair(mu-slope*mt,slope)
        }
        var fit=regress(samples)
        if(fit!=null){
            val initial=fit
            val clean=samples.filter{abs(it.u-initial.first-initial.second*it.t)<1.25*s}
            fit=regress(clean)
        }
        val intercept=fit?.first ?: 0.0
        val slope=fit?.second ?: 0.0
        val vx=dx-dy*slope;val vy=dy+dx*slope;val norm=hypot(vx,vy)
        val tx=vx/norm;val ty=vy/norm
        // Physical ray and displayed ray must be collinear. Project the
        // estimated object-ball centre onto the measured guideline.
        val baseX=gx-dy*intercept;val baseY=gy+dx*intercept
        val objX=gx+dx*28*s;val objY=gy+dy*28*s
        val along=(objX-baseX)*tx+(objY-baseY)*ty
        val cx=baseX+tx*along;val cy=baseY+ty*along
        val last=if(fit!=null)samples.last().t else 42*s
        val reach=max(0.0,(last-28*s)*norm)
        val target=AimLine((cx+tx*reach).toFloat(),(cy+ty*reach).toFloat(),
            tx.toFloat(),ty.toFloat(),cx.toFloat(),cy.toFloat())

        // Locate the visible short cue-ball exit near the contact ring.
        // A neutral centre-ball collision has an approximately tangent exit.
        // Do not invent a route when there is no visible supporting guide.
        var cue: AimLine?=null
        var bestCueScore=0.0
        for(sign in intArrayOf(-1,1)) {
            val tangent=atan2(ty,tx)+sign*PI/2
            for(k in -20..20) {
                val a=tangent+k*PI/360
                val ux=cos(a);val uy=sin(a)
                if(ux*inX+uy*inY<.10)continue
                var hits=0;var near=0;var far=0;var end=16*s
                for(j in 0..24) {
                    val d=(17+j*1.5)*s
                    if(contrast(gx+ux*d,gy+uy*d,ux,uy)) {
                        hits++;end=d
                        if(j<9)near++ else far++
                    }
                }
                if(hits<5 || near<2 || far<2)continue
                val score=hits+near*.6-abs(k)*.035
                if(score>bestCueScore){
                    bestCueScore=score
                    cue=AimLine(gx.toFloat(),gy.toFloat(),ux.toFloat(),uy.toFloat())
                }
            }
        }
        if(cue==null) {
            val dot=inX*tx+inY*ty
            val ux=inX-dot*tx;val uy=inY-dot*ty
            val speed=hypot(ux,uy)
            if(speed>.15)cue=AimLine(gx.toFloat(),gy.toFloat(),(ux/speed).toFloat(),(uy/speed).toFloat())
        }
        return AimPaths(target,cue)
    }
}

/** A ball-centre ray reflected off a rectangular cushion, with pocket gaps. */
internal object BankGeometry {
    data class Segment(val x1: Float, val y1: Float, val x2: Float, val y2: Float)
    data class Route(val segments: List<Segment>, val pocket: Boolean)
    fun trace(line: AimLine, table: TableGeometry): Route {
        val s=table.radius/14f
        val left=table.left; val right=table.right
        val top=table.top; val bottom=table.bottom
        if (left>=right || top>=bottom) return Route(emptyList(),false)
        val norm=hypot(line.dx,line.dy)
        if(norm<.001f) return Route(emptyList(),false)
        var dx=line.dx/norm; var dy=line.dy/norm
        var x=line.x; var y=line.y
        // Do not teleport a guide that is already beyond the cushion back onto it.
        if ((x<left && dx<0)||(x>right && dx>0)||(y<top && dy<0)||(y>bottom && dy>0))
            return Route(emptyList(),false)
        x=x.coerceIn(left,right);y=y.coerceIn(top,bottom)
        val result=mutableListOf<Segment>()
        // At most one cushion rebound, ending at the next cushion or pocket.
        repeat(2) { step ->
            val tx=when { dx>.0001f -> (right-x)/dx; dx<-.0001f -> (left-x)/dx; else -> Float.POSITIVE_INFINITY }
            val ty=when { dy>.0001f -> (bottom-y)/dy; dy<-.0001f -> (top-y)/dy; else -> Float.POSITIVE_INFINITY }
            val dist=min(tx,ty)
            if(!dist.isFinite() || dist<0f) return Route(result,false)
            val ex=x+dx*dist; val ey=y+dy*dist
            val hitX=abs(tx-dist)<.05f
            val hitY=abs(ty-dist)<.05f
            // Check the actual ray against six pocket centres, not a rectangular corner zone.
            val pockets=table.pockets
            var pocketDist=Float.POSITIVE_INFINITY
            for((px,py) in pockets) {
                val vx=px-x;val vy=py-y
                val along=vx*dx+vy*dy
                val cross=abs(vx*dy-vy*dx)
                val mouth=if(abs(px-(left+right)/2)<s*8) 23*s else 26*s
                if(along>=0f && along<=dist+60*s && cross<mouth) {
                    val entry=along-sqrt(max(0f,mouth*mouth-cross*cross))
                    if(entry<=dist+5*s) pocketDist=min(pocketDist,max(0f,entry))
                }
            }
            // If the rail contact is inside an opening, terminate there, never reflect.
            val cornerMouth=min(abs(ex-left),abs(ex-right))<16*s &&
                min(abs(ey-top),abs(ey-bottom))<16*s
            val sideMouth=hitY && abs(ex-(left+right)/2)<20*s
            if(!pocketDist.isFinite() && (cornerMouth||sideMouth))pocketDist=dist
            val end=if(pocketDist.isFinite())pocketDist else dist
            val startGap=0f
            if(end>startGap) result.add(Segment(x+dx*startGap,y+dy*startGap,x+dx*end,y+dy*end))
            if(pocketDist.isFinite())return Route(result,true)
            if(hitX) dx=-dx
            if(hitY) dy=-dy
            x=ex; y=ey
        }
        return Route(result,false)
    }
}


/** Fit the table to the visible pocket pattern, rather than to screen height.
 * The six anchors use the dark pocket interiors; cushions are estimated from
 * their relative geometry. If the anchor pair is inconsistent, draw nothing. */
internal data class TableGeometry(
    val left:Float,val top:Float,val right:Float,val bottom:Float,val radius:Float,
    val pockets:List<Pair<Float,Float>>
) {
    fun scaled(sx:Float,sy:Float)=TableGeometry(left*sx,top*sy,right*sx,bottom*sy,
        radius*(sx+sy)/2,pockets.map{Pair(it.first*sx,it.second*sy)})
    companion object {
        fun detect(p:IntArray,w:Int,h:Int):TableGeometry? {
            if(w<400||h<200||p.size!=w*h)return null
            val s=w/1536f
            val stride=w+1
            val integral=IntArray(stride*(h+1))
            for(y in 0 until h){
                var row=0
                for(x in 0 until w){
                    val c=p[y*w+x]
                    if(maxOf(c shr 16 and 255,c shr 8 and 255,c and 255)<42)row++
                    val i=(y+1)*stride+x+1
                    integral[i]=integral[i-stride]+row
                }
            }
            fun dark(x:Int,y:Int,r:Int):Float {
                val x0=x-r;val y0=y-r;val x1=x+r+1;val y1=y+r+1
                if(x0<0||y0<0||x1>w||y1>h)return 0f
                return (integral[y1*stride+x1]-integral[y0*stride+x1]-integral[y1*stride+x0]+integral[y0*stride+x0]).toFloat()/((2*r+1)*(2*r+1))
            }
            val step=max(1,(3*s).roundToInt())
            val small=max(2,(12*s).roundToInt());val big=max(3,(26*s).roundToInt())
            fun locate(x0:Float,y0:Float,range:Float):Pair<Float,Float>?{
                var best=-1f;var out:Pair<Float,Float>?=null
                val xs=max(small,(x0-24*s).toInt());val xe=min(w-small-1,(x0+24*s).toInt())
                val ys=max(big,(y0-range*s).toInt());val ye=min(h-big-1,(y0+range*s).toInt())
                if(xs>xe||ys>ye)return null
                for(y in ys..ye step step)for(x in xs..xe step step){
                    val a=dark(x,y,small);if(a<.72f)continue
                    val q=a-.55f*dark(x,y,big)-.0009f*abs(y-y0)/s-.0015f*abs(x-x0)/s
                    if(q>best){best=q;out=Pair(x.toFloat(),y.toFloat())}
                }
                return out
            }
            val tm=locate(w*.5f,h*.198f,105f)?:return null
            val bm=locate(w*.5f,h*.948f,105f)?:return null
            if(abs(tm.first-bm.first)>9*s||abs((bm.second-tm.second)-501*s)>35*s)return null
            val tl=locate(w*.187f,tm.second+19*s,19f)
            val tr=locate(w*.813f,tm.second+19*s,19f)
            val bl=locate(w*.187f,bm.second-17*s,19f)
            val br=locate(w*.813f,bm.second-17*s,19f)
            if(listOf(tl,tr,bl,br).count{it!=null}<3)return null
            val leftX=listOfNotNull(tl,bl).map{it.first}.average().toFloat()
            val rightX=listOfNotNull(tr,br).map{it.first}.average().toFloat()
            if(abs((rightX-leftX)-961*s)>35*s)return null
            val xMid=(tm.first+bm.first)/2
            val top=tm.second+33*s;val bottom=bm.second-30*s
            val pockets=listOf(Pair(leftX,tm.second+5*s),Pair(xMid,tm.second-7*s),Pair(rightX,tm.second+5*s),
                Pair(leftX,bm.second-1*s),Pair(xMid,bm.second+7*s),Pair(rightX,bm.second-1*s))
            return TableGeometry(leftX+28*s,top,rightX-28*s,bottom,14*s,pockets)
        }
    }
}
