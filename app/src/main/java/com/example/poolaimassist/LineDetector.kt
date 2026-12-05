package com.example.poolaimassist

import kotlin.math.*

internal data class AimLine(val x: Float, val y: Float, val dx: Float, val dy: Float, val centerX: Float = x, val centerY: Float = y)
internal data class AimPaths(val target: AimLine?, val cue: AimLine?)

/** Locate the contact ring, then follow the short, dark-bordered guide away from it. */
internal object LineDetector {
    fun find(p: IntArray, w: Int, h: Int): AimPaths? {
        if (w < 400 || w < h || p.size != w*h) return null
        val s=w/1536.0
        val l=(w*.195).toInt(); val r=(w*.805).toInt()
        val t=(h*.24).toInt(); val b=(h*.91).toInt()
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
            if(ll>125 && maxOf(rr,gg,bb)-minOf(rr,gg,bb)<55 && (!same || ll>fl+30)) {mask[i]=1;count++}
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
        if(incomingHits<2)return null
        val inX=-cos(incomingAngle);val inY=-sin(incomingAngle)
        val railLeft=w*.196+14*s;val railRight=w*.804-14*s
        val railTop=h*.237+14*s;val railBottom=h*.912-14*s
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
        // Fit only the exposed part of the thin guide, excluding the ball and contact ring.
        var n=0;var st=0.0;var su=0.0;var stt=0.0;var stu=0.0;var last=42*s
        for(j in 0..32){
            val d=(44+j*2)*s
            val x=gx+dx*d;val y=gy+dy*d
            if(!contrast(x,y,dx,dy))continue
            var cross=0.0;var nc=0
            for(q in -3..3) {val off=q*s; if(at(mask,x-dy*off,y+dx*off)>0){cross+=off;nc++}}
            if(nc==0)continue
            cross/=nc
            n++;st+=d;su+=cross;stt+=d*d;stu+=d*cross;last=d
        }
        val denom=n*stt-st*st
        val slope=if(n>=6 && denom>0 && denom/n/n>20*s*s) ((n*stu-st*su)/denom).coerceIn(-.035,.035) else 0.0
        val intercept=if(n>=6 && denom>0)(su-slope*st)/n else 0.0
        val cross=intercept+slope*last
        val vx=dx-dy*slope;val vy=dy+dx*slope;val norm=hypot(vx,vy)
        val tx=vx/norm;val ty=vy/norm
        // Start no further than the object's front edge; near a rail the
        // game can draw its short guide beyond the cushion.
        val reach=min(last,41*s)
        val target=AimLine((gx+dx*reach-dy*(intercept+slope*reach)).toFloat(),(gy+dy*reach+dx*(intercept+slope*reach)).toFloat(),tx.toFloat(),ty.toFloat(),(gx+dx*28*s).toFloat(),(gy+dy*28*s).toFloat())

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
    fun trace(line: AimLine, w: Int, h: Int): Route {
        if (w <= 0 || h <= 0) return Route(emptyList(),false)
        val s=w/1536f
        val radius=14f*s
        val left=w*.196f+radius; val right=w*.804f-radius
        val top=h*.237f+radius; val bottom=h*.912f-radius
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
            val pockets=arrayOf(
                Pair(w*.187f,h*.217f), Pair(w*.5f,h*.198f), Pair(w*.813f,h*.217f),
                Pair(w*.187f,h*.933f), Pair(w*.5f,h*.948f), Pair(w*.813f,h*.933f)
            )
            var pocketDist=Float.POSITIVE_INFINITY
            for((px,py) in pockets) {
                val vx=px-x;val vy=py-y
                val along=vx*dx+vy*dy
                val cross=abs(vx*dy-vy*dx)
                val mouth=if(abs(px-w*.5f)<s) 29*s else 31*s
                if(along>=0f && along<=dist+60*s && cross<mouth) {
                    val entry=along-sqrt(max(0f,mouth*mouth-cross*cross))
                    if(entry<=dist+12*s) pocketDist=min(pocketDist,max(0f,along))
                }
            }
            // If the rail contact is inside an opening, terminate there, never reflect.
            val cornerMouth=min(abs(ex-left),abs(ex-right))<22*s &&
                min(abs(ey-top),abs(ey-bottom))<22*s
            val sideMouth=hitY && abs(ex-(left+right)/2)<24*s
            if(!pocketDist.isFinite() && (cornerMouth||sideMouth))pocketDist=dist
            val end=if(pocketDist.isFinite())pocketDist else dist
            val startGap=if(step==0)min(end,2*s)else 0f
            if(end>startGap) result.add(Segment(x+dx*startGap,y+dy*startGap,x+dx*end,y+dy*end))
            if(pocketDist.isFinite())return Route(result,true)
            if(hitX) dx=-dx
            if(hitY) dy=-dy
            x=ex; y=ey
        }
        return Route(result,false)
    }
}
